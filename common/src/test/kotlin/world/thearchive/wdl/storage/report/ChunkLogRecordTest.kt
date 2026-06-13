package world.thearchive.wdl.storage.report

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import org.junit.jupiter.api.Test
import world.thearchive.wdl.TestFixtures
import kotlin.test.assertEquals

class ChunkLogRecordTest {
    private val gson = Gson()

    @Test
    fun `round-trips through Gson preserving every field`() {
        val original = sampleRecord()
        val json = gson.toJson(original)
        val parsed = gson.fromJson(json, ChunkLogRecord::class.java)
        assertEquals(original, parsed)
    }

    @Test
    fun `serializes with snake_case keys matching SerializedName annotations`() {
        // Derive the expected key set from the production data class so the
        // assertion catches BOTH a missing key (annotation drift) AND a newly
        // added unannotated field (would fail to serialize with its mapped name).
        val expected =
            ChunkLogRecord::class.java.declaredFields
                .mapNotNull { it.getAnnotation(SerializedName::class.java)?.value }
                .toSet()
        val json = gson.toJson(sampleRecord())
        val actual = JsonParser.parseString(json).asJsonObject.keySet()
        assertEquals(expected, actual)
    }

    @Test
    fun `block_entity_types empty map and biome_ids empty list serialize and round-trip`() {
        val record =
            sampleRecord().copy(
                blockEntityCount = 0,
                blockEntityTypes = emptyMap(),
                biomeIDs = emptyList(),
            )
        val json = gson.toJson(record)
        val parsed = gson.fromJson(json, ChunkLogRecord::class.java)
        assertEquals(record, parsed)
    }

    @Test
    fun `populated_section_count round-trips when set`() {
        val record = sampleRecord().copy(populatedSectionCount = 7)
        val json = gson.toJson(record)
        val parsed = gson.fromJson(json, ChunkLogRecord::class.java)
        assertEquals(7, parsed.populatedSectionCount)
    }

    private fun sampleRecord() =
        ChunkLogRecord(
            downloadID = TestFixtures.SAMPLE_DOWNLOAD_ID,
            chunkX = 5,
            chunkZ = -3,
            dimension = "minecraft:custom/server_a/world_1",
            savedAt = TestFixtures.SAMPLE_CHUNK_SAVED_AT,
            blockEntityCount = 5,
            populatedSectionCount = 3,
            blockEntityTypes = mapOf("minecraft:chest" to 4, "minecraft:furnace" to 1),
            biomeIDs = listOf("minecraft:plains", "minecraft:forest"),
        )
}
