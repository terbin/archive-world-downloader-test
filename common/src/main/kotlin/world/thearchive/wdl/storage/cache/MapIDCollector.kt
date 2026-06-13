package world.thearchive.wdl.storage.cache

import net.minecraft.core.component.DataComponents
import net.minecraft.world.Container
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.vehicle.ContainerEntity
import net.minecraft.world.item.ItemStack

// Stop-time bridge for MapDataStorable's gate (filterKeys { SessionCache.mapIDs }):
// mapIDs is otherwise only populated by the ClientLevel.getMapData HEAD mixin,
// which fires almost exclusively from ItemFrameEntityRenderer.updateRenderState.
// Frames the player never faced never seed their id, so their already-arrived
// bitmaps in world.allMapData get filtered out at the storeable's lazy resolve.
// Walking the captured entity / container buckets at stop time reattaches every
// id whose stack the user owns, regardless of whether the renderer ever ran.
internal fun collectMapIDsFromCapturedItems(
    entities: Iterable<Entity>,
    containers: Iterable<Container>,
    sink: MutableSet<Int>,
) {
    for (e in entities) {
        when (e) {
            // ItemFrame is the mojmap superclass for both item_frame and
            // glow_item_frame (GlowItemFrame extends ItemFrame).
            is ItemFrame -> e.item.recordMapIDInto(sink)

            is ContainerEntity -> e.recordMapIDsInto(sink)
        }
    }
    for (c in containers) c.recordMapIDsInto(sink)
}

internal fun ItemStack.recordMapIDInto(sink: MutableSet<Int>) {
    get(DataComponents.MAP_ID)?.let { sink.add(it.id) }
}

internal fun Container.recordMapIDsInto(sink: MutableSet<Int>) {
    for (i in 0 until containerSize) getItem(i).recordMapIDInto(sink)
}
