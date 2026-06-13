package world.thearchive.wdl.storage.cache

import net.minecraft.SharedConstants
import net.minecraft.server.Bootstrap
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Pure unit tests for the decisional helpers lifted out of
 * [DataInjectionHandler]. The MC-coupled HEAD-side mutators (setItem,
 * setSongItemWithoutPlaying, splitTheItem) stay inside the handler as glue;
 * here we lock the predict logic the user sees: when does a chiseled
 * bookshelf flip from red to scanned, what does a jukebox interact predict.
 */
class DataInjectionPredicatesTest {
    // shouldMarkChiseledBookshelfScanned is fully MC-free: BooleanArray inputs
    // only. No Bootstrap.bootStrap call needed in this nested context.

    @Test
    fun `bookshelf is fully observed when post-interaction occupancy matches local prediction`() {
        // Pre-interaction: every slot empty. Local prediction: every slot empty.
        // Interaction adds a book to slot 2 (was unoccupied, now occupied).
        // Local prediction must include slot 2 (the caller writes it before
        // checking) for the helper to return true.
        val pre = BooleanArray(6) { false }
        val localAfterAdd = BooleanArray(6) { it == 2 }
        assertTrue(shouldMarkChiseledBookshelfScanned(pre, localAfterAdd, interactedSlot = 2, wasOccupied = false))
    }

    @Test
    fun `bookshelf is not fully observed when a server-occupied slot has no local copy`() {
        // Pre-interaction: slots 1 and 3 occupied on server. Local prediction:
        // empty everywhere (player just joined, never interacted). Interaction
        // adds a book to slot 0. After the interaction:
        //   post-occupied = [true (just added), true (slot 1), false, true (slot 3), false, false]
        //   local         = [true,             false,          false, false,          false, false]
        // Slots 1 and 3 are server-occupied but locally empty → not fully observed.
        val pre = BooleanArray(6) { it == 1 || it == 3 }
        val local = BooleanArray(6) { it == 0 }
        assertFalse(shouldMarkChiseledBookshelfScanned(pre, local, interactedSlot = 0, wasOccupied = false))
    }

    @Test
    fun `bookshelf removal interaction flips the interacted slot from occupied to empty`() {
        // Pre-interaction: every slot occupied on server, every slot also
        // covered by local prediction (from prior session). Player removes the
        // book from slot 4. The interacted slot's flip yields post-occupied=false
        // there, so even though local prediction is now empty for slot 4 (caller
        // wrote ItemStack.EMPTY before this check), no constraint is violated.
        val pre = BooleanArray(6) { true }
        val local = BooleanArray(6) { it != 4 }
        assertTrue(shouldMarkChiseledBookshelfScanned(pre, local, interactedSlot = 4, wasOccupied = true))
    }

    @Test
    fun `bookshelf single-slot removal yields fully observed`() {
        // Server had slot 3 occupied. Player removes the book. Caller's setItem
        // (EMPTY) leaves local prediction all-empty. Post-interaction occupancy:
        //   interacted slot 3 flips false (was true, wasOccupied=true)
        //   all other slots are pre-empty
        // No post-occupied slot is locally empty → fully observed.
        val pre = BooleanArray(6) { it == 3 }
        val local = BooleanArray(6) { false }
        assertTrue(shouldMarkChiseledBookshelfScanned(pre, local, interactedSlot = 3, wasOccupied = true))
    }

    @Test
    fun `bookshelf size-mismatch inputs throw`() {
        val pre = BooleanArray(6)
        val local = BooleanArray(5)
        assertFailsWith<IllegalArgumentException> {
            shouldMarkChiseledBookshelfScanned(pre, local, interactedSlot = 0, wasOccupied = false)
        }
    }

    // The jukebox dispatcher takes an ItemStack, which depends on the static
    // ItemStack.EMPTY / Items.* registry; Bootstrap.bootStrap is needed.
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    @Test
    fun `jukebox empty + placeable disc dispatches to Insert with copyWithCount one`() {
        val disc = ItemStack(Items.MUSIC_DISC_13, 3)
        val outcome = dispatchJukeboxInteract(hasRecord = false, canPlaceItem = true, handStack = disc)
        val insert = assertIs<JukeboxOutcome.Insert>(outcome)
        // Vanilla decrements the hand stack by one; the BE stores a single-item copy.
        assertEquals(1, insert.stack.count)
        assertEquals(Items.MUSIC_DISC_13, insert.stack.item)
    }

    @Test
    fun `jukebox empty + non-placeable hand dispatches to NoOp`() {
        // canPlaceItem defers to DataComponents.JUKEBOX_PLAYABLE; non-disc items
        // get rejected here.
        val outcome = dispatchJukeboxInteract(hasRecord = false, canPlaceItem = false, handStack = ItemStack(Items.STICK))
        assertEquals(JukeboxOutcome.NoOp, outcome)
    }

    @Test
    fun `jukebox empty + empty hand dispatches to NoOp`() {
        val outcome = dispatchJukeboxInteract(hasRecord = false, canPlaceItem = false, handStack = ItemStack.EMPTY)
        assertEquals(JukeboxOutcome.NoOp, outcome)
    }

    @Test
    fun `jukebox occupied + empty hand dispatches to Eject`() {
        val outcome = dispatchJukeboxInteract(hasRecord = true, canPlaceItem = false, handStack = ItemStack.EMPTY)
        assertEquals(JukeboxOutcome.Eject, outcome)
    }

    @Test
    fun `jukebox occupied + held disc dispatches to NoOp`() {
        // Vanilla rejects insert while occupied; rejection branch falls through.
        val disc = ItemStack(Items.MUSIC_DISC_13)
        val outcome = dispatchJukeboxInteract(hasRecord = true, canPlaceItem = true, handStack = disc)
        assertEquals(JukeboxOutcome.NoOp, outcome)
    }
}
