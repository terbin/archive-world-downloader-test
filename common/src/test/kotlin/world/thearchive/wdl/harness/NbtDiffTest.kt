package world.thearchive.wdl.harness

import net.minecraft.SharedConstants
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.server.Bootstrap
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NbtDiffTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private fun chestWith(count: Int): CompoundTag =
        CompoundTag().apply {
            putString("id", "minecraft:chest")
            put(
                "Items",
                ListTag().apply {
                    add(
                        CompoundTag().apply {
                            putString("id", "minecraft:diamond")
                            putInt("count", count)
                        },
                    )
                },
            )
        }

    @Test
    fun `identical trees diff to null`() {
        assertNull(NbtDiff.diff(chestWith(17), chestWith(17)))
    }

    @Test
    fun `a changed leaf reports the path and both values`() {
        val diff = NbtDiff.diff(chestWith(64), chestWith(0))
        assertNotNull(diff)
        assertTrue(diff.contains("Items"), "path must name the list: $diff")
        assertTrue(diff.contains("count"), "path must name the leaf: $diff")
        assertTrue(diff.contains("64") && diff.contains("0"), "must report both values: $diff")
    }

    @Test
    fun `a missing key is reported as a key-set difference`() {
        val expected =
            CompoundTag().apply {
                putInt("a", 1)
                putInt("b", 2)
            }
        val actual = CompoundTag().apply { putInt("a", 1) }
        val diff = NbtDiff.diff(expected, actual)
        assertNotNull(diff)
        assertTrue(diff.contains("b"), "must name the absent key: $diff")
    }

    @Test
    fun `an extra key is reported as a key-set difference`() {
        val expected = CompoundTag().apply { putInt("a", 1) }
        val actual =
            CompoundTag().apply {
                putInt("a", 1)
                putInt("isLightOn", 1)
            }
        val diff = NbtDiff.diff(expected, actual)
        assertNotNull(diff)
        assertTrue(diff.contains("isLightOn"), "must name the unexpected key: $diff")
    }

    @Test
    fun `a list length difference is reported`() {
        val expected = CompoundTag().apply { put("Items", ListTag().apply { add(CompoundTag()) }) }
        val actual = CompoundTag().apply { put("Items", ListTag()) }
        val diff = NbtDiff.diff(expected, actual)
        assertNotNull(diff)
        assertTrue(diff.contains("Items"), "$diff")
    }
}
