package world.thearchive.wdl.storage.cache

import net.minecraft.world.item.ItemStack

// Pure-function predicates, kept separate so the predict logic stays
// unit-testable without instantiating an MC Level, BlockState, or BlockEntity.

/**
 * Returns true when every server-occupied slot on a chiseled bookshelf is
 * covered by a local prediction. The red outline must persist while any
 * post-interaction occupied slot is still unobserved, because the server
 * never syncs the bookshelf's inventory back to the client.
 *
 * The interacted slot's occupancy flips here rather than on the input side:
 * vanilla applies the interaction first and the BlockState property update
 * arrives only on the next blockstate sync, so the inputs carry the pre-flip
 * state plus what just happened ([interactedSlot] + [wasOccupied]) but not
 * yet the post-flip state.
 */
internal fun shouldMarkChiseledBookshelfScanned(
    preInteractionOccupied: BooleanArray,
    localSlotOccupied: BooleanArray,
    interactedSlot: Int,
    wasOccupied: Boolean,
): Boolean {
    require(preInteractionOccupied.size == localSlotOccupied.size) {
        "size mismatch: preInteractionOccupied=${preInteractionOccupied.size}, " +
            "localSlotOccupied=${localSlotOccupied.size}"
    }
    preInteractionOccupied.forEachIndexed { i, occupied ->
        val postOccupied = if (i == interactedSlot) !wasOccupied else occupied
        if (postOccupied && !localSlotOccupied[i]) return false
    }
    return true
}

/**
 * Predicted outcome of a HEAD-side jukebox right-click. The dispatch mirrors
 * vanilla's single-slot interaction: insert when the jukebox is empty and the
 * hand holds a placeable disc, eject when the jukebox has a record and the
 * hand is empty, no-op otherwise.
 */
internal sealed interface JukeboxOutcome {
    data class Insert(
        val stack: ItemStack,
    ) : JukeboxOutcome

    data object Eject : JukeboxOutcome

    data object NoOp : JukeboxOutcome
}

internal fun dispatchJukeboxInteract(
    hasRecord: Boolean,
    canPlaceItem: Boolean,
    handStack: ItemStack,
): JukeboxOutcome =
    when {
        !hasRecord && canPlaceItem -> JukeboxOutcome.Insert(handStack.copyWithCount(1))
        hasRecord && handStack.isEmpty -> JukeboxOutcome.Eject
        else -> JukeboxOutcome.NoOp
    }
