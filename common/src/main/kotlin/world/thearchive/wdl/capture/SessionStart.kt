package world.thearchive.wdl.capture

import net.minecraft.SharedConstants
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.level.storage.LevelResource
import world.thearchive.wdl.LoaderInfo
import world.thearchive.wdl.MAX_LEVEL_NAME_LENGTH
import world.thearchive.wdl.config
import world.thearchive.wdl.config.WdlConfig
import world.thearchive.wdl.config.wdlConfigGson
import world.thearchive.wdl.log
import world.thearchive.wdl.resolveContained
import world.thearchive.wdl.storage.SentinelPayload
import world.thearchive.wdl.storage.SessionSentinel
import world.thearchive.wdl.storage.report.DownloadJsonlAppender
import world.thearchive.wdl.storage.report.DownloadedBy
import world.thearchive.wdl.storage.report.LoaderEntry
import world.thearchive.wdl.storage.report.ServerEntry
import world.thearchive.wdl.storage.report.SingleplayerEntry
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.time.Clock

private val DATED_NAME_REGEX = Regex(""".*-\d{4}-\d{2}-\d{2}$""")

// Verbatim names skip the length cap because they are the on-disk folder
// name verbatim and would otherwise truncate past MAX_LEVEL_NAME_LENGTH.
// Returns null on a rejected name (an error has been sent already);
// otherwise the sanitized base name, falling back to the derived
// levelName when blank or absent.
internal fun deriveBaseName(
    customName: String?,
    verbatim: Boolean,
): String? {
    if (customName == null) return CaptureController.levelName
    if (!verbatim && customName.length > MAX_LEVEL_NAME_LENGTH) {
        Notifier.sendError(
            "wdl.log.error.world_name_too_long",
            customName,
            MAX_LEVEL_NAME_LENGTH,
        )
        return null
    }
    return customName.sanitizeWorldName().ifBlank { CaptureController.levelName }
}

// The date suffix is skipped for a verbatim (exact-existing-folder) name,
// when the appendDateSuffix setting is off, or when the typed name already
// ends in a date.
internal fun withDateSuffix(
    baseName: String,
    verbatim: Boolean,
): String =
    if (verbatim || !config.download.output.appendDateSuffix || baseName.matches(DATED_NAME_REGEX)) {
        baseName
    } else {
        "$baseName-${LocalDate.now()}"
    }

internal fun setupSessionIdentity(now: Instant) {
    CaptureController.downloadID = UUID.randomUUID()
    CaptureController.sessionStartedAtIso = DateTimeFormatter.ISO_INSTANT.format(now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS))
    CaptureController.sessionStartedAt = Clock.System.now()
    CaptureController.serverAddressSnapshot =
        CaptureController.gateway.connection
            ?.serverData
            ?.ip
    CaptureController.sourceWorldName =
        if (CaptureController.gateway.isLocalServer) {
            // Folder name of the integrated server's loaded-world directory: the
            // on-disk save id, distinct from the motd " - " parse the levelName
            // getter uses for display.
            CaptureController.gateway.loadedWorldDirectory
                ?.fileName
                ?.toString()
        } else {
            null
        }
    CaptureController.stopTimeServerSnapshot = null // populated in stop()
    CaptureController.isSessionFinalized = false
}

internal fun reconcilePriorCrash(wdlDirectory: Path) {
    val reconcile = SessionSentinel.reconcile(wdlDirectory)
    reconcile.synthesizedRow?.let { row ->
        try {
            DownloadJsonlAppender.append(wdlDirectory.resolve("download.jsonl"), row)
        } catch (e: Exception) {
            log.warn("Failed to append crash-synthesized row to download.jsonl at {}", wdlDirectory, e)
        }
    }
}

internal fun writeStartSentinel(
    wdlDirectory: Path,
    downloader: LocalPlayer,
) {
    val loaderInfo = LoaderInfo.loader()
    val sentinelPayload =
        SentinelPayload(
            downloadID = CaptureController.downloadID,
            startedAt = CaptureController.sessionStartedAtIso!!,
            wdlVersion = LoaderInfo.version(),
            mcVersion = SharedConstants.getCurrentVersion().name,
            loader = LoaderEntry(loaderInfo.name(), loaderInfo.version()),
            downloadedBy = DownloadedBy(downloader.name.string, downloader.uuid),
            server = serverEntryFromLive(),
            singleplayer = CaptureController.sourceWorldName?.let { SingleplayerEntry(it) },
            settingsSnapshot = wdlConfigGson.toJsonTree(config, WdlConfig::class.java),
        )
    SessionSentinel.write(wdlDirectory, sentinelPayload)
}

private fun serverEntryFromLive(): ServerEntry? {
    // `server: null` on a singleplayer download. Gate explicitly even
    // though SP's networkHandler.serverInfo is typically null already; a
    // future MC version could populate a synthetic SP entry and we want
    // server / singleplayer to stay mutually exclusive in the row.
    if (CaptureController.gateway.isLocalServer) return null
    val handler = CaptureController.gateway.connection ?: return null
    val serverData = handler.serverData ?: return null
    return ServerEntry(
        address = serverData.ip,
        brand = handler.serverBrand(),
        motd = serverData.motd.string,
        version = serverData.version.string,
        // view/sim distance are read at stop time, not at sentinel write
        // time, so the sentinel captures null here. A crash-synthesized row
        // then honestly reports "unknown" rather than guessing zero.
        viewDistance = null,
        simulationDistance = null,
    )
}

internal fun writeIconAtStart(worldName: String) {
    val targetWorldDirectory =
        CaptureController.gateway.levelSource.baseDir
            .resolveContained(worldName) ?: run {
            log.warn("Refusing eager icon write outside saves dir for '$worldName'")
            return
        }
    // Centralizes the on-disk filename through MC's own constant; pre-session
    // (no LevelStorageAccess yet) we resolve LevelResource.ICON_FILE.id
    // against the target folder, matching what vanilla writes when the user
    // grabs a screenshot via the world-select edit flow.
    val iconFileName = LevelResource.ICON_FILE.id
    val iconPath = targetWorldDirectory.resolve(iconFileName)
    // Resume into an existing folder keeps the prior session's icon (which
    // may also be a user-curated screenshot taken via MC's edit-world flow);
    // the eager write only fills the gap vanilla leaves on a fresh capture
    // folder, where MC writes icon.png only when the user manually grabs a
    // screenshot from the world-select screen.
    if (Files.exists(iconPath)) return

    val sourceBytes = sourceIconBytes() ?: return
    if (!IconBytes.isValidPng(sourceBytes)) {
        log.warn("Source icon bytes are not a valid PNG ({} bytes); skipping eager icon write", sourceBytes.size)
        return
    }

    val temporaryPath = targetWorldDirectory.resolve("$iconFileName.temporaryPath")
    try {
        Files.write(temporaryPath, sourceBytes)
        Files.move(temporaryPath, iconPath, StandardCopyOption.ATOMIC_MOVE)
    } catch (e: IOException) {
        try {
            Files.deleteIfExists(temporaryPath)
        } catch (_: IOException) {
        }
        log.warn("Failed to write {} eagerly", iconPath, e)
    }
}

private fun sourceIconBytes(): ByteArray? {
    CaptureController.gateway.connection
        ?.serverData
        ?.iconBytes
        ?.let { return it }
    val spIcon =
        CaptureController.gateway.singleplayerServer
            ?.worldScreenshotFile
            ?.orElse(null) ?: return null
    if (!Files.isRegularFile(spIcon)) return null
    return try {
        Files.readAllBytes(spIcon)
    } catch (e: IOException) {
        log.warn("Failed to read SP source icon {}", spIcon, e)
        null
    }
}

internal fun logCaptureSettingsState() {
    val configJson = wdlConfigGson.toJson(config, WdlConfig::class.java)
    log.info("Launching download with settings:")
    log.info(configJson)
}
