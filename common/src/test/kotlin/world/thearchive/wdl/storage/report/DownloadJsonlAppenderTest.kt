package world.thearchive.wdl.storage.report

import com.google.gson.JsonObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import world.thearchive.wdl.TestFixtures
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DownloadJsonlAppenderTest {
    @Test
    fun `append writes a single compact line ending in newline`(
        @TempDir wdlDirectory: Path,
    ) {
        val jsonl = wdlDirectory.resolve(TestFixtures.JSONL_NAME)
        DownloadJsonlAppender.append(jsonl, sampleRow(TestFixtures.SAMPLE_DOWNLOAD_ID))
        val text = Files.readString(jsonl)
        assertTrue(text.endsWith("\n"))
        assertEquals(1, text.lines().filter { it.isNotEmpty() }.size)
    }

    @Test
    fun `append twice produces two lines newest-last`(
        @TempDir wdlDirectory: Path,
    ) {
        val jsonl = wdlDirectory.resolve(TestFixtures.JSONL_NAME)
        val first = TestFixtures.sampleUuid(1)
        val second = TestFixtures.sampleUuid(2)
        DownloadJsonlAppender.append(jsonl, sampleRow(first))
        DownloadJsonlAppender.append(jsonl, sampleRow(second))
        val rows = DownloadJsonlAppender.readAll(jsonl)
        assertEquals(2, rows.size)
        assertEquals(first, rows[0].downloadID)
        assertEquals(second, rows[1].downloadID)
    }

    @Test
    fun `readAll tolerates a trailing unparseable line`(
        @TempDir wdlDirectory: Path,
    ) {
        val jsonl = wdlDirectory.resolve(TestFixtures.JSONL_NAME)
        val id = TestFixtures.SAMPLE_DOWNLOAD_ID
        DownloadJsonlAppender.append(jsonl, sampleRow(id))
        Files.writeString(
            jsonl,
            "{not-json",
            java.nio.file.StandardOpenOption.APPEND,
        )
        val rows = DownloadJsonlAppender.readAll(jsonl)
        assertEquals(1, rows.size)
        assertEquals(id, rows[0].downloadID)
    }

    @Test
    fun `readAll returns empty when file absent`(
        @TempDir wdlDirectory: Path,
    ) {
        assertEquals(emptyList<SessionRecord>(), DownloadJsonlAppender.readAll(wdlDirectory.resolve("nope.jsonl")))
    }

    private fun sampleRow(id: UUID) =
        SessionRecord(
            downloadID = id,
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
            settingsSnapshot = JsonObject(),
        )
}
