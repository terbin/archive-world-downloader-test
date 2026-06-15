@file:JvmName("EntityEvents")

package world.thearchive.wdl.event

import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.storage.PlayerStorable
import world.thearchive.wdl.storage.StoragePipeline
import world.thearchive.wdl.storage.cache.CachedEntity
import world.thearchive.wdl.storage.cache.SessionCache

fun onEntityLoad(entity: Entity) {
    if (!CaptureController.isCapturing) return
    if (entity is Player) {
        PlayerStorable(entity).cache()
    } else {
        CachedEntity(entity).cache()
    }
}

fun onEntityUnload(entity: Entity) {
    if (!CaptureController.isCapturing) return
    if (entity !is Player) return
    PlayerStorable(entity).apply {
        captureSnapshot()
        StoragePipeline.emit(this)
        flush()
    }
}

// Only LivingEntity gets evicted here, and only on death. Non-living entities
// (item frames, armour stands, chest/hopper minecarts, chest boats) stay cached
// for the duration of the capture: the client receives view-distance unload and
// genuine despawn as the same RemovalReason.DISCARDED on the same packet, so any
// in-band heuristic to tell them apart is wrong some fraction of the time, and
// for an archival tool a phantom-but-correct-in-context entity in the save reads
// better than a missing one. Keeping container-entity wrappers resident also
// lets CachedEntity.cache()'s chunk-reload recovery migrate slot contents
// onto the freshly-loaded live Entity when the player returns.
fun onEntityRemoved(
    entity: Entity,
    reason: Entity.RemovalReason,
) {
    if (!CaptureController.isCapturing) return
    if (reason != Entity.RemovalReason.KILLED && reason != Entity.RemovalReason.DISCARDED) return
    if (entity !is LivingEntity) return
    if (!entity.isDeadOrDying) return

    // The wrapper for this uuid might live in a bucket keyed by a chunk
    // position other than the entity's current chunkPosition (mobs move
    // between chunks between cache and removal), so the bucket walk stays
    // O(buckets) but the per-bucket lookup drops to O(1) via the uuid map.
    SessionCache.entities[entity.level().dimension()]
        ?.values
        ?.firstOrNull { byUuid -> byUuid.containsKey(entity.uuid) }
        ?.remove(entity.uuid)
}
