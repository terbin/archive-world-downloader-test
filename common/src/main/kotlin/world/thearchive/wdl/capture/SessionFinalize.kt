package world.thearchive.wdl.capture

import net.minecraft.SharedConstants
import world.thearchive.wdl.LoaderInfo
import world.thearchive.wdl.REPO_URL
import world.thearchive.wdl.config
import world.thearchive.wdl.config.WdlConfig
import world.thearchive.wdl.config.wdlConfigGson
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.SessionSentinel
import world.thearchive.wdl.storage.StoragePipeline
import world.thearchive.wdl.storage.cache.SessionCache
import world.thearchive.wdl.storage.report.DimensionEntry
import world.thearchive.wdl.storage.report.DownloadJsonlAppender
import world.thearchive.wdl.storage.report.DownloadMarkdownReport
import world.thearchive.wdl.storage.report.DownloadedBy
import world.thearchive.wdl.storage.report.Interruption
import world.thearchive.wdl.storage.report.LoaderEntry
import world.thearchive.wdl.storage.report.SessionRecord
import world.thearchive.wdl.storage.report.SingleplayerEntry
import world.thearchive.wdl.storage.report.StatisticsEntry
import java.nio.file.Files
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.time.Clock

internal fun onDrainComplete() {
    StoragePipeline.doneLingerStartedAt = Clock.System.now()

    // Fallback finalize for termination paths that never drained the
    // SessionRecordStorable: an early drain failure, or the
    // stop-before-subscribe race that drops the queued storeables and re-emits
    // only DownloadDoneStorable. A no-op when the drain already finalized ahead of the zip.
    finalizeSessionRecord()

    // Order is load-bearing: isCapturing falls before isStopping so the derived
    // isActivelyCapturing stays monotonically false from the drain's channel
    // close through cleanup. Swapping these flips the gate to transient true in
    // the gap and lets a render-thread emit race the closed channel.
    CaptureController.isCapturing = false
    CaptureController.isStopping = false
    CaptureController.captureStartPlayer = null
    CaptureController.captureStartIdentity = null
    CaptureController.pendingInterruption = null
    CaptureController.wdlDirectory = null
    CaptureController.sessionRoot = null
    CaptureController.stopTimeServerSnapshot = null
    CaptureController.sourceWorldName = null
    // mc.execute marshals SessionCache.clear()'s render-thread write
    // (player.enderChestInventory) off the IO-continuation thread that
    // invokeOnCompletion runs on.
    CaptureController.gateway.execute { SessionCache.clear() }
}

// Writes the session row to download.jsonl, renders download.md, and deletes
// the crash sentinel. Idempotent via isSessionFinalized so it runs at most once
// per session. The drain reaches it first on a clean finish (via
// SessionRecordStorable, emitted just ahead of WorldArchiveStorable) so the
// zip captures the finalized wdl/ folder rather than a still-active sentinel with
// no completion row; invokeOnCompletion calls it again as the fallback for paths
// that never drained that storeable. Synchronized only as defense in depth: the
// two call sites are sequential (the storeable runs inside the drain, the
// fallback only after the drain's Job completes), never concurrent.
@Synchronized
internal fun finalizeSessionRecord() {
    if (CaptureController.isSessionFinalized) return
    CaptureController.isSessionFinalized = true
    val wdlDirectory = CaptureController.wdlDirectory ?: return
    try {
        val finishedAtIso = DateTimeFormatter.ISO_INSTANT.format(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS))
        val durationSeconds = CaptureController.sessionStartedAt?.let { (Clock.System.now() - it).inWholeSeconds.toInt() } ?: 0
        val row = composeSessionRow(finishedAtIso, durationSeconds)
        val jsonl = wdlDirectory.resolve("download.jsonl")
        DownloadJsonlAppender.append(jsonl, row)
        try {
            val all = DownloadJsonlAppender.readAll(jsonl)
            val priors = all.dropLast(1)
            val markdown =
                DownloadMarkdownReport.render(
                    worldName = CaptureController.currentLevelName,
                    current = row,
                    priors = priors,
                    defaultsJson = wdlConfigGson.toJsonTree(WdlConfig(), WdlConfig::class.java),
                    repoUrl = REPO_URL,
                )
            Files.writeString(wdlDirectory.resolve("download.md"), markdown)
        } catch (e: Exception) {
            log.warn("Failed to render download.md at {}; JSONL is still the source of truth", wdlDirectory, e)
        }
        SessionSentinel.delete(wdlDirectory)
    } catch (e: Exception) {
        log.error("Failed to write download.jsonl at {}", wdlDirectory, e)
    }
}

private fun composeSessionRow(
    finishedAtIso: String,
    durationSeconds: Int,
): SessionRecord {
    val cause: CaptureController.InterruptionCause? =
        CaptureController.pendingInterruption
            ?: StoragePipeline.lastFailure?.let {
                val message =
                    it.localizedMessage?.replace(Regex("\\s+"), " ")?.take(500)
                        ?: it.javaClass.simpleName
                CaptureController.InterruptionCause.Failure(message)
            }
    // Project the in-memory cause to the JSON-wire enum. The enum carries
    // only the kind; the message text flows separately into error_message.
    val interruptedBy: Interruption? =
        when (cause) {
            null -> null
            is CaptureController.InterruptionCause.Disconnect -> Interruption.DISCONNECT
            is CaptureController.InterruptionCause.Failure -> Interruption.ERROR
        }
    // error_message is populated only when interrupted_by == "error".
    val errorMessage = (cause as? CaptureController.InterruptionCause.Failure)?.message

    // captureStartIdentity is set in start() on the render thread, holds
    // only name + uuid (no LocalPlayer back-ref), and stays populated until
    // invokeOnCompletion's tail clears it. mc.player on the IO thread is
    // unsafe; do not fall back to it.
    val downloadedBy =
        CaptureController.captureStartIdentity ?: run {
            // captureStartIdentity was null at start(); start() bails in that
            // case via wdl.log.error.no_player_at_start. This branch is only
            // reachable if state was corrupted, so emit a placeholder rather
            // than throwing inside the completion handler.
            DownloadedBy("(unknown)", java.util.UUID(0L, 0L))
        }

    val dims =
        SessionStatistics.chunks.entries
            .sortedBy { it.key }
            .map { (path, set) ->
                val descriptor = SessionStatistics.dimensionDescriptors[path]
                DimensionEntry(
                    path = path,
                    chunkCount = set.size,
                    minSectionY = descriptor?.minSectionY,
                    maxSectionY = descriptor?.maxSectionY,
                    dimensionType = descriptor?.dimensionType,
                )
            }

    val players = SessionStatistics.capturedPlayers.values.toList()
    val loaderInfo = LoaderInfo.loader()

    return SessionRecord(
        downloadID = CaptureController.downloadID,
        startedAt = CaptureController.sessionStartedAtIso!!,
        finishedAt = finishedAtIso,
        durationSeconds = durationSeconds,
        downloadedBy = downloadedBy,
        wdlVersion = LoaderInfo.version(),
        mcVersion = SharedConstants.getCurrentVersion().name,
        loader = LoaderEntry(loaderInfo.name(), loaderInfo.version()),
        interruptedBy = interruptedBy,
        errorMessage = errorMessage,
        statistics =
            StatisticsEntry(
                chunksCaptured = SessionStatistics.chunks.values.sumOf { it.size },
                entitiesCaptured = SessionStatistics.entities.size,
                containers = SessionStatistics.containers.get(),
                playersWritten = SessionStatistics.players.size,
            ),
        server = CaptureController.stopTimeServerSnapshot,
        singleplayer = CaptureController.sourceWorldName?.let { SingleplayerEntry(it) },
        dimensions = dims,
        players = players,
        settingsSnapshot = wdlConfigGson.toJsonTree(config, WdlConfig::class.java),
    )
}
