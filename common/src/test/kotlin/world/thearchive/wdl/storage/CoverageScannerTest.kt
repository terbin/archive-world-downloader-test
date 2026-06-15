package world.thearchive.wdl.storage

import net.minecraft.SharedConstants
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtIo
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.chunk.storage.RegionFile
import net.minecraft.world.level.chunk.storage.RegionStorageInfo
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import world.thearchive.wdl.storage.cache.SessionCache
import world.thearchive.wdl.storage.report.packChunkPos
import java.io.DataOutput
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Pins the chunk-coverage member of the drain-start resume-recovery trio:
// CoverageScanner rebuilds the in-memory saved-chunk set from a prior session's
// on-disk region files (or its chunk log when present) so the cross-session
// "already downloaded" coverage survives a resume. That coverage feeds only the
// XaeroPlus overlay and has no on-disk or otherwise client-observable surface of
// its own, so the behavior is pinned here as a pure-JVM unit test on the seam,
// not as a client gametest. seedDimension takes the live dimension key and the
// TYPE-routed disk folder separately, so the key the coverage is stored under is
// decoupled from the folder the chunks are read from: that decoupling is the
// Multiverse fix, a custom nether-typed world stored under a custom key but read
// from DIM-1/.
class CoverageScannerTest {
    companion object {
        // RegionFile / NbtIo / ChunkPos need MC bootstrapped; the region scan reads
        // no registries, so no RegistryAccess is required. bootStrap is idempotent.
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    // SessionCache is a process-wide object; reset the two sets the seed touches
    // between cases. clear() is unusable here: it reaches mc.player on the client,
    // which is absent in a pure-JVM test.
    @BeforeEach
    fun resetSessionCache() {
        SessionCache.savedDimensionChunks.clear()
        SessionCache.seededDimensions.clear()
    }

    private fun regionDir(
        sessionRoot: Path,
        dimensionFolder: String,
    ): Path = sessionRoot.resolve(dimensionFolder).resolve("region")

    // Writes the given chunk positions into r.0.0.mca under regionDir. A minimal
    // present chunk is all the scan inspects (hasChunk); coords stay within region
    // (0,0) so a single region file covers them.
    private fun writeRegionChunks(
        regionDir: Path,
        positions: List<ChunkPos>,
    ) {
        Files.createDirectories(regionDir)
        val file = regionDir.resolve("r.0.0.mca")
        val info = RegionStorageInfo("wdl-test", Level.OVERWORLD, "chunk")
        RegionFile(info, file, regionDir, false).use { region ->
            for (pos in positions) {
                val tag =
                    CompoundTag().apply {
                        putString("Status", "minecraft:full")
                        putInt("xPos", pos.x)
                        putInt("zPos", pos.z)
                    }
                region.getChunkDataOutputStream(pos).use { out ->
                    NbtIo.writeUnnamedTagWithFallback(tag, out as DataOutput)
                }
            }
        }
    }

    private fun savedLongs(dimension: ResourceKey<Level>): Set<Long> = SessionCache.savedChunksFor(dimension).toLongArray().toSet()

    @Test
    fun `region files seed exactly their chunk positions`(
        @TempDir sessionRoot: Path,
    ) {
        val positions = listOf(ChunkPos(0, 0), ChunkPos(3, 5), ChunkPos(31, 31))
        writeRegionChunks(regionDir(sessionRoot, ""), positions)

        CoverageScanner.seedDimension(sessionRoot, Level.OVERWORLD, "")

        assertEquals(
            positions.map { it.toLong() }.toSet(),
            savedLongs(Level.OVERWORLD),
            "every present chunk must be seeded into the dimension's coverage set",
        )
    }

    @Test
    fun `absent region directory seeds nothing`(
        @TempDir sessionRoot: Path,
    ) {
        CoverageScanner.seedDimension(sessionRoot, Level.OVERWORLD, "")

        assertTrue(
            savedLongs(Level.OVERWORLD).isEmpty(),
            "a session root with no region directory must leave coverage empty",
        )
    }

    @Test
    fun `re-seeding the same dimension is a no-op`(
        @TempDir sessionRoot: Path,
    ) {
        val region = regionDir(sessionRoot, "")
        writeRegionChunks(region, listOf(ChunkPos(0, 0)))
        CoverageScanner.seedDimension(sessionRoot, Level.OVERWORLD, "")

        // A chunk that appears after the first seed must NOT be picked up: the
        // seededDimensions guard short-circuits the second call.
        writeRegionChunks(region, listOf(ChunkPos(1, 1)))
        CoverageScanner.seedDimension(sessionRoot, Level.OVERWORLD, "")

        assertEquals(
            setOf(ChunkPos(0, 0).toLong()),
            savedLongs(Level.OVERWORLD),
            "the per-dimension guard must make the second seed a no-op",
        )
    }

    @Test
    fun `custom nether-typed world reads DIM-1 and stores under its live key`(
        @TempDir sessionRoot: Path,
    ) {
        // A Multiverse nether-typed world reaches the client under a custom id but
        // its chunks live under DIM-1/ (TYPE-routed). The folder is read from
        // DIM-1/, the coverage is stored under the live custom key.
        val customNether =
            ResourceKey.create(
                Registries.DIMENSION,
                ResourceLocation.fromNamespaceAndPath("minecraft", "worlds/survival/survival_nether"),
            )
        val positions = listOf(ChunkPos(2, 2), ChunkPos(7, 9))
        writeRegionChunks(regionDir(sessionRoot, "DIM-1/"), positions)

        CoverageScanner.seedDimension(sessionRoot, customNether, "DIM-1/")

        assertEquals(
            positions.map { it.toLong() }.toSet(),
            savedLongs(customNether),
            "TYPE-routed DIM-1/ chunks must seed under the live custom dimension key",
        )
        assertTrue(
            savedLongs(Level.NETHER).isEmpty(),
            "nothing must land under the vanilla nether key the prior bug stored there",
        )
    }

    @Test
    fun `present chunk log short-circuits the region scan`(
        @TempDir sessionRoot: Path,
    ) {
        // seedFromChunkLog(...) ?: seedFromRegionFiles(...): a non-empty chunk log
        // wins, so the region files are never read. The region holds a different
        // position than the log, so a leak from the region scan would be visible.
        writeRegionChunks(regionDir(sessionRoot, ""), listOf(ChunkPos(0, 0)))
        val chunkLog =
            sessionRoot
                .resolve("wdl")
                .resolve("chunks")
                .resolve("minecraft_overworld.jsonl")
        Files.createDirectories(chunkLog.parent)
        Files.writeString(chunkLog, "{\"chunk_x\":5,\"chunk_z\":7}\n")

        CoverageScanner.seedDimension(sessionRoot, Level.OVERWORLD, "")

        assertEquals(
            setOf(packChunkPos(5, 7)),
            savedLongs(Level.OVERWORLD),
            "the chunk log must take priority and the region scan must not run",
        )
    }
}
