package world.thearchive.wdl.storage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.minecraft.world.level.Level
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess
import net.minecraft.world.level.validation.ContentValidationException
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.capture.Notifier
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.log
import world.thearchive.wdl.mc
import world.thearchive.wdl.storage.report.ChunkLogAppender
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

// DownloadDoneStorable signal: thrown from DrainState.process when the queue tail
// arrives (Storable that implements DownloadDoneStorable), caught at runDrain's outer
// try/catch to exit the for-loop without unwinding through the storeable
// dispatcher. Declared as an object subclass of Throwable with stack-trace
// generation disabled (the four `Throwable(message, cause, enableSuppression,
// writableStackTrace)` arguments) so the JVM does not allocate a stack on
// each emit, since the type is identity-only control flow. NOT a
// CancellationException so coroutine cancellation paths stay distinct.
internal object StopCollectingException : Throwable(null, null, false, false)

internal object StoragePipeline {
    // Per-drain mutable state. Set in launch() and replaced on each subsequent
    // launch(); never nulled at drain end so HUD readers (emittedAtStop, consumedCount,
    // lastFailure) survive into the done-linger / disconnect-attribution windows.
    @Volatile
    private var current: DrainState? = null

    // HUD-visible accessors read through current; nulls fall back to the
    // pre-first-drain defaults so the HUD overlay handles "no drain ever ran".
    internal val lastStored: HudStorable? get() = current?.lastStored
    internal val consumedCount: Long get() = current?.consumed?.get() ?: 0L
    internal val emittedAtStop: Long get() = current?.emittedAtStop ?: -1L
    internal val withinFraction: Float get() = current?.withinFraction ?: 0f
    internal val lastFailure: Throwable? get() = current?.lastFailure
    internal val cachedStorages: MutableMap<String, RegionStorage>?
        get() = current?.cachedStorages

    // Per-drain BufferedWriter pool for ChunkLogAppender. Null between drains;
    // ChunkStorable.appendChunkLog passes this through so first-row-per-
    // dimension opens a writer, subsequent rows reuse it, drain cleanup closes
    // all of them. Pre-drain emits would have nothing to write to anyway.
    internal val cachedChunkLogWriters: MutableMap<String, java.io.BufferedWriter>?
        get() = current?.cachedChunkLogWriters

    internal fun recordWithinFraction(fraction: Float) = current?.recordWithinFraction(fraction)

    internal fun snapshotEmittedAtStop() = current?.snapshotEmittedAtStop()

    // Cross-drain UI lifecycle flags managed by CaptureController / Events; live
    // outside DrainState because they straddle the drain boundary (a finished
    // drain still drives done-linger before the next launch).
    @Volatile internal var doneLingerStartedAt: Instant? = null

    @Volatile internal var stoppingStartedAt: Instant? = null

    // Survives the whole client session; one drain alive at a time. SupervisorJob
    // so an internal coroutine failure (we don't currently spawn any, but future-
    // proofs) doesn't cancel the parent and lock out further captures.
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO + CoroutineName("wdl-storage-drain"),
        )
    private var drainJob: Job? = null

    fun emit(storeable: Storable) {
        val identifier = storeable::class.simpleName ?: "Storable"
        val state =
            current ?: run {
                // Pre-launch or no-drain-yet window. A stale chunk-load callback
                // firing here would otherwise vanish silently.
                log.warn("emit with no active drain channel: $identifier")
                return
            }
        // Channel.UNLIMITED so emit() never has to drop a Storable on burst load
        // (initial view-distance sync, mass chunk-unload): trySend on UNLIMITED can
        // only fail when the channel is closed, which happens after the drain's
        // cleanup tail runs. Closed-after-drain races escalate to a chat error so
        // the dropped artifact is visible to the user.
        if (state.channel.trySend(storeable).isSuccess) {
            state.emitted.incrementAndGet()
            return
        }
        log.warn("emit after drain channel close: $identifier")
        Notifier.sendError(
            "wdl.log.error.storeable_dropped",
            identifier,
        )
    }

    // Defense-in-depth precondition; capture-state gating happens outside
    // this function, so this only fires on direct misuse.
    internal fun launch(
        levelName: String,
        onSubscribed: (drainAlive: () -> Boolean) -> Unit = {},
    ): Job {
        check(drainJob?.isActive != true) { "Drain already running" }
        val state = DrainState(levelName, Channel(Channel.UNLIMITED))
        current = state
        // Snapshot LevelStorageSource AND the initial Level on the caller's
        // thread (render thread) so runDrain on IO never reads mc.*.
        // levelSource is set once at Minecraft construction and never mutates,
        // but mc.level is the live ClientLevel and reading it from IO would
        // race the next portal swap. The session-start CoverageScanner needs the
        // Level to derive both the dimension key and the disk-folder TYPE; pass it
        // through instead of reading mc.* later.
        val levelSource = mc.levelSource
        val initialLevel = mc.level
        // Single player keeps the authoritative live ender chest, so PlayerEnderItemsRecovery
        // must not seed stale disk contents over it; captured here on the render thread
        // because mc must not be read from IO.
        val isLocalServer = mc.isLocalServer
        return scope
            .launch {
                runDrain(state, onSubscribed, levelSource, initialLevel, isLocalServer)
            }.also { drainJob = it }
    }

    private suspend fun runDrain(
        state: DrainState,
        onSubscribed: (drainAlive: () -> Boolean) -> Unit,
        levelSource: LevelStorageSource,
        initialLevel: Level?,
        isLocalServer: Boolean,
    ) {
        SessionStatistics.reset()

        try {
            log.info("Started download")
            levelSource.validateAndCreateAccess(state.levelName).use { openSession ->
                val root = openSession.getLevelPath(LevelResource.ROOT)
                CaptureController.sessionRoot = root
                // Reseed cross-session chunk coverage for the dimension the player
                // is in right now; further dimension-enters during the session are seeded
                // lazily by Events.onPostRespawn (dispatched onto launchOnIO).
                // Iterating a hard-coded vanilla list here would miss Multiverse-
                // Core worlds whose ResourceKey is the world's NamespacedKey
                // rather than minecraft:the_nether / minecraft:overworld /
                // minecraft:the_end. See CoverageScanner for the routing details.
                initialLevel?.let { CoverageScanner.seedIfNeeded(root, it) }
                // Stage prior-session container-entity inventory by UUID so that
                // CachedEntity.cache can re-hydrate a fresh empty live entity on
                // observation. Same-class fix as the chunk-side block-entity filter in
                // ChunkStorable: without it, a resumed save would write empty
                // entity NBT through the regular chunk-save merge and overwrite the
                // disk's captured Items at the next chunk-unload. Order matters
                // relative to the channel iteration below: every chunk-load arrives
                // as a BlockEntityMigrationStorable emit which the iterator processes only
                // after the loop starts, so staging here is observed by every
                // subsequent CachedEntity.cache call.
                EntityRecoveryScanner.run(openSession)
                // Player-side counterpart: rebuild capturedEnderItems from the prior
                // session's level.dat Player tag before any stop-time write, so a resume
                // that never reopens the chest keeps the disk's ender items. Staged here
                // (drain thread) like the scanner above; read on the render thread at stop,
                // hence capturedEnderItems is @Volatile.
                PlayerEnderItemsRecovery.run(openSession, isLocalServer, initialLevel?.registryAccess())

                // Any emit landing before the for-loop is buffered (UNLIMITED).
                // mc.execute hops to the render thread because callers typically
                // seed the flow from mc.world state, which the render thread
                // mutates each tick. The drainAlive predicate lets the callback
                // detect, when it finally runs, that a fast stop already drove
                // this drain through its cleanup tail and closed the channel.
                mc.execute { onSubscribed { !state.terminated } }

                for (storeable in state.channel) {
                    state.process(storeable, openSession)
                }
            }
        } catch (_: StopCollectingException) {
            log.info("Canceled download flow")
        } catch (e: IOException) {
            state.lastFailure = e
            log.error("IOException: Failed to create session for ${state.levelName}", e)
            Notifier.sendError("wdl.log.error.failed_to_create_session", state.levelName, e.localizedMessage)
        } catch (e: ContentValidationException) {
            state.lastFailure = e
            log.error("SymlinkValidationException: Failed to create session for ${state.levelName}", e)
            Notifier.sendError("wdl.log.error.failed_to_create_session", state.levelName, e.localizedMessage)
        } catch (_: CancellationException) {
            log.info("Canceled download thread")
        } catch (e: Throwable) {
            state.lastFailure = e
            log.error("Unhandled storage flow error", e)
            Notifier.sendError("wdl.log.error.unhandled_drain_failure", state.levelName, e.localizedMessage)
        }

        // Close before storage tear-down so any late emit() lands in the
        // post-close escalation rather than queueing into a dead drain. Mark the
        // drain terminated in the same breath so the start-seed callback, if it
        // is still queued on the render thread, skips itself rather than seeding
        // ~150 storeables into the just-closed channel.
        state.terminated = true
        state.channel.close()

        // Flush and close any chunk-log writers opened during the drain. Runs
        // before cachedStorages to keep "close every appendable file before
        // teardown" axis-aligned.
        ChunkLogAppender.closeAllWriters(state.cachedChunkLogWriters)

        // Close each storage independently: RegionStorage.close()
        // rethrows any IOException collected while closing its RegionFiles, so an
        // unguarded forEach would abort on the first failure and strand the
        // remaining open handles (skipping their final fsync) for the session.
        state.cachedStorages.values.forEach { storage ->
            try {
                storage.close()
            } catch (e: IOException) {
                log.error("Failed to close region storage during drain cleanup", e)
            }
        }
        state.lastStored = null
        log.info("Finished download")
        // Lifecycle flag cleanup and any post-drain side effects live in the
        // caller's job.invokeOnCompletion handler so the drain does not reach
        // back into orchestrator state.
    }

    // Internal entry point for one-off IO work that should run on the storage
    // scope. Shares the SupervisorJob with the active drain, so an in-flight
    // job is canceled at session-end via requestShutdown like the drain
    // itself; failures do not propagate to the drain because the
    // SupervisorJob isolates siblings.
    internal fun launchOnIO(block: suspend () -> Unit): Job = scope.launch { block() }

    // JVM-shutdown entry point. Cancels the drain Job (which throws
    // CancellationException at the channel-receive suspension; runDrain's
    // catch falls through to the cleanup tail that closes ChunkLog writers
    // and each RegionStorage, finalizing .mca headers on disk
    // before JVM exit). Bounded by a grace timeout so a hung close cannot
    // stall the shutdown hook indefinitely; after the timeout, the JVM
    // proceeds with exit and any still-open RegionFile is reaped by the OS,
    // which is the pre-fix baseline behavior. Idempotent: a no-active-drain
    // call only cancels the scope.
    internal fun requestShutdown() {
        val job = drainJob
        if (job == null || !job.isActive) {
            scope.cancel()
            return
        }
        runBlocking {
            withTimeoutOrNull(SHUTDOWN_GRACE) { job.cancelAndJoin() }
        }
        scope.cancel()
    }

    private val SHUTDOWN_GRACE: Duration = 5.seconds
}
