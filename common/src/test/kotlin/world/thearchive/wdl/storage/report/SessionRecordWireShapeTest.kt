package world.thearchive.wdl.storage.report

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import world.thearchive.wdl.TestFixtures
import world.thearchive.wdl.gson
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionRecordWireShapeTest {
    @Test
    fun `serialized row stamps schema_version 1`() {
        val written = JsonParser.parseString(gson.toJson(sampleRecord())).asJsonObject
        assertEquals(SESSION_RECORD_SCHEMA_VERSION, written.get("schema_version").asInt)
    }

    @Test
    fun `wire keys are snake_case per SerializedName`() {
        val written = JsonParser.parseString(gson.toJson(sampleRecord())).asJsonObject
        val expectedKeys =
            listOf(
                "download_id",
                "started_at",
                "downloaded_by",
                "wdl_version",
                "mc_version",
                "loader",
                "settings_snapshot",
            )
        for (key in expectedKeys) {
            assertTrue(written.has(key), "missing wire key: $key")
        }
    }

    @Test
    fun `interruption serializes as its lowercase wire name`() {
        val written =
            JsonParser
                .parseString(gson.toJson(sampleRecord().copy(interruptedBy = Interruption.DISCONNECT)))
                .asJsonObject
        assertEquals("disconnect", written.get("interrupted_by").asString)
    }

    @Test
    fun `full row round-trips losslessly`() {
        val original =
            sampleRecord().copy(
                finishedAt = TestFixtures.SAMPLE_FINISHED_AT,
                durationSeconds = TestFixtures.SAMPLE_DURATION_SECONDS,
                interruptedBy = Interruption.ERROR,
                errorMessage = "boom",
                statistics = StatisticsEntry(1, 2, 3, 4),
                server = ServerEntry("host:25565", "Paper", "motd", "1.21.4", 10, 10),
                dimensions = listOf(DimensionEntry("region/", 7, -4, 20, "minecraft:overworld")),
                players = listOf(PlayerEntry(TestFixtures.SAMPLE_PLAYER_UUID, TestFixtures.SAMPLE_PLAYER_NAME)),
            )
        assertEquals(original, gson.fromJson(gson.toJson(original), SessionRecord::class.java))
    }

    @Test
    fun `absent optional keys widen to null on read`() {
        // Gson allocates without running constructors, so a missing key lands as
        // null even behind a non-null Kotlin type. Readers of optional fields
        // must treat them as nullable; this pins the widened shape they see.
        val minimal =
            """
            {
              "download_id": "${TestFixtures.SAMPLE_DOWNLOAD_ID}",
              "started_at": "${TestFixtures.SAMPLE_STARTED_AT}",
              "downloaded_by": {"name": "${TestFixtures.SAMPLE_PLAYER_NAME}", "uuid": "${TestFixtures.SAMPLE_PLAYER_UUID}"},
              "wdl_version": "${TestFixtures.SAMPLE_WDL_VERSION}",
              "mc_version": "${TestFixtures.SAMPLE_MC_VERSION}",
              "loader": {"name": "${TestFixtures.SAMPLE_LOADER_NAME}", "version": "${TestFixtures.SAMPLE_LOADER_VERSION}"},
              "settings_snapshot": {}
            }
            """.trimIndent()

        val parsed = gson.fromJson(minimal, SessionRecord::class.java)

        assertEquals(TestFixtures.SAMPLE_DOWNLOAD_ID, parsed.downloadID)
        assertNull(parsed.finishedAt)
        assertNull(parsed.durationSeconds)
        assertNull(parsed.interruptedBy)
        assertNull(parsed.errorMessage)
        assertNull(parsed.statistics)
        assertNull(parsed.server)
        assertNull(parsed.singleplayer)
        assertNull(parsed.dimensions)
        assertNull(parsed.players)
        // Constructor defaults do not run either: a row missing schema_version
        // reads as 0, the same sentinel the planned peek path maps it to.
        assertEquals(0, parsed.schemaVersion)
    }

    private fun sampleRecord() =
        SessionRecord(
            downloadID = TestFixtures.SAMPLE_DOWNLOAD_ID,
            startedAt = TestFixtures.SAMPLE_STARTED_AT,
            finishedAt = null,
            durationSeconds = null,
            downloadedBy = DownloadedBy(TestFixtures.SAMPLE_PLAYER_NAME, TestFixtures.SAMPLE_PLAYER_UUID),
            wdlVersion = TestFixtures.SAMPLE_WDL_VERSION,
            mcVersion = TestFixtures.SAMPLE_MC_VERSION,
            loader = LoaderEntry(TestFixtures.SAMPLE_LOADER_NAME, TestFixtures.SAMPLE_LOADER_VERSION),
            interruptedBy = null,
            errorMessage = null,
            statistics = null,
            server = null,
            singleplayer = null,
            dimensions = null,
            players = null,
            settingsSnapshot = JsonObject(),
        )
}
