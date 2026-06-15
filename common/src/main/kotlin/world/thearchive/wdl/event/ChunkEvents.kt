@file:JvmName("ChunkEvents")

package world.thearchive.wdl.event

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.entity.BeehiveBlockEntity
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.saveddata.maps.MapId
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.storage.BlockEntityMigrationStorable
import world.thearchive.wdl.storage.ChunkStorable
import world.thearchive.wdl.storage.StoragePipeline
import world.thearchive.wdl.storage.cache.BlockEntityObservations
import world.thearchive.wdl.storage.cache.BlockEntitySource
import world.thearchive.wdl.storage.cache.SessionCache
import world.thearchive.wdl.storage.cache.SessionCache.observeOpenedGui

fun onChunkLoad(chunk: LevelChunk) {
    if (!CaptureController.isActivelyCapturing) return
    // Mark the chunk pending BEFORE the cache() call so the render-thread
    // unscanned walk cannot observe the chunk's PACKET_CHUNK observations
    // without also seeing the pending marker (ChunkStorable.init seeds the
    // PACKET_CHUNK slice from chunk.blockEntities); otherwise a render frame
    // between cache() and BlockEntityMigrationStorable.store would paint red
    // for opened-in-prior positions. BlockEntityMigrationStorable.store's
    // try-finally removes the marker; SessionCache.clear() backstops a dead
    // drain.
    SessionCache.chunksPendingMigrationFor(chunk.level.dimension()).add(chunk.pos)
    ChunkStorable(chunk).cache()
    StoragePipeline.emit(BlockEntityMigrationStorable(chunk))
}

fun onChunkUnload(chunk: LevelChunk) {
    if (!CaptureController.isActivelyCapturing) return
    // CaptureController.start seeds every chunk in render distance, and
    // onChunkLoad covers new arrivals after capture start, so an uncached
    // chunk here would be a race outside the documented seam. Drop it
    // rather than wrap it.
    val wrapper = SessionCache.chunks[chunk.level.dimension()]?.get(chunk.pos) ?: return
    StoragePipeline.emit(wrapper)
    wrapper.flush()
}

fun onBlockEntityLoad(
    blockEntity: BlockEntity,
    world: ClientLevel,
) {
    if (!CaptureController.isActivelyCapturing) return
    val dimension = world.dimension()
    val chunkPos = ChunkPos(blockEntity.blockPos)
    if (SessionCache.chunks[dimension]?.containsKey(chunkPos) != true) return
    val nbt = blockEntity.saveWithFullMetadata(world.registryAccess())
    BlockEntityObservations.observe(dimension, blockEntity.blockPos, BlockEntitySource.PACKET_CHUNK, System.nanoTime(), nbt)
    // Beehive bee NBT only ever reaches the live client block entity through the
    // BlockItem placement path: the user breaks the hive (server sends an item
    // with BlockEntityTag carrying the stored bees), picks it up, and places
    // it (BlockItem.updateCustomBlockEntityTag applies the bees client-side
    // during placement prediction). The chunk packet's block-entity update tag
    // carries no bee data: BeehiveBlockEntity does not override getUpdateTag in
    // 1.21.4 (javap-verified at MC 1.21.4 mapping hash 814163857: both
    // getUpdateTag(HolderLookup$Provider) and getUpdatePacket() are declared
    // only on BlockEntity, returning the empty-tag / null-packet defaults).
    // A chunk reload alone therefore never repopulates the live block entity; a
    // non-empty beehive observed here must have come from a fresh placement,
    // and overwriting the PACKET_CHUNK rank with an OPENED_GUI rank locks the
    // bees into the per-position fold before the empty default reasserts
    // itself on the next reload.
    if (blockEntity is BeehiveBlockEntity && !blockEntity.isEmpty) {
        blockEntity.observeOpenedGui()
    }
}

fun onBlockEntityRemove(
    world: ClientLevel,
    blockPos: BlockPos,
) {
    if (!CaptureController.isActivelyCapturing) return
    BlockEntityObservations.evict(world.dimension(), blockPos)
}

fun onMapStateGet(mapId: MapId) {
    if (!CaptureController.isActivelyCapturing) return
    SessionCache.mapIDs.add(mapId.id)
}
