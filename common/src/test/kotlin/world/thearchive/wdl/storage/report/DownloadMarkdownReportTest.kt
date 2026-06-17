package world.thearchive.wdl.storage.report

import com.google.gson.JsonObject
import org.junit.jupiter.api.Test
import world.thearchive.wdl.TestFixtures
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadMarkdownReportTest {
    private val sampleDefaultsJson =
        JsonObject().apply {
            addProperty("auto_download", false)
            addProperty("compress_level", true)
        }

    @Test
    fun `clean MP row renders Server section with stripped MOTD and Status Completed cleanly`() {
        val markdown =
            DownloadMarkdownReport.render(
                worldName = "example",
                current = cleanMPRow(),
                priors = emptyList(),
                defaultsJson = sampleDefaultsJson,
                repoUrl = "https://example.invalid/repo",
            )
        assertTrue(markdown.contains("# example Download Report"))
        assertTrue(markdown.contains("## Server"))
        assertTrue(markdown.contains("**MOTD**: Welcome"))
        assertTrue(markdown.contains("**Status**: Completed cleanly"))
        assertFalse(markdown.contains("§"))
    }

    @Test
    fun `crash row renders chunks as question mark and Status interrupted by crash`() {
        val markdown =
            DownloadMarkdownReport.render(
                worldName = "example",
                current = crashRow(),
                priors = emptyList(),
                defaultsJson = sampleDefaultsJson,
                repoUrl = "https://example.invalid/repo",
            )
        assertTrue(markdown.contains("**Status**: Interrupted by crash (detected on next session start)"))
        assertTrue(markdown.contains("**Chunks**: ?"))
        assertTrue(markdown.contains("? duration"))
        assertTrue(markdown.contains("started; download did not complete"))
    }

    @Test
    fun `SP row renders Source World instead of Server`() {
        val markdown =
            DownloadMarkdownReport.render(
                worldName = "example",
                current = cleanSPRow(),
                priors = emptyList(),
                defaultsJson = sampleDefaultsJson,
                repoUrl = "https://example.invalid/repo",
            )
        assertTrue(markdown.contains("## Source World"))
        assertFalse(markdown.contains("## Server"))
        assertTrue(markdown.contains("MyWorld"))
    }

    @Test
    fun `empty-but-clean row renders zero dimensions and zero players without sublist`() {
        val row =
            cleanMPRow().copy(
                statistics = StatisticsEntry(0, 0, 0, 0),
                dimensions = emptyList(),
                players = emptyList(),
            )
        val markdown =
            DownloadMarkdownReport.render(
                worldName = "example",
                current = row,
                priors = emptyList(),
                defaultsJson = sampleDefaultsJson,
                repoUrl = "https://example.invalid/repo",
            )
        assertTrue(markdown.contains("**Dimensions**: 0 (no chunks downloaded this session)"))
        assertTrue(markdown.contains("**Players Downloaded**: 0"))
    }

    @Test
    fun `previous-sessions appendix renders up to limit newest-first with truncation note`() {
        val extra = 2
        val total = DownloadMarkdownReport.PREVIOUS_SESSIONS_LIMIT + extra
        val priors =
            (1..total).map { i ->
                cleanMPRow().copy(downloadID = TestFixtures.sampleUuid(i), statistics = StatisticsEntry(i, 0, 0, 0))
            }
        val markdown =
            DownloadMarkdownReport.render(
                worldName = "example",
                current = cleanMPRow(),
                priors = priors,
                defaultsJson = sampleDefaultsJson,
                repoUrl = "https://example.invalid/repo",
            )
        assertTrue(markdown.contains("## Previous Sessions"))
        assertTrue(markdown.contains("(…and $extra more in download.jsonl)"))
    }

    @Test
    fun `previous-sessions section omitted entirely when no priors`() {
        val markdown =
            DownloadMarkdownReport.render(
                worldName = "example",
                current = cleanMPRow(),
                priors = emptyList(),
                defaultsJson = sampleDefaultsJson,
                repoUrl = "https://example.invalid/repo",
            )
        assertFalse(markdown.contains("## Previous Sessions"))
    }

    @Test
    fun `all-default settings render as all defaults`() {
        val markdown =
            DownloadMarkdownReport.render(
                worldName = "example",
                current = cleanMPRow(),
                priors = emptyList(),
                defaultsJson = sampleDefaultsJson,
                repoUrl = "https://example.invalid/repo",
            )
        assertTrue(markdown.contains("(all defaults)"))
    }

    @Test
    fun `non-default settings render only differing keys`() {
        val snapshot = sampleDefaultsJson.deepCopy().apply { addProperty("auto_download", true) }
        val row = cleanMPRow().copy(settingsSnapshot = snapshot)
        val markdown =
            DownloadMarkdownReport.render(
                worldName = "example",
                current = row,
                priors = emptyList(),
                defaultsJson = sampleDefaultsJson,
                repoUrl = "https://example.invalid/repo",
            )
        assertTrue(markdown.contains("auto_download"))
        assertFalse(markdown.contains("compress_level"))
        assertFalse(markdown.contains("(all defaults)"))
    }

    @Test
    fun `chunks formatted with thousands separator`() {
        val row = cleanMPRow().copy(statistics = StatisticsEntry(12345, 0, 0, 0))
        val markdown =
            DownloadMarkdownReport.render(
                worldName = "example",
                current = row,
                priors = emptyList(),
                defaultsJson = sampleDefaultsJson,
                repoUrl = "https://example.invalid/repo",
            )
        assertTrue(markdown.contains("**Chunks**: 12,345"))
    }

    private fun cleanMPRow() =
        SessionRecord(
            downloadID = TestFixtures.SAMPLE_DOWNLOAD_ID,
            startedAt = TestFixtures.SAMPLE_STARTED_AT,
            finishedAt = TestFixtures.SAMPLE_FINISHED_AT,
            durationSeconds = TestFixtures.SAMPLE_DURATION_SECONDS,
            downloadedBy = DownloadedBy(TestFixtures.SAMPLE_PLAYER_NAME, TestFixtures.SAMPLE_PLAYER_UUID),
            wdlVersion = TestFixtures.SAMPLE_WDL_VERSION,
            mcVersion = TestFixtures.SAMPLE_MC_VERSION,
            loader = LoaderEntry(TestFixtures.SAMPLE_LOADER_NAME, TestFixtures.SAMPLE_LOADER_VERSION),
            interruptedBy = null,
            errorMessage = null,
            statistics = StatisticsEntry(chunksCaptured = 2243, entitiesCaptured = 184, containers = 597, playersWritten = 12),
            server =
                ServerEntry(
                    address = "play.example.net",
                    brand = "Paper",
                    motd = "§eWelcome",
                    version = "test-server-version",
                    viewDistance = 8,
                    simulationDistance = 6,
                ),
            singleplayer = null,
            dimensions =
                listOf(
                    DimensionEntry(
                        path = "minecraft/overworld",
                        chunkCount = 1842,
                        minSectionY = -4,
                        maxSectionY = 19,
                        dimensionType = "minecraft:overworld",
                    ),
                    DimensionEntry(
                        path = "minecraft/the_nether",
                        chunkCount = 312,
                        minSectionY = 0,
                        maxSectionY = 15,
                        dimensionType = "minecraft:the_nether",
                    ),
                    DimensionEntry(
                        path = "minecraft/the_end",
                        chunkCount = 89,
                        minSectionY = 0,
                        maxSectionY = 15,
                        dimensionType = "minecraft:the_end",
                    ),
                ),
            players = (1..12).map { PlayerEntry(TestFixtures.sampleUuid(it), "p$it") },
            settingsSnapshot = sampleDefaultsJson,
        )

    private fun cleanSPRow() =
        cleanMPRow().copy(
            server = null,
            singleplayer = SingleplayerEntry("MyWorld"),
        )

    private fun crashRow() =
        cleanMPRow().copy(
            finishedAt = null,
            durationSeconds = null,
            interruptedBy = Interruption.CRASH,
            statistics = null,
            dimensions = null,
            players = null,
        )
}
