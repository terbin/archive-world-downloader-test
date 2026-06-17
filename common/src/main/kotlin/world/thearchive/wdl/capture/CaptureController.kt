package world.thearchive.wdl.capture

import net.minecraft.FileUtil
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.level.saveddata.maps.MapItemSavedData
import world.thearchive.wdl.config
import world.thearchive.wdl.isSameDirectoryAs
import world.thearchive.wdl.log
import world.thearchive.wdl.resolveContained
import world.thearchive.wdl.storage.BlockEntityMigrationStorable
import world.thearchive.wdl.storage.ChunkStorable
import world.thearchive.wdl.storage.DownloadDoneStorable
import world.thearchive.wdl.storage.PlayerStorable
import world.thearchive.wdl.storage.StoragePipeline
import world.thearchive.wdl.storage.cache.CachedEntity
import world.thearchive.wdl.storage.cache.SessionCache
import world.thearchive.wdl.storage.report.DownloadedBy
import world.thearchive.wdl.storage.report.ServerEntry
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant

object CaptureController {
    // Internal call-site signal carrying KIND + optional message. Distinct
    // from world.thearchive.wdl.storage.report.Interruption (the
    // JSON-serialized enum, kind-only); composeSessionRow translates between
    // them.
    internal sealed interface InterruptionCause {
        data object Disconnect : InterruptionCause

        data class Failure(
            val message: String,
        ) : InterruptionCause
    }

    @Volatile
    var isCapturing = false
        internal set

    // Stop-time interruption cause for the SessionRecord; consumed and
    // cleared at session completion.
    @Volatile
    internal var pendingInterruption: InterruptionCause? = null

    // True between the first stop() call and the drain's cleanup running.
    // Re-entries during this window (stale-button clicks, onClientDisconnect)
    // would otherwise re-emit the whole SessionCache and spam chat.
    @Volatile
    internal var isStopping = false

    // True only while a capture session is gathering new data; false during the
    // stop window so render-thread event handlers stop emitting before the
    // drain channel closes. Reads two volatiles non-atomically; onDrainComplete
    // flips them in an order that preserves monotonic-falling, so no
    // transient-true window exists after the channel closes.
    internal val isActivelyCapturing: Boolean
        get() = isCapturing && !isStopping

    // True from the merge-confirm Yes branch through the WorldBackup zip,
    // reset just before capture resumes. No new capture starts while this
    // is true, so no entry point (keybind, auto-on-join, download-screen Start)
    // races the in-flight backup. Not @Volatile: it is written and read
    // only on the client thread, with the worker coroutine touching it
    // solely through the mc.execute hop, unlike isCapturing / isStopping which
    // the drain reads cross-thread.
    internal var isBackingUp = false

    // True once the current session's record has been written (download.jsonl +
    // download.md) and the crash sentinel deleted. finalizeSessionRecord() reads
    // it so the work runs exactly once whether it is reached first by the drain's
    // SessionRecordStorable (the clean path) or by invokeOnCompletion's
    // fallback (early-failure / stop-before-subscribe paths). Reset in start().
    @Volatile
    internal var isSessionFinalized = false

    // currentLevelName is the on-disk save folder (potentially date-suffixed);
    // currentLevelDisplayName is the verbatim user-typed base name, which is
    // what LevelDataStorable writes to level.dat's LevelName NBT so MC's world
    // list shows "test6" rather than "test6-2026-05-29". Both are assigned in
    // beginSession() before any reader runs; the empty-string defaults exist
    // only so a leaked read shows blank rather than a debug placeholder.
    internal var currentLevelName: String = ""
    internal var currentLevelDisplayName: String = ""

    // Last-resort fallback for stop time when mc.player has already been
    // nulled by MC's disconnect cleanup. Nulled at stop end and again on
    // drain completion so the LocalPlayer (and its back-references to
    // ClientLevel / ClientPacketListener) is GC-eligible before the drain's
    // long zip phase runs, and so an early failure path that never reaches
    // stop() does not leak the ref.
    internal var captureStartPlayer: LocalPlayer? = null

    // Identity-only snapshot of the downloader for the IO-thread consumer in
    // composeSessionRow. The drain coroutine must never reach across into a
    // live LocalPlayer (mc.player on the IO thread is unsafe), and the
    // SessionRecord row only needs the name + uuid pair, so this holder keeps
    // the IO read independent of captureStartPlayer's earlier-GC lifecycle.
    @Volatile
    internal var captureStartIdentity: DownloadedBy? = null

    @Volatile
    internal var downloadID: UUID = UUID(0L, 0L)

    @Volatile
    internal var serverAddressSnapshot: String? = null

    @Volatile
    internal var sessionStartedAtIso: String? = null

    @Volatile
    internal var sessionStartedAt: Instant? = null

    @Volatile
    internal var wdlDirectory: Path? = null

    // Save-folder root for the active capture; sibling to wdlDirectory. Populated
    // in StoragePipeline.runDrain once the LevelStorageAccess resolves the path,
    // so the post-respawn dispatch (Events.onPostRespawn) can call CoverageScanner
    // later in the session without grabbing a LevelStorageAccess lock. Null
    // when no capture is active. @Volatile because the storage-thread writer
    // and client-thread readers are different threads.
    @Volatile
    internal var sessionRoot: Path? = null

    // Source world folder name for SP, snapshotted at start() before the
    // integrated server can be torn down. Null on MP. Consumed by the sentinel
    // payload and composeSessionRow's SingleplayerEntry.
    @Volatile
    internal var sourceWorldName: String? = null

    // Stop-time live snapshot of server state that invokeOnCompletion needs
    // (brand, motd, version, view/sim distance). Populated on the render thread
    // in stop() before MC's disconnect cleanup can null mc.networkHandler /
    // mc.world; consumed on the IO thread in composeSessionRow. Null on SP and
    // before stop() runs.
    @Volatile
    internal var stopTimeServerSnapshot: ServerEntry? = null

    // Single MC-singleton seam. Production code never touches mc directly
    // through this object; every state-transition path goes through gateway.
    // Tests swap this field to a fake before calling start/stop/etc. so the
    // orchestration runs without a live Minecraft.getInstance(). See
    // ClientGateway.kt for the contract.
    internal var gateway: ClientGateway = MinecraftClientGateway

    internal val levelName: String
        get() =
            if (gateway.isLocalServer) {
                gateway.singleplayerServer
                    ?.motd
                    ?.substringAfter(" - ")
                    .sanitizedOrNull() ?: "Singleplayer"
            } else {
                gateway.connection
                    ?.serverData
                    ?.ip
                    .sanitizedOrNull() ?: "Multiplayer"
            }

    private fun String?.sanitizedOrNull(): String? = this?.sanitizeWorldName()?.ifBlank { null }

    fun toggleCapture() {
        if (isCapturing) stop() else start()
    }

    // verbatim means the supplied name is the exact on-disk folder name and the
    // length cap + date suffix must not mangle it (the Recover action, an
    // explicit existing-world row selection, or the merge popup's yes branch all
    // pass it). confirmed means the user has already approved overwriting a
    // pre-existing folder so the merge popup must not fire again. The two are
    // independent: a row-Download click is verbatim (use the folder name as-is)
    // but not confirmed (the popup still asks before merging into it).
    fun start(
        customName: String? = null,
        verbatim: Boolean = false,
        confirmed: Boolean = false,
    ) {
        if (isBackingUp) {
            log.info("start() ignored: a pre-merge backup is still in progress")
            return
        }
        StoragePipeline.doneLingerStartedAt = null
        StoragePipeline.stoppingStartedAt = null
        if (isCapturing) {
            Notifier.sendError("wdl.log.error.already_capturing", currentLevelName)
            return
        }

        if (gateway.isLocalServer) {
            Notifier.sendInfo("wdl.log.info.singleplayer_capture")
        }

        val baseName = deriveBaseName(customName, verbatim) ?: return
        val potentialName = withDateSuffix(baseName, verbatim)

        // Refuse a download into the world currently open in singleplayer. Its
        // session.lock is held by the integrated server, so the drain's own
        // LevelStorageAccess would fail, and the open world is already complete
        // on disk. Checked before the merge prompt so no pre-merge backup runs.
        if (gateway.isLocalServer) {
            val targetDirectory = gateway.levelSource.baseDir.resolveContained(potentialName)
            if (gateway.loadedWorldDirectory?.isSameDirectoryAs(targetDirectory) == true) {
                Notifier.sendError("wdl.log.error.cannot_download_loaded_world")
                return
            }
        }

        // A pre-existing target folder prompts a merge-confirm popup unless the
        // user has already approved the overwrite. The popup resumes the capture
        // from its own yes branch, so bail here.
        if (!confirmed && promptMergeIfExists(baseName, potentialName)) return

        beginSession(potentialName, baseName)
    }

    // Sets up session identity, reconciles any prior crash, writes the start
    // sentinel and eager icon, then launches the drain coroutine and flips
    // isCapturing. Reached only once the target name is resolved and any merge
    // prompt has been answered.
    private fun beginSession(
        potentialName: String,
        baseName: String,
    ) {
        SessionCache.clear()
        currentLevelName = potentialName
        currentLevelDisplayName = baseName

        // Done before the drain launch so the drain coroutine sees a populated
        // wdlDirectory / downloadID.
        val now = java.time.Instant.now()
        setupSessionIdentity(now)

        val targetWorldDirectory =
            gateway.levelSource.baseDir.resolveContained(potentialName) ?: run {
                log.error("Refusing session-dir creation outside saves dir for '$potentialName'")
                Notifier.sendError("wdl.log.error.invalid_world_name", potentialName)
                return
            }
        val wdlDirectory = targetWorldDirectory.resolve("wdl")
        Files.createDirectories(wdlDirectory)
        this.wdlDirectory = wdlDirectory

        // Reconcile any prior crashed session; append crash row, delete sentinel.
        reconcilePriorCrash(wdlDirectory)

        val downloader =
            gateway.player ?: run {
                log.error("No client player at session start; aborting")
                Notifier.sendError("wdl.log.error.no_player_at_start")
                return
            }
        // Write the current session's sentinel before any artifact work begins.
        writeStartSentinel(wdlDirectory, downloader)

        // Eagerly write icon.png with MP-then-SP fallback.
        writeIconAtStart(potentialName)

        captureStartPlayer = downloader
        captureStartIdentity = DownloadedBy(downloader.name.string, downloader.uuid)
        Notifier.sendDownloadStarted(potentialName)
        log.info("Started download of $potentialName")
        if (config.debug.logSettings) logCaptureSettingsState()

        // Attach before flipping isCapturing; a near-instant drain failure must
        // not complete the Job before its completion handler is registered.
        // invokeOnCompletion fires on every termination path (normal exit via
        // StopCollectingException, createSession failures, cancellation, generic
        // Throwable), all of which the drain's try/catch funnels into Job
        // completion.
        val job = launchDrain(potentialName)
        job.invokeOnCompletion { onDrainComplete() }
        gateway.connection?.send(ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.REQUEST_STATS))
        isCapturing = true
    }

    private fun launchDrain(potentialName: String) =
        StoragePipeline.launch(potentialName) { drainAlive ->
            // Dispatched onto the render thread at drain launch, so by the time it
            // runs a fast stop may have driven the drain through its cleanup tail.
            // startSeedAction picks the action from the state observed right now;
            // see its doc for why liveness has to win over the stop / level checks.
            when (startSeedAction(drainAlive(), isStopping, gateway.level != null)) {
                // The drain already closed its channel: anything emitted now would
                // land in the dead channel and escalate as a spurious drop.
                StartSeedAction.NONE -> {
                    return@launch
                }

                // Stop or disconnect requested before this subscriber existed but
                // while the drain was still live: re-emit the done tail so the
                // collect loop reaches cleanup. The UNLIMITED channel already
                // buffers stop()'s own DownloadDoneStorable, so this is a backstop.
                StartSeedAction.SIGNAL_DONE -> {
                    StoragePipeline.emit(DownloadDoneStorable())
                }

                // Normal start: capture current world state.
                StartSeedAction.SEED -> {
                    try {
                        syncCacheFromWorldState()
                    } catch (e: Throwable) {
                        log.error("Initial download sync failed for $potentialName", e)
                        Notifier.sendError("wdl.log.error.initial_sync_failed", potentialName, e.localizedMessage)
                    }
                }
            }
        }

    fun stop() {
        stop(null)
    }

    internal fun stop(interruption: InterruptionCause?) {
        if (!isCapturing) {
            Notifier.sendError("wdl.log.error.not_capturing")
            return
        }
        if (isStopping) {
            log.info("stop() ignored: drain already in progress for $currentLevelName")
            return
        }
        pendingInterruption = interruption ?: pendingInterruption
        StoragePipeline.stoppingStartedAt = Clock.System.now()
        SessionStatistics.captureStopSnapshot()
        isStopping = true

        val snapshot = snapshotClientStateForStop()
        stopTimeServerSnapshot = snapshotServerStateForStop(snapshot)

        val mapStatesSnapshot: Map<MapId, MapItemSavedData> =
            snapshot.world
                ?.allMapData
                ?.toMap()
                .orEmpty()

        log.info("Stopping download of $currentLevelName")
        emitStopStorables(snapshot, mapStatesSnapshot)

        // Release the live LocalPlayer ref before the drain processes
        // WorldArchiveStorable's zip phase (potentially many seconds), so
        // the player's ClientLevel / ClientPacketListener back-references can
        // be reclaimed. The IO drain's identity reads at completion go
        // through captureStartIdentity instead.
        captureStartPlayer = null
    }

    // Render-thread only: invoked from StoragePipeline.launch's onSubscribed via
    // mc.execute. Reads mc.level / mc.level.chunkSource.storage / world.entitiesForRendering
    // which the network thread mutates each tick, so the mc.execute hop in
    // launchDrain is load-bearing.
    internal fun syncCacheFromWorldState() {
        val world = gateway.level ?: return
        val storage = world.chunkSource.storage
        val diameter = storage.viewRange

        var droppedChunks = 0
        val droppedEntityTypes = mutableMapOf<String, Int>()

        repeat(diameter * diameter) { i ->
            storage.getChunk(i)?.let { chunk ->
                val pos = chunk.pos
                if (storage.inRange(pos.x, pos.z)) {
                    ChunkStorable(chunk).cache()
                    StoragePipeline.emit(BlockEntityMigrationStorable(chunk))
                } else {
                    droppedChunks++
                }
            }
        }

        world.entitiesForRendering().forEach { entity ->
            val pos = entity.chunkPosition()
            if (storage.inRange(pos.x, pos.z)) {
                if (entity is Player) {
                    PlayerStorable(entity).cache()
                } else {
                    CachedEntity(entity).cache()
                }
            } else {
                val key = EntityType.getKey(entity.type)?.toString() ?: "<unknown>"
                droppedEntityTypes.merge(key, 1, Int::plus)
            }
        }

        if (config.debug.logSeedingPhaseDrops && (droppedChunks > 0 || droppedEntityTypes.isNotEmpty())) {
            log.info(
                "Seeding pass dropped {} out-of-radius chunk(s) and {} out-of-radius entity slot(s) by type: {}",
                droppedChunks,
                droppedEntityTypes.values.sum(),
                droppedEntityTypes,
            )
        }
    }
}

// Windows reserved device names (case-insensitive); none of these can
// exist as a folder. FileUtil.sanitizeName replaces `.` with `_`, so
// `CON.txt` collapses to `CON_txt` and the guard only needs the bare
// forms.
private val RESERVED_DEVICE_NAMES =
    setOf(
        "CON",
        "PRN",
        "AUX",
        "NUL",
        "COM1",
        "COM2",
        "COM3",
        "COM4",
        "COM5",
        "COM6",
        "COM7",
        "COM8",
        "COM9",
        "LPT1",
        "LPT2",
        "LPT3",
        "LPT4",
        "LPT5",
        "LPT6",
        "LPT7",
        "LPT8",
        "LPT9",
    )

internal fun String.sanitizeWorldName(): String {
    // MC's FileUtil.sanitizeName replaces SharedConstants.ILLEGAL_FILE_CHARACTERS
    // (control chars + path chars + NUL) and the `.` `/` `"` trio with `_`, then
    // truncates to MC's per-OS filename ceiling. That closes the leading-dot
    // and control-char gap the hand-rolled regex used to miss. Trailing
    // space is the only thing left to trim because Windows silently drops it.
    // Reserved device names are still prefixed so they can exist as folders.
    val cleaned = FileUtil.sanitizeName(this).trimEnd(' ')
    if (cleaned.isEmpty()) return ""
    return if (cleaned.uppercase() in RESERVED_DEVICE_NAMES) "_$cleaned" else cleaned
}
