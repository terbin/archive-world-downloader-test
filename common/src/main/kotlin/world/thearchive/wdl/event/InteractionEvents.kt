@file:JvmName("InteractionEvents")

package world.thearchive.wdl.event

import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.phys.BlockHitResult
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.storage.cache.DataInjectionHandler
import world.thearchive.wdl.storage.cache.SessionCache

fun onInteractBlock(
    world: Level,
    hitResult: BlockHitResult,
    player: Player,
    hand: InteractionHand,
) {
    if (!CaptureController.isCapturing) return
    val blockEntity = world.getBlockEntity(hitResult.blockPos)
    SessionCache.lastInteractedBlockEntity = blockEntity
    SessionCache.lastInteractedEntity = null
    // Do NOT observeOpenedGui here. useItemOn HEAD fires before the
    // server has accepted the interaction, so a plugin guard that
    // swallows the right-click (CoreProtect `/co inspect`, claim or
    // plot guard, locked chest, reach or cooldown reject) would
    // otherwise drop the red outline on a chest whose contents we
    // never saw. The observation moves to the screen-close path
    // (DataInjectionHandler.captureBlockEntity), which also covers
    // double-chest partners via routeDoubleChest.

    // Chiseled bookshelves never sync their inventory to the client and the player
    // interacts with individual slots without opening a screen, so onScreenRemoved
    // can't see this. Snapshot the hand item into the local block entity so the
    // generic chunk capture path serializes the books the player just placed.
    DataInjectionHandler.onChiseledBookshelfInteract(world, hitResult, blockEntity, player.getItemInHand(hand))
    // Jukeboxes share the no-screen, no-update-tag shape: the disc and the song-tick
    // counter are server-private, so the chunk save lands an empty jukebox unless we
    // predict the slot from the player's interaction.
    DataInjectionHandler.onJukeboxInteract(world, hitResult, blockEntity, player.getItemInHand(hand))
}

fun onInteractEntity(entity: Entity) {
    if (!CaptureController.isCapturing) return
    SessionCache.lastInteractedEntity = entity
    SessionCache.lastInteractedBlockEntity = null
    // Mirror onInteractBlock: defer markScanned to the screen-close
    // path so a plugin-rejected entity interaction (chest minecart,
    // chest boat, hopper minecart) doesn't drop the outline.
}
