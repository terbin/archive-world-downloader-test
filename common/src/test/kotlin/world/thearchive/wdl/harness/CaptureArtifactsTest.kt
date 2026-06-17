package world.thearchive.wdl.harness

import net.minecraft.SharedConstants
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtIo
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.chunk.storage.RegionFile
import net.minecraft.world.level.chunk.storage.RegionStorageInfo
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.DataOutput
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class CaptureArtifactsTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    @Test
    fun `mca reader round-trips a hand-written chunk`(
        @TempDir regionDir: Path,
    ) {
        val pos = ChunkPos(1, 2)
        val written =
            CompoundTag().apply {
                putString("Status", "minecraft:full")
                putInt("xPos", pos.x)
                putInt("zPos", pos.z)
            }
        val file = regionDir.resolve("r.0.0.mca")
        val info = RegionStorageInfo("wdl-test", Level.OVERWORLD, "chunk")
        RegionFile(info, file, regionDir, false).use { region ->
            region.getChunkDataOutputStream(pos).use { out ->
                NbtIo.writeUnnamedTagWithFallback(written, out as DataOutput)
            }
        }

        val chunks = CaptureArtifacts.readRegionChunks(file)
        assertEquals(1, chunks.size, "exactly one present chunk")
        val read = chunks[pos]
        assertNotNull(read, "chunk at $pos must be present")
        assertEquals("minecraft:full", read.getString("Status"))
        assertEquals(pos.x, read.getInt("xPos"))
    }
}
