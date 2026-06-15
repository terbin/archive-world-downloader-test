package world.thearchive.wdl.storage.cache

import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import java.util.concurrent.ConcurrentHashMap

// Three-source NBT observation stream for block entities. Intake sites extract
// blockEntity.saveWithFullMetadata at observation time and emit an observation
// here, so the chunk-save merge reads NBT (not live BlockEntity refs) and the
// stream survives chunk-unload-then-reload cycles that would orphan live refs.
// Per-position fold picks the highest BlockEntitySource rank, then tiebreaks
// on observedAtNanos.

internal enum class BlockEntitySource(
    internal val rank: Int,
) {
    PACKET_CHUNK(0),
    PRIOR_SESSION(1),
    OPENED_GUI(2),
}

internal data class BlockEntityObservation(
    val blockPos: BlockPos,
    val source: BlockEntitySource,
    val observedAtNanos: Long,
    val nbt: CompoundTag,
)

internal object BlockEntityObservations {
    private val byDimension =
        ConcurrentHashMap<ResourceKey<Level>, ConcurrentHashMap<ChunkPos, ConcurrentHashMap<BlockPos, BlockEntityObservation>>>()

    /**
     * Last-write-wins by ([BlockEntitySource] rank, then observedAtNanos) at the per-position slot.
     * Concurrent intake from the network thread (PACKET_CHUNK), the IO drain thread (PRIOR_SESSION),
     * and the client thread (OPENED_GUI) settles race-free without external locking: the per-position
     * `compute` callback runs under the CHM bin lock, so the rank-and-timestamp comparison happens
     * once per put and the winning observation is the one stored.
     */
    internal fun observe(
        dimension: ResourceKey<Level>,
        blockPos: BlockPos,
        source: BlockEntitySource,
        observedAtNanos: Long,
        nbt: CompoundTag,
    ) {
        val byChunk = byDimension.computeIfAbsent(dimension) { ConcurrentHashMap() }
        val byBlockPos = byChunk.computeIfAbsent(ChunkPos(blockPos)) { ConcurrentHashMap() }
        val candidate = BlockEntityObservation(blockPos, source, observedAtNanos, nbt)
        byBlockPos.compute(blockPos) { _, prior -> if (prior == null || candidate.beats(prior)) candidate else prior }
    }

    /**
     * Drops any observation at [blockPos]. Called when MC removes the block entity from its chunk
     * (block-break, blockstate replaced with a non-BE kind, replaced with a different BE kind).
     * Eviction not preservation: a position whose blockstate no longer hosts a block entity
     * cannot legitimately carry BE NBT, and writing the stale snapshot at save time would emit
     * positional ghost data. Asymmetric with the entity side, which preserves end-of-life NBT
     * because entities key by UUID and the dead-entity record is the user's capture history.
     */
    internal fun evict(
        dimension: ResourceKey<Level>,
        blockPos: BlockPos,
    ) {
        val byBlockPos = byDimension[dimension]?.get(ChunkPos(blockPos)) ?: return
        byBlockPos.remove(blockPos)
    }

    /**
     * Snapshot of position-to-NBT for the given (dimension, chunkPos). Empty when the chunk has no
     * observations. Iteration order is undefined. No fold-time filtering: intake-side filters
     * (e.g. [SessionCache.isSupported] on PRIOR_SESSION reads) live at the call sites.
     */
    internal fun forChunk(
        dimension: ResourceKey<Level>,
        chunkPos: ChunkPos,
    ): Map<BlockPos, CompoundTag> {
        val byBlockPos = byDimension[dimension]?.get(chunkPos) ?: return emptyMap()
        return byBlockPos.mapValues { (_, observation) -> observation.nbt }
    }

    /**
     * Flat sequence over every observation across all dimensions and chunks. CHM views are weakly
     * consistent, so iterating while concurrent intake mutates the stream is safe but may miss
     * puts that land mid-traversal.
     */
    internal fun snapshot(): Sequence<BlockEntityObservation> =
        byDimension.values
            .asSequence()
            .flatMap { it.values.asSequence() }
            .flatMap { it.values.asSequence() }

    /**
     * Same shape as [snapshot] but yields each observation paired with its dimension, so the
     * consumer can correlate against dimension-partitioned auxiliary state (e.g. the
     * chunks-pending-migration set in [SessionCache]). Same weak-consistency guarantee.
     */
    internal fun snapshotByDimension(): Sequence<Pair<ResourceKey<Level>, BlockEntityObservation>> =
        byDimension.entries
            .asSequence()
            .flatMap { (dimension, byChunk) ->
                byChunk.values.asSequence().flatMap { byBlockPos ->
                    byBlockPos.values.asSequence().map { dimension to it }
                }
            }

    internal fun clear() {
        byDimension.clear()
    }
}

private fun BlockEntityObservation.beats(other: BlockEntityObservation): Boolean =
    source.rank > other.source.rank ||
        (source.rank == other.source.rank && observedAtNanos > other.observedAtNanos)
