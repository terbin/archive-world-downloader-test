package world.thearchive.wdl.capture

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import world.thearchive.wdl.storage.report.PlayerEntry
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

// Per-dimension constants (Y range, canonical type) captured at first chunk save in
// each dimension. Surfaced on SessionRecord.dimensions[] so chunk-log rows do not carry per-row
// copies of values the wire only sends once at login. Sibling to DimensionEntry
// in storage/report/SessionRecord.kt: this is the in-RAM running state,
// DimensionEntry is the wire-format projection.
internal data class DimensionDescriptor(
    val minSectionY: Int,
    val maxSectionY: Int,
    val dimensionType: String?,
)

internal object SessionStatistics {
    // Dedup re-emits of the same chunk / entity / player so revisits and
    // the final-state pass at CaptureController.stop don't inflate counts.
    // Chunks key on (dimension path, ChunkPos.toLong) to keep (0,0)/overworld
    // distinct from (0,0)/nether; the LongOpenHashSet shape mirrors
    // SessionCache.savedDimensionChunks. Entities and players key on UUID.
    val chunks: ConcurrentHashMap<String, LongOpenHashSet> = ConcurrentHashMap()
    val entities: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
    val players: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

    // Count of block entities whose live/rich state we captured (container
    // contents injected via DataInjectionHandler, plus merge-backs in
    // BlockEntityMigrationStorable), NOT the total block entities written to disk: the
    // bulk land inside chunk NBT via ChunkStorable and never pass through
    // here, so this number is far smaller than the on-disk block-entity count.
    // Surfaced as the `containers` JSONL field and the user-facing "containers"
    // count on every surface (HUD, Download detail row, download.md, chat summary).
    //
    // Incremented on first sighting of a BlockPos in SessionCache.observeOpenedGui, gated
    // by SessionCache.countedContainerPositions (a CHM Set whose atomic add returns
    // true only on first insertion); the AtomicInteger is the cheap consequence,
    // not the race protection. The set survives until SessionCache.clear at session
    // stop, so re-sightings of the same pos across chunk-unload/reload do not
    // double-count. Lives on a counter (not derived from SessionCache map sizes) so
    // the JSONL append in invokeOnCompletion can read it without racing the
    // mc.execute { SessionCache.clear() } that the completion handler queues.
    val containers = AtomicInteger(0)

    // Written from both the network/render thread (SessionCache.observeOpenedGui and
    // Entity.markScanned) and the IO drain coroutine (incrementStatistics / PlayerStorable),
    // and read on the drain for the summary, so it must be concurrent like the
    // counters above.
    val dimensions: MutableSet<String> = ConcurrentHashMap.newKeySet()

    val dimensionDescriptors: MutableMap<String, DimensionDescriptor> = ConcurrentHashMap()

    // Insertion-ordered, UUID-deduped record of players whose
    // playerdata/<uuid>.dat actually landed this session. Serialized as the
    // row's players[] at completion. Single-writer (drain coroutine), so no
    // explicit locking. Holds a SessionRecord.PlayerEntry per uuid.
    val capturedPlayers: LinkedHashMap<UUID, PlayerEntry> = linkedMapOf()

    var startedAt: Instant? = null
    val duration: Duration
        get() = startedAt?.let { Clock.System.now() - it } ?: Duration.ZERO

    // HUD-only freeze for chunks/entities/containers, the counter analog of
    // how stoppingStartedAt freezes the timer reading. A chunk that arrives
    // mid-drain (player moved) or a chest opened during SAVE still feeds the
    // underlying counters and the final SessionRecord; the HUD reads the
    // snapshot instead so the numbers stop ticking once the user has
    // committed to ending the session.
    data class CounterSnapshot(
        val chunks: Int,
        val entities: Int,
        val containers: Int,
    )

    @Volatile var stopSnapshot: CounterSnapshot? = null

    fun captureStopSnapshot() {
        stopSnapshot =
            CounterSnapshot(
                chunks = chunks.values.sumOf { it.size },
                entities = entities.size,
                containers = containers.get(),
            )
    }

    fun reset() {
        chunks.clear()
        entities.clear()
        players.clear()
        dimensions.clear()
        dimensionDescriptors.clear()
        containers.set(0)
        capturedPlayers.clear()
        startedAt = Clock.System.now()
        stopSnapshot = null
    }
}
