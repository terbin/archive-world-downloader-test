package world.thearchive.wdl.storage

import kotlinx.coroutines.channels.Channel
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess
import java.util.concurrent.atomic.AtomicLong

// Per-drain mutable state. Owned by StoragePipeline.current and replaced on each
// launch(). Living in its own type lets unit tests exercise processStorable
// without booting StoragePipeline's singleton scope/channel/mc snapshot machinery:
// construct a DrainState, hand it Storables, observe lastStored/consumed/etc.
//
// Reader/writer threading: emitted/consumed/_emittedAtStop use AtomicLong so the
// HUD's render-thread reads see a coherent snapshot while the IO drain mutates.
// lastStored and _withinFraction are @Volatile for the same reason. cachedStorages
// is single-threaded (drain coroutine only).
internal class DrainState(
    val levelName: String,
    val channel: Channel<Storable>,
) {
    @Volatile var lastStored: HudStorable? = null

    val emitted = AtomicLong(0)
    val consumed = AtomicLong(0)
    private val _emittedAtStop = AtomicLong(-1)
    val emittedAtStop: Long get() = _emittedAtStop.get()

    fun snapshotEmittedAtStop() = _emittedAtStop.set(emitted.get())

    @Volatile private var _withinFraction: Float = 0f
    val withinFraction: Float get() = _withinFraction

    fun recordWithinFraction(fraction: Float) {
        _withinFraction = fraction.coerceIn(0f, 1f)
    }

    @Volatile var lastFailure: Throwable? = null

    // Flipped true in runDrain's cleanup tail, alongside channel.close(). The
    // start-seed callback is dispatched onto the render thread at drain launch
    // but may not run until after a fast stop has already closed this channel
    // and finished cleanup; it reads this flag (drain-scoped, so a later drain's
    // state cannot mask it) to skip seeding into the dead channel. @Volatile
    // because the IO drain writes it and the render thread reads it.
    @Volatile var terminated: Boolean = false

    val cachedStorages: MutableMap<String, RegionStorage> = mutableMapOf()

    // Per-drain BufferedWriter cache keyed by chunk-log path string. Single-
    // threaded along with the drain coroutine, so a plain MutableMap suffices.
    // ChunkLogAppender.append opens the writer lazily on first use and the
    // drain-cleanup tail closes every entry.
    val cachedChunkLogWriters: MutableMap<String, java.io.BufferedWriter> = mutableMapOf()

    // Drains one storeable: resets per-item fraction, gates on shouldStore, claims
    // the HUD "last stored" line before store() runs so slow storeables (Compress,
    // big MapData) render their own label during execution instead of leaving the
    // previous fast storeable's text lingering for the duration, runs the work, and
    // throws StopCollectingException on DownloadDoneStorable to exit the for-loop.
    fun process(
        storeable: Storable,
        openSession: LevelStorageAccess,
    ) {
        _withinFraction = 0f
        consumed.incrementAndGet()
        if (!storeable.shouldStore()) return

        if (storeable is HudStorable) {
            lastStored = storeable
        }

        storeable.store(openSession)

        if (storeable is DownloadDoneStorable) {
            throw StopCollectingException
        }
    }
}
