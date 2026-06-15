package world.thearchive.wdl.gui.config

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DirtyStateTest {
    private class Holder {
        var flag: Boolean = false
        var count: Int = 0
    }

    @Test
    fun `set stages a value without touching the binding`() {
        val holder = Holder()
        val dirty = DirtyState()
        dirty.set(holder::flag, true)
        assertTrue(dirty.has(holder::flag))
        assertEquals(true, dirty.get(holder::flag))
        assertFalse(holder.flag)
    }

    @Test
    fun `clear removes a single staged entry`() {
        val holder = Holder()
        val dirty = DirtyState()
        dirty.set(holder::count, 42)
        dirty.clear(holder::count)
        assertFalse(dirty.has(holder::count))
        assertNull(dirty.get(holder::count))
    }

    @Test
    fun `commitTo writes every staged entry through its binding and clears state`() {
        val holder = Holder()
        val dirty = DirtyState()
        dirty.set(holder::flag, true)
        dirty.set(holder::count, 7)
        dirty.commitTo()
        assertTrue(holder.flag)
        assertEquals(7, holder.count)
        assertTrue(dirty.isEmpty())
    }

    @Test
    fun `clearAll empties without writing back`() {
        val holder = Holder()
        val dirty = DirtyState()
        dirty.set(holder::flag, true)
        dirty.clearAll()
        assertTrue(dirty.isEmpty())
        assertFalse(holder.flag)
    }

    @Test
    fun `size reflects staged-entry count`() {
        val holder = Holder()
        val dirty = DirtyState()
        assertEquals(0, dirty.size)
        dirty.set(holder::flag, true)
        dirty.set(holder::count, 1)
        assertEquals(2, dirty.size)
        dirty.clear(holder::flag)
        assertEquals(1, dirty.size)
    }
}
