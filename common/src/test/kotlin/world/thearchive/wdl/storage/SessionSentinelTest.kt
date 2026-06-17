package world.thearchive.wdl.storage

import com.google.gson.Gson
import com.google.gson.JsonObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import world.thearchive.wdl.TestFixtures
import world.thearchive.wdl.storage.report.DownloadedBy
import world.thearchive.wdl.storage.report.Interruption
import world.thearchive.wdl.storage.report.LoaderEntry
import world.thearchive.wdl.storage.report.SessionRecord
import world.thearchive.wdl.storage.report.StatisticsEntry
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SessionSentinelTest {
    @Test
    fun `write then read round-trips the payload`(
        @TempDir wdlDirectory: Path,
    ) {
        val payload = sampleSentinelPayload(downloadID = TestFixtures.SAMPLE_DOWNLOAD_ID)
        SessionSentinel.write(wdlDirectory, payload)
        val loaded = SessionSentinel.read(wdlDirectory)
        assertNotNull(loaded)
        assertEquals(payload.downloadID, loaded.downloadID)
        assertEquals(payload.startedAt, loaded.startedAt)
    }

    @Test
    fun `read returns null when sentinel absent`(
        @TempDir wdlDirectory: Path,
    ) {
        assertNull(SessionSentinel.read(wdlDirectory))
    }

    @Test
    fun `read returns null when sentinel is unparseable`(
        @TempDir wdlDirectory: Path,
    ) {
        Files.writeString(wdlDirectory.resolve(TestFixtures.SENTINEL_NAME), "{not-json")
        assertNull(SessionSentinel.read(wdlDirectory))
    }

    @Test
    fun `reconcile with no sentinel synthesizes nothing`(
        @TempDir wdlDirectory: Path,
    ) {
        val outcome = SessionSentinel.reconcile(wdlDirectory)
        assertNull(outcome.synthesizedRow)
        assertFalse(Files.exists(wdlDirectory.resolve(TestFixtures.SENTINEL_NAME)))
    }

    @Test
    fun `reconcile deletes matching tail row without synthesis`(
        @TempDir wdlDirectory: Path,
    ) {
        val id = TestFixtures.SAMPLE_DOWNLOAD_ID
        val payload = sampleSentinelPayload(downloadID = id)
        SessionSentinel.write(wdlDirectory, payload)
        appendJsonlRow(wdlDirectory, sampleCleanRow(id))

        val outcome = SessionSentinel.reconcile(wdlDirectory)

        assertNull(outcome.synthesizedRow)
        assertFalse(Files.exists(wdlDirectory.resolve(TestFixtures.SENTINEL_NAME)))
    }

    @Test
    fun `reconcile synthesizes a crash row on no-match`(
        @TempDir wdlDirectory: Path,
    ) {
        val payload = sampleSentinelPayload(downloadID = TestFixtures.SAMPLE_DOWNLOAD_ID)
        SessionSentinel.write(wdlDirectory, payload)

        val outcome = SessionSentinel.reconcile(wdlDirectory)

        val row = outcome.synthesizedRow
        assertNotNull(row)
        assertEquals(Interruption.CRASH, row.interruptedBy)
        assertNull(row.statistics)
        assertNull(row.dimensions)
        assertNull(row.players)
        assertNull(row.finishedAt)
        assertNull(row.durationSeconds)
        assertEquals(payload.startedAt, row.startedAt)
        assertFalse(Files.exists(wdlDirectory.resolve(TestFixtures.SENTINEL_NAME)))
    }

    @Test
    fun `reconcile handles trailing unparseable jsonl line as no-match`(
        @TempDir wdlDirectory: Path,
    ) {
        val payload = sampleSentinelPayload(downloadID = TestFixtures.SAMPLE_DOWNLOAD_ID)
        SessionSentinel.write(wdlDirectory, payload)
        Files.writeString(wdlDirectory.resolve(TestFixtures.JSONL_NAME), "{garbage\n")

        val outcome = SessionSentinel.reconcile(wdlDirectory)

        val row = assertNotNull(outcome.synthesizedRow)
        assertEquals(Interruption.CRASH, row.interruptedBy)
    }

    private fun sampleSettingsSnapshot(): JsonObject = JsonObject().also { it.addProperty("auto_download", false) }

    private fun sampleSentinelPayload(downloadID: UUID) =
        SentinelPayload(
            downloadID = downloadID,
            startedAt = TestFixtures.SAMPLE_STARTED_AT,
            wdlVersion = TestFixtures.SAMPLE_WDL_VERSION,
            mcVersion = TestFixtures.SAMPLE_MC_VERSION,
            loader = LoaderEntry(TestFixtures.SAMPLE_LOADER_NAME, TestFixtures.SAMPLE_LOADER_VERSION),
            downloadedBy = DownloadedBy(TestFixtures.SAMPLE_PLAYER_NAME, TestFixtures.SAMPLE_PLAYER_UUID),
            server = null,
            singleplayer = null,
            settingsSnapshot = sampleSettingsSnapshot(),
        )

    private fun sampleCleanRow(downloadID: UUID) =
        SessionRecord(
            downloadID = downloadID,
            startedAt = TestFixtures.SAMPLE_STARTED_AT,
            finishedAt = TestFixtures.SAMPLE_FINISHED_AT,
            durationSeconds = TestFixtures.SAMPLE_DURATION_SECONDS,
            downloadedBy = DownloadedBy(TestFixtures.SAMPLE_PLAYER_NAME, TestFixtures.SAMPLE_PLAYER_UUID),
            wdlVersion = TestFixtures.SAMPLE_WDL_VERSION,
            mcVersion = TestFixtures.SAMPLE_MC_VERSION,
            loader = LoaderEntry(TestFixtures.SAMPLE_LOADER_NAME, TestFixtures.SAMPLE_LOADER_VERSION),
            interruptedBy = null,
            errorMessage = null,
            statistics = StatisticsEntry(0, 0, 0, 0),
            server = null,
            singleplayer = null,
            dimensions = emptyList(),
            players = emptyList(),
            settingsSnapshot = sampleSettingsSnapshot(),
        )

    private fun appendJsonlRow(
        wdlDirectory: Path,
        row: SessionRecord,
    ) {
        val path = wdlDirectory.resolve(TestFixtures.JSONL_NAME)
        // Local Gson rather than world.thearchive.wdl.gson; importing from
        // Wdl.kt triggers SharedConstants.getGameVersion() outside an MC
        // runtime. Shared Gson is a bare Gson() anyway.
        val line = Gson().toJson(row) + "\n"
        Files.writeString(
            path,
            line,
            java.nio.file.StandardOpenOption.CREATE,
            java.nio.file.StandardOpenOption.APPEND,
        )
    }
}
