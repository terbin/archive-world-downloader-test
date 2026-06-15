package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.chunk.status.ChunkStatus
import world.thearchive.wdl.harness.CaptureArtifacts
import world.thearchive.wdl.harness.NbtNormalizer
import java.nio.file.Path
import kotlin.io.path.exists

/**
 * A capture that crosses the overworld and the nether mid-capture routes each dimension's chunk to
 * its own vanilla save folder. The overworld spawn chunk lands at the world root `region/`; the
 * arriving nether chunk lands under `DIM-1/`, the folder vanilla names by dimension type. Neither
 * overwrites the other and neither is misfiled under `dimensions/minecraft/the_nether/`.
 *
 * The routing is keyed on dimension TYPE rather than the `the_nether` id string, so a Bukkit or
 * Multiverse overworld-typed world under a custom id still reaches the right folder. Nothing else in
 * the harness crosses dimensions on the chunk side, so this is the only guard on that routing: each
 * region file is read back and its `block_states.palette` is scanned for a block that only the right
 * dimension's terrain carries. An overworld surface block at the root proves the overworld chunk is
 * there; netherrack under `DIM-1/` proves the nether chunk is there. A mis-route leaves one file
 * absent or fills it with the other dimension's blocks, and the matching assertion fails.
 *
 * The pin is the destination folder, not the swap-time drain that emits the leaving dimension's
 * chunks early: the client fires no chunk-unload on respawn, so that drain stays unobservable here
 * because those chunks would reach the root `region/` at capture stop regardless.
 */
class MultiplayerCrossDimensionChunkRoutingTest : FabricClientGameTest {
    private companion object {
        const val CAPTURE_NAME = "chunks-overworld-and-nether"

        // On the superflat overworld surface (grass at -61), inside the spawn chunk (0, 0).
        const val PLAYER_X = 2
        const val PLAYER_Y = -60
        const val PLAYER_Z = 4

        // Nether teleport target inside chunk (0, 0). The creative player is invulnerable, so the
        // exact landing spot does not matter; a fixed mid-air Y keeps the swap deterministic.
        const val NETHER_X = 2
        const val NETHER_Y = 100
        const val NETHER_Z = 2

        // Both dimensions' captured chunk; (0, 0) is the spawn chunk and the post-tp center chunk.
        val CAPTURED_CHUNK: ChunkPos = ChunkPos(0, 0)

        // Save folders chosen by dimension type: the overworld at the world root, the nether under
        // vanilla's DIM-1. captureRegionFile resolves the slash in the nether path.
        const val OVERWORLD_REGION = "region"
        const val NETHER_REGION = "DIM-1/region"

        // Right-dimension content. The overworld superflat preset lays down both; every nether column
        // carries netherrack regardless of seed, which keeps the pin robust across terrain-gen changes.
        val OVERWORLD_SURFACE_BLOCKS = setOf("minecraft:grass_block", "minecraft:dirt")
        val NETHER_TERRAIN_BLOCKS = setOf("minecraft:netherrack")

        const val SCAN_TICKS = 20
        const val NETHER_CHUNK_TIMEOUT_TICKS = 600
        const val NETHER_OBSERVE_TICKS = 20
    }

    override fun runTest(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.onDedicatedServer(context) { server ->
            server.runCommand("gamemode creative @a")
            server.runCommand("tp @a $PLAYER_X $PLAYER_Y $PLAYER_Z")

            // Capture starts in the overworld; the start scan caches the superflat spawn chunk (0, 0)
            // into the overworld bucket, so its grass and dirt are already in the capture.
            MultiplayerCaptureDriver.startCapture(context, CAPTURE_NAME)
            context.waitTicks(SCAN_TICKS)

            // Swap to the nether mid-capture. handleRespawn drains the overworld chunks to the root
            // region/ and rebuilds the client in the nether ClientLevel, whose chunk (0, 0) streams in
            // next and is cached into the nether bucket while the capture is still active.
            server.runCommand("execute in minecraft:the_nether run tp @a $NETHER_X $NETHER_Y $NETHER_Z")
            awaitNetherChunk(context)

            MultiplayerCaptureDriver.stopCaptureAndDrain(context)

            val overworldRegion = MultiplayerCaptureDriver.captureRegionFile(context, CAPTURE_NAME, OVERWORLD_REGION)
            val netherRegion = MultiplayerCaptureDriver.captureRegionFile(context, CAPTURE_NAME, NETHER_REGION)
            assertRoutedToSeparateFolders(overworldRegion, netherRegion)
            assertPaletteContainsAny(overworldRegion, OVERWORLD_SURFACE_BLOCKS, "overworld root $OVERWORLD_REGION")
            assertPaletteContainsAny(netherRegion, NETHER_TERRAIN_BLOCKS, "nether $NETHER_REGION")
        }
    }

    // Waits until the client has swapped to the nether ClientLevel and its chunk (0, 0) is fully
    // downloaded, then settles a few ticks so onChunkLoad has cached the chunk into the nether bucket.
    // The predicate mirrors the framework's own areChunksLoaded check (getChunk at FULL is null when
    // the chunk is absent) but pins only the single chunk the assertion reads, so it does not wait on
    // the whole nether view distance. The dimension guard keeps it from matching the overworld chunk
    // that is still present on the old level for the tick or two before the respawn completes.
    private fun awaitNetherChunk(context: ClientGameTestContext) {
        context.waitFor({ client ->
            val level = client.level
            level != null &&
                level.dimension() == Level.NETHER &&
                level.getChunk(CAPTURED_CHUNK.x, CAPTURED_CHUNK.z, ChunkStatus.FULL, false) != null
        }, NETHER_CHUNK_TIMEOUT_TICKS)
        context.waitTicks(NETHER_OBSERVE_TICKS)
    }

    // The routing pin's first half: each dimension's chunk reached its own vanilla save folder, so
    // both region files exist. A regression that collides the nether chunk onto the overworld root, or
    // misfiles it under dimensions/minecraft/the_nether/, leaves the DIM-1 file absent. Checked before
    // any read, because reading a region path creates the file if it is missing.
    private fun assertRoutedToSeparateFolders(
        overworldRegion: Path,
        netherRegion: Path,
    ) {
        if (!overworldRegion.exists()) {
            throw AssertionError("overworld chunk did not reach the root region/ at $overworldRegion")
        }
        if (!netherRegion.exists()) {
            throw AssertionError(
                "nether chunk did not reach DIM-1/region/ at $netherRegion; per-dimension routing sent " +
                    "the arriving dimension's chunk to the wrong folder",
            )
        }
    }

    // The routing pin's second half: the right dimension's content sits at each path. An overworld
    // surface block proves the root region/ holds the overworld chunk; netherrack proves DIM-1/region/
    // holds the nether chunk. A mis-route that swapped the two would fail here even with both files
    // present. Scans every section because the accepted blocks sit at different Ys across the two
    // dimensions.
    private fun assertPaletteContainsAny(
        regionFile: Path,
        acceptedBlocks: Set<String>,
        label: String,
    ) {
        val chunk =
            CaptureArtifacts.readChunk(regionFile, CAPTURED_CHUNK)
                ?: throw AssertionError("no captured chunk $CAPTURED_CHUNK in $label ($regionFile)")
        val sections =
            NbtNormalizer
                .normalizeChunk(chunk)
                .getList("sections", Tag.TAG_COMPOUND.toInt())
                ?.filterIsInstance<CompoundTag>()
                ?: throw AssertionError("$label chunk has no sections list: $chunk")
        val paletteNames =
            sections
                .flatMap { section ->
                    section
                        .getCompound("block_states")
                        ?.getList("palette", Tag.TAG_COMPOUND.toInt())
                        ?.filterIsInstance<CompoundTag>()
                        ?.map { it.getString("Name") }
                        ?: emptyList()
                }.toSet()
        if (acceptedBlocks.none { it in paletteNames }) {
            throw AssertionError(
                "$label chunk palette has none of $acceptedBlocks; the wrong dimension's chunk routed " +
                    "to this folder. palette=$paletteNames",
            )
        }
    }
}
