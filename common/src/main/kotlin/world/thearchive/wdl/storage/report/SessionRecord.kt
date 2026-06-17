package world.thearchive.wdl.storage.report

import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName
import java.util.UUID

// Schema version stamped into every appended jsonl row.
//
// Bump condition: any wire-format change that breaks parsing of a v(N-1) row
// against the v(N) data class. Renaming a SerializedName, swapping a type,
// reshaping a nested record, dropping a non-null field, or changing the
// default for a required field all bump. Adding a new optional field with a
// null default does NOT bump (downstream parsers see the missing key as null
// and ignore).
//
// Pre-first-release stance: the version is written but never branched on at
// readAll. DownloadJsonlAppender just deserializes against the current data
// class; v(N-1) rows whose shape no longer matches are skipped by the
// existing tail-truncation try/catch.
// There is no migrator and no version-aware dispatch path comparable to
// WdlMigration.peekConfigVersion + loadAndMigrate on the config side. This is
// intentional forward-compat scaffolding: the field is written so that when
// the schema does bump post-release, the peek path has something to read.
//
// Migration shape (when v2 lands): mirror the config-side pattern. Add a
// peek helper that reads `schema_version` via JsonParser.parseString(raw)
// .asJsonObject.get("schema_version")?.asInt ?: 0, branch the deserializer
// on the result, and stamp the migrated row back to current before emitting.
// Add a v1-input fixture to DownloadJsonlAppenderTest before the bump ships
// so the upgrade is verified by the existing JUnit suite.
//
// Branch policy: each MC-version branch bumps independently. The schema is
// keyed to the branch that wrote the file, not to a global sequence. Cross-
// branch reads (a 1.21.4 build reading rows from a 1.21.6 capture) are not
// supported.
internal const val SESSION_RECORD_SCHEMA_VERSION = 1

internal data class SessionRecord(
    @SerializedName("schema_version") val schemaVersion: Int = SESSION_RECORD_SCHEMA_VERSION,
    @SerializedName("download_id") val downloadID: UUID,
    @SerializedName("started_at") val startedAt: String,
    @SerializedName("finished_at") val finishedAt: String?,
    @SerializedName("duration_seconds") val durationSeconds: Int?,
    @SerializedName("downloaded_by") val downloadedBy: DownloadedBy,
    @SerializedName("wdl_version") val wdlVersion: String,
    @SerializedName("mc_version") val mcVersion: String,
    @SerializedName("loader") val loader: LoaderEntry,
    @SerializedName("interrupted_by") val interruptedBy: Interruption?,
    @SerializedName("error_message") val errorMessage: String?,
    @SerializedName("statistics") val statistics: StatisticsEntry?,
    @SerializedName("server") val server: ServerEntry?,
    @SerializedName("singleplayer") val singleplayer: SingleplayerEntry?,
    @SerializedName("dimensions") val dimensions: List<DimensionEntry>?,
    @SerializedName("players") val players: List<PlayerEntry>?,
    @SerializedName("settings_snapshot") val settingsSnapshot: JsonElement,
)

internal enum class Interruption {
    @SerializedName("disconnect")
    DISCONNECT,

    @SerializedName("error")
    ERROR,

    @SerializedName("crash")
    CRASH,
}

internal data class DownloadedBy(
    @SerializedName("name") val name: String,
    @SerializedName("uuid") val uuid: UUID,
)

internal data class LoaderEntry(
    @SerializedName("name") val name: String,
    @SerializedName("version") val version: String,
)

internal data class StatisticsEntry(
    @SerializedName("chunks_captured") val chunksCaptured: Int,
    @SerializedName("entities_captured") val entitiesCaptured: Int,
    @SerializedName("containers") val containers: Int,
    @SerializedName("players_written") val playersWritten: Int,
)

internal data class ServerEntry(
    @SerializedName("address") val address: String,
    @SerializedName("brand") val brand: String?,
    @SerializedName("motd") val motd: String,
    @SerializedName("version") val version: String,
    @SerializedName("view_distance") val viewDistance: Int?,
    @SerializedName("simulation_distance") val simulationDistance: Int?,
)

internal data class SingleplayerEntry(
    @SerializedName("world_name") val worldName: String,
)

internal data class DimensionEntry(
    @SerializedName("path") val path: String,
    @SerializedName("chunk_count") val chunkCount: Int,
    @SerializedName("min_section_y") val minSectionY: Int?,
    @SerializedName("max_section_y") val maxSectionY: Int?,
    @SerializedName("dimension_type") val dimensionType: String?,
)

internal data class PlayerEntry(
    @SerializedName("uuid") val uuid: UUID,
    @SerializedName("name") val name: String,
)
