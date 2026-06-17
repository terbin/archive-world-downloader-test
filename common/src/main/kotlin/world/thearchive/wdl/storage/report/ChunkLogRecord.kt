package world.thearchive.wdl.storage.report

import com.google.gson.annotations.SerializedName
import java.util.UUID

// Schema version stamped into every appended chunk-log row. Mirrors the
// contract documented at SessionRecord.SESSION_RECORD_SCHEMA_VERSION: written
// but not read on parse pre-first-release, bumps independently per MC-version
// branch, and migrates via a JsonParser peek + branched deserializer when v2
// lands. See SessionRecord.kt for the full rationale.
private const val CHUNK_LOG_SCHEMA_VERSION = 1

internal data class ChunkLogRecord(
    @SerializedName("schema_version") val schemaVersion: Int = CHUNK_LOG_SCHEMA_VERSION,
    @SerializedName("download_id") val downloadID: UUID,
    @SerializedName("chunk_x") val chunkX: Int,
    @SerializedName("chunk_z") val chunkZ: Int,
    @SerializedName("dimension") val dimension: String,
    @SerializedName("saved_at") val savedAt: String,
    @SerializedName("block_entity_count") val blockEntityCount: Int,
    @SerializedName("populated_section_count") val populatedSectionCount: Int?,
    @SerializedName("block_entity_types") val blockEntityTypes: Map<String, Int>,
    @SerializedName("biome_ids") val biomeIDs: List<String>,
)
