package world.thearchive.wdl.harness

import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag

// Structural deep-compare over NBT that reports the FIRST differing path rather
// than an opaque "tags differ". First-diff reporting is the difference between a
// usable harness and a wall of NBT. Returns null when equal. The path string
// mirrors the design-doc example shape, e.g.
// "block_entities[2] -> Items[0] -> count: expected 64, got 0".
object NbtDiff {
    fun diff(
        expected: Tag,
        actual: Tag,
        path: String = "root",
    ): String? {
        if (expected.id != actual.id) {
            return "$path: type expected ${expected.id}, got ${actual.id}"
        }
        return when (expected) {
            is CompoundTag -> diffCompound(expected, actual as CompoundTag, path)
            is ListTag -> diffList(expected, actual as ListTag, path)
            else -> if (expected == actual) null else "$path: expected $expected, got $actual"
        }
    }

    private fun diffCompound(
        expected: CompoundTag,
        actual: CompoundTag,
        path: String,
    ): String? {
        // Sorted so the first-reported difference is deterministic across runs.
        val keys = (expected.allKeys + actual.allKeys).toSortedSet()
        for (key in keys) {
            val childPath = if (path == "root") key else "$path -> $key"
            val expectedChild = expected.get(key)
            val actualChild = actual.get(key)
            when {
                expectedChild == null -> return "$childPath: unexpected key present (not in golden)"
                actualChild == null -> return "$childPath: expected key absent (in golden, not in capture)"
                else -> diff(expectedChild, actualChild, childPath)?.let { return it }
            }
        }
        return null
    }

    private fun diffList(
        expected: ListTag,
        actual: ListTag,
        path: String,
    ): String? {
        if (expected.size != actual.size) {
            return "$path: list length expected ${expected.size}, got ${actual.size}"
        }
        for (i in expected.indices) {
            diff(expected[i], actual[i], "$path[$i]")?.let { return it }
        }
        return null
    }
}
