package world.thearchive.wdl.harness

import net.minecraft.SharedConstants
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.server.Bootstrap
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NbtNormalizerTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    @Test
    fun `chunk normalization strips exactly LastUpdate and InhabitedTime`() {
        val chunk =
            CompoundTag().apply {
                putLong("LastUpdate", 123L)
                putLong("InhabitedTime", 456L)
                putString("Status", "minecraft:full")
                putInt("xPos", 0)
            }
        val normalized = NbtNormalizer.normalizeChunk(chunk)
        assertFalse(normalized.contains("LastUpdate"), "LastUpdate must be stripped")
        assertFalse(normalized.contains("InhabitedTime"), "InhabitedTime must be stripped")
        assertEquals("minecraft:full", normalized.getString("Status"), "Status must survive")
        assertEquals(0, normalized.getInt("xPos"), "xPos must survive")
        assertTrue(chunk.contains("LastUpdate"), "normalization must not mutate the input")
    }

    @Test
    fun `level data normalization strips exactly LastPlayed Time DayTime under Data`() {
        val data =
            CompoundTag().apply {
                putLong("LastPlayed", 1L)
                putLong("Time", 2L)
                putLong("DayTime", 3L)
                putString("LevelName", "TestLevel")
                putInt("version", 19133)
            }
        val root = CompoundTag().apply { put("Data", data) }
        val normalized = NbtNormalizer.normalizeLevelData(root)
        val normalizedData = normalized.getCompound("Data")
        assertFalse(normalizedData.contains("LastPlayed"))
        assertFalse(normalizedData.contains("Time"))
        assertFalse(normalizedData.contains("DayTime"))
        assertEquals("TestLevel", normalizedData.getString("LevelName"), "LevelName must survive")
        assertEquals(19133, normalizedData.getInt("version"), "version must survive")
        assertTrue(root.getCompound("Data").contains("LastPlayed"), "must not mutate the input")
    }

    @Test
    fun `player normalization is identity by default`() {
        val player =
            CompoundTag().apply {
                putString("Dimension", "minecraft:overworld")
                put("Inventory", ListTag())
            }
        assertEquals(player, NbtNormalizer.normalizePlayer(player))
    }
}
