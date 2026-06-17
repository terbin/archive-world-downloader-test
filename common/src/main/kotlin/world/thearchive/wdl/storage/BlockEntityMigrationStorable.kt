package world.thearchive.wdl.storage

import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.config
import world.thearchive.wdl.storage.cache.BlockEntityObservations
import world.thearchive.wdl.storage.cache.BlockEntitySource
import world.thearchive.wdl.storage.cache.SessionCache

/**
 * Per-chunk PRIOR_SESSION intake: walks the on-disk chunk for supported block entities,
 * skips positions whose block kind no longer hosts the recorded block entity type, then
 * emits each survivor's NBT into [BlockEntityObservations] as a
 * [BlockEntitySource.PRIOR_SESSION] observation. Save correctness rides on that observation.
 *
 * As a UX-only side effect, when a same-type live block entity exists at the position,
 * calls loadWithComponents with the disk NBT so a player walking back into a captured
 * area renders the resumed contents (chest items, jukebox song, lectern book, etc.)
 * without needing to re-open each container. The save path no longer reads this live
 * ref; the call is in-session render glue, not save glue.
 *
 * Recovery key is "the on-disk NBT carries actual content" rather than "the prior
 * session recorded an open"; the has-content probe lives in
 * [RegionStorage.migrationDataAt]. The two collapse to the same set for the
 * non-empty-container case (which is the load-bearing one); an opened-empty container
 * does not recover, which is the deliberate behavior trade.
 */
internal class BlockEntityMigrationStorable(
    private val chunk: LevelChunk,
) : Storable {
    private val reader = RegionFileReader(chunk.pos, chunk.level, "region")

    override fun shouldStore() = config.download.contents.reloadBlockEntities

    override fun store(session: LevelStorageSource.LevelStorageAccess) {
        val dimension = chunk.level.dimension()
        // try-finally so an early return, IO failure, or mid-store crash all clear the
        // chunks-pending-migration marker set in ChunkEvents.onChunkLoad. The render-
        // thread unscanned walk in SessionCache.refreshRenderIndices excludes pending
        // chunks; a stuck entry would suppress the red rim until the next session.
        // SessionCache.clear() backstops a dead-drain case where this finally never
        // runs (Throwable escaping DrainState.process closes the channel).
        try {
            if (!shouldStore()) return
            val storage = reader.open(session) ?: return
            val level = chunk.level
            val registries = level.registryAccess()
            val migrationData = storage.migrationDataAt(chunk.pos, level)
            for (existing in migrationData) {
                if (!existing.type.isValid(chunk.getBlockState(existing.blockPos))) continue
                val existingNbt = existing.saveWithFullMetadata(registries)
                BlockEntityObservations.observe(
                    dimension,
                    existing.blockPos,
                    BlockEntitySource.PRIOR_SESSION,
                    System.nanoTime(),
                    existingNbt,
                )
                val live = chunk.getBlockEntity(existing.blockPos)
                if (live != null && live.type == existing.type) {
                    live.loadWithComponents(existingNbt, registries)
                }
            }
        } finally {
            SessionCache.chunksPendingMigration[dimension]?.remove(chunk.pos)
        }
    }
}
