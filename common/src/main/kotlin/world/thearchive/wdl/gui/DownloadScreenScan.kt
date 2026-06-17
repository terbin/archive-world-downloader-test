package world.thearchive.wdl.gui

import net.minecraft.nbt.NbtAccounter
import net.minecraft.nbt.NbtIo
import world.thearchive.wdl.MAX_NBT_READ_BYTES
import world.thearchive.wdl.capture.IconBytes
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.SessionSentinel
import world.thearchive.wdl.storage.report.DownloadJsonlAppender
import world.thearchive.wdl.storage.report.SessionRecord
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val ISO_DATE: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault())

internal fun scanExistingCaptures(savesDirectory: Path): List<ExistingWorldEntry> =
    try {
        Files.list(savesDirectory).use { stream ->
            stream
                .toList()
                .filter { Files.isDirectory(it) }
                .mapNotNull(::buildEntry)
                .sortedByDescending { it.sortKey }
        }
    } catch (e: Exception) {
        log.warn("Failed to enumerate saves directory $savesDirectory: ${e.message}")
        emptyList()
    }

// A folder belongs in the list only when it carries one of wdl's own
// markers: the live-session sentinel or the per-session download history
// jsonl. Foreign worlds (vanilla saves, modded saves, or anything else
// dropped into .minecraft/saves) are excluded from the list and we never
// open their level.dat. The user can still resume a download into a
// non-listed folder by typing its name, since the merge prompt's containment
// check operates on the typed name, not on the listing.
//
// The level.dat read still runs for wdl-managed folders (the display label
// prefers the in-NBT LevelName over the on-disk folder name); a force-killed
// mid-capture session whose level.dat never landed falls back to the
// sentinel-only branch below so the row still appears.
private fun buildEntry(entryDirectory: Path): ExistingWorldEntry? {
    val folderName = entryDirectory.fileName.toString()
    val wdlDirectory = entryDirectory.resolve("wdl")
    val hasSentinel = Files.exists(wdlDirectory.resolve(SessionSentinel.SENTINEL_NAME))
    val hasJsonl = Files.exists(wdlDirectory.resolve("download.jsonl"))
    if (!hasSentinel && !hasJsonl) return null

    val level = if (Files.exists(entryDirectory.resolve("level.dat"))) readLevelDat(entryDirectory) else null

    // Read the session history once, here, rather than lazily on selection:
    // the always-visible health chip needs the last record's interruption
    // for every row, and buildEntry already does per-folder synchronous IO
    // (level.dat) at screen open. The detail panel reuses this cache.
    val records =
        if (hasJsonl) {
            try {
                DownloadJsonlAppender.readAll(wdlDirectory.resolve("download.jsonl"))
            } catch (e: IOException) {
                log.warn("Failed to read download.jsonl for {}", folderName, e)
                emptyList()
            }
        } else {
            emptyList()
        }
    val health =
        deriveHealth(
            isLevelDatReadable = level != null,
            isRecoverable = hasSentinel,
            isLastRecordInterrupted = isLastRecordInterrupted(records),
        )
    val common =
        CommonFields(
            isRecoverable = hasSentinel,
            health = health,
            records = records,
            iconBytes = readIconBytes(entryDirectory.resolve("icon.png")),
        )

    return if (level != null) {
        buildEntryFromLevelDat(folderName, level, common)
    } else {
        buildEntryFromWdlSentinel(entryDirectory, folderName, wdlDirectory, common)
    }
}

private fun buildEntryFromLevelDat(
    folderName: String,
    level: LevelDatHeader,
    common: CommonFields,
): ExistingWorldEntry =
    ExistingWorldEntry(
        displayLabel = level.levelName ?: folderName,
        folderName = folderName,
        sortKey = level.lastPlayed,
        dateLabel = ISO_DATE.format(level.lastPlayed.toJavaInstant()),
        isRecoverable = common.isRecoverable,
        health = common.health,
        records = common.records,
        iconBytes = common.iconBytes,
    )

private fun buildEntryFromWdlSentinel(
    entryDirectory: Path,
    folderName: String,
    wdlDirectory: Path,
    common: CommonFields,
): ExistingWorldEntry {
    val startedAt: Instant? =
        if (common.isRecoverable) {
            SessionSentinel
                .read(wdlDirectory)
                ?.startedAt
                ?.let { Instant.parseOrNull(it) }
        } else {
            null
        }
    return ExistingWorldEntry(
        displayLabel = folderName,
        folderName = folderName,
        sortKey = startedAt ?: folderModified(entryDirectory),
        dateLabel = startedAt?.let { ISO_DATE.format(it.toJavaInstant()) } ?: "",
        isRecoverable = common.isRecoverable,
        health = common.health,
        records = common.records,
        iconBytes = common.iconBytes,
    )
}

private data class CommonFields(
    val isRecoverable: Boolean,
    val health: WorldHealth,
    val records: List<SessionRecord>,
    val iconBytes: ByteArray?,
)

private data class LevelDatHeader(
    val levelName: String?,
    val lastPlayed: Instant,
)

private fun readIconBytes(iconPath: Path): ByteArray? {
    if (!Files.isRegularFile(iconPath)) return null
    val bytes =
        try {
            Files.readAllBytes(iconPath)
        } catch (e: IOException) {
            log.warn("Failed to read icon bytes from $iconPath: ${e.message}")
            return null
        }
    return if (IconBytes.isValidPng(bytes)) bytes else null
}

private fun folderModified(directory: Path): Instant =
    try {
        Instant.fromEpochMilliseconds(Files.getLastModifiedTime(directory).toMillis())
    } catch (_: Exception) {
        Instant.fromEpochMilliseconds(0L)
    }

private fun readLevelDat(entryDirectory: Path): LevelDatHeader? =
    try {
        val levelDat = entryDirectory.resolve("level.dat")
        val root = NbtIo.readCompressed(levelDat, NbtAccounter.create(MAX_NBT_READ_BYTES))
        val data = root.getCompound("Data")
        val name = data.getString("LevelName").ifBlank { null }
        val lastPlayed = Instant.fromEpochMilliseconds(data.getLong("LastPlayed"))
        LevelDatHeader(name, lastPlayed)
    } catch (e: Exception) {
        log.warn("Failed to read level.dat in $entryDirectory: ${e.message}")
        null
    }
