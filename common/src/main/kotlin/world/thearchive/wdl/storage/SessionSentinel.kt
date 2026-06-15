package world.thearchive.wdl.storage

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import world.thearchive.wdl.gson
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.report.DownloadedBy
import world.thearchive.wdl.storage.report.Interruption
import world.thearchive.wdl.storage.report.LoaderEntry
import world.thearchive.wdl.storage.report.SESSION_RECORD_SCHEMA_VERSION
import world.thearchive.wdl.storage.report.ServerEntry
import world.thearchive.wdl.storage.report.SessionRecord
import world.thearchive.wdl.storage.report.SingleplayerEntry
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.exists

internal data class SentinelPayload(
    @SerializedName("download_id") val downloadID: UUID,
    @SerializedName("started_at") val startedAt: String,
    @SerializedName("wdl_version") val wdlVersion: String,
    @SerializedName("mc_version") val mcVersion: String,
    @SerializedName("loader") val loader: LoaderEntry,
    @SerializedName("downloaded_by") val downloadedBy: DownloadedBy,
    @SerializedName("server") val server: ServerEntry?,
    @SerializedName("singleplayer") val singleplayer: SingleplayerEntry?,
    @SerializedName("settings_snapshot") val settingsSnapshot: JsonElement,
)

internal data class ReconcileOutcome(
    val synthesizedRow: SessionRecord?,
)

internal object SessionSentinel {
    const val SENTINEL_NAME = ".session-active.json"
    internal const val JSONL_NAME = "download.jsonl"

    fun pathIn(wdlDirectory: Path): Path = wdlDirectory.resolve(SENTINEL_NAME)

    fun write(
        wdlDirectory: Path,
        payload: SentinelPayload,
    ) {
        Files.createDirectories(wdlDirectory)
        Files.writeString(pathIn(wdlDirectory), gson.toJson(payload))
    }

    fun read(wdlDirectory: Path): SentinelPayload? {
        val p = pathIn(wdlDirectory)
        if (!p.exists()) return null
        return try {
            gson.fromJson(Files.readString(p), SentinelPayload::class.java)
        } catch (e: Exception) {
            log.warn("Unparseable .session-active.json at {}; deleting and skipping crash synthesis", p, e)
            null
        }
    }

    fun delete(wdlDirectory: Path) {
        Files.deleteIfExists(pathIn(wdlDirectory))
    }

    fun reconcile(wdlDirectory: Path): ReconcileOutcome {
        val sentinel =
            read(wdlDirectory) ?: run {
                // The sentinel either was absent (no prior crash) or was
                // unparseable (read() already logged and we now delete it). In
                // both cases no synthesis is appropriate.
                delete(wdlDirectory)
                return ReconcileOutcome(synthesizedRow = null)
            }

        val matched = readLastJsonlDownloadID(wdlDirectory.resolve(JSONL_NAME)) == sentinel.downloadID
        return if (matched) {
            // Prior session completed its history append (the "this session is
            // recorded" moment) but crashed before deleting the sentinel; the
            // history is already accurate. Skip synthesis, just delete.
            delete(wdlDirectory)
            ReconcileOutcome(synthesizedRow = null)
        } else {
            val row = synthesizeCrashRow(sentinel)
            delete(wdlDirectory)
            ReconcileOutcome(synthesizedRow = row)
        }
    }

    private fun readLastJsonlDownloadID(jsonl: Path): UUID? {
        if (!jsonl.exists()) return null
        val last =
            Files.lines(jsonl).use { stream ->
                stream.filter { it.isNotBlank() }.reduce { _, latest -> latest }.orElse(null)
            } ?: return null
        return try {
            val jsonObject = JsonParser.parseString(last).asJsonObject
            UUID.fromString(jsonObject["download_id"].asString)
        } catch (_: Exception) {
            null
        }
    }

    // durationSeconds is null because the only timestamp the sentinel carries
    // is startedAt; the crash itself leaves no marker, so the gap until we
    // notice (next session start or Recover click) is arbitrary and would
    // overstate runtime. The renderer surfaces null as "? duration", which
    // matches the status string "Interrupted by crash (detected on next
    // session start)".
    private fun synthesizeCrashRow(payload: SentinelPayload): SessionRecord =
        SessionRecord(
            schemaVersion = SESSION_RECORD_SCHEMA_VERSION,
            downloadID = payload.downloadID,
            startedAt = payload.startedAt,
            finishedAt = null,
            durationSeconds = null,
            downloadedBy = payload.downloadedBy,
            wdlVersion = payload.wdlVersion,
            mcVersion = payload.mcVersion,
            loader = payload.loader,
            interruptedBy = Interruption.CRASH,
            errorMessage = null,
            statistics = null,
            server = payload.server,
            singleplayer = payload.singleplayer,
            dimensions = null,
            players = null,
            settingsSnapshot = payload.settingsSnapshot,
        )
}
