package world.thearchive.wdl.gui

import com.google.gson.Gson
import com.google.gson.JsonObject
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtIo
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import world.thearchive.wdl.TestFixtures
import world.thearchive.wdl.storage.SentinelPayload
import world.thearchive.wdl.storage.SessionSentinel
import world.thearchive.wdl.storage.report.DownloadedBy
import world.thearchive.wdl.storage.report.LoaderEntry
import world.thearchive.wdl.storage.report.SessionRecord
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DownloadScreenScanTest {
    @Test
    fun `foreign world folders without wdl markers are excluded`(
        @TempDir savesDirectory: Path,
    ) {
        val foreign = Files.createDirectories(savesDirectory.resolve("VanillaWorld"))
        writeLevelDat(foreign, levelName = "Vanilla World", lastPlayedMs = 1_000L)
        assertTrue(scanExistingCaptures(savesDirectory).isEmpty())
    }

    @Test
    fun `wdl-managed folder lists with its session history read at scan time`(
        @TempDir savesDirectory: Path,
    ) {
        val world = Files.createDirectories(savesDirectory.resolve("CapturedWorld"))
        writeJsonlRow(world)

        val entry = scanExistingCaptures(savesDirectory).single()

        assertEquals("CapturedWorld", entry.folderName)
        // The health chip needs the last record on every row, so the history is
        // read here rather than lazily on selection.
        assertEquals(1, entry.records.size)
        assertEquals(TestFixtures.SAMPLE_DOWNLOAD_ID, entry.records.single().downloadID)
    }

    @Test
    fun `display label prefers the level dat LevelName over the folder name`(
        @TempDir savesDirectory: Path,
    ) {
        val world = Files.createDirectories(savesDirectory.resolve("folder-name"))
        writeJsonlRow(world)
        writeLevelDat(world, levelName = "Server Download", lastPlayedMs = 1_000L)

        assertEquals("Server Download", scanExistingCaptures(savesDirectory).single().displayLabel)
    }

    @Test
    fun `force-killed capture with a sentinel and no level dat still lists as interrupted`(
        @TempDir savesDirectory: Path,
    ) {
        val world = Files.createDirectories(savesDirectory.resolve("MidCapture"))
        val wdlDirectory = Files.createDirectories(world.resolve("wdl"))
        SessionSentinel.write(wdlDirectory, samplePayload())

        val entry = scanExistingCaptures(savesDirectory).single()

        assertEquals("MidCapture", entry.displayLabel)
        assertTrue(entry.isRecoverable)
        assertEquals(WorldHealth.INTERRUPTED, entry.health)
    }

    @Test
    fun `entries sort newest first by last played`(
        @TempDir savesDirectory: Path,
    ) {
        val older = Files.createDirectories(savesDirectory.resolve("Older"))
        writeJsonlRow(older)
        writeLevelDat(older, levelName = "Older", lastPlayedMs = 1_000L)
        val newer = Files.createDirectories(savesDirectory.resolve("Newer"))
        writeJsonlRow(newer)
        writeLevelDat(newer, levelName = "Newer", lastPlayedMs = 2_000L)

        assertEquals(listOf("Newer", "Older"), scanExistingCaptures(savesDirectory).map { it.displayLabel })
    }

    @Test
    fun `missing saves directory yields an empty list`(
        @TempDir savesDirectory: Path,
    ) {
        assertTrue(scanExistingCaptures(savesDirectory.resolve("does-not-exist")).isEmpty())
    }

    private fun writeLevelDat(
        worldDirectory: Path,
        levelName: String,
        lastPlayedMs: Long,
    ) {
        val data =
            CompoundTag().apply {
                putString("LevelName", levelName)
                putLong("LastPlayed", lastPlayedMs)
            }
        val root = CompoundTag().apply { put("Data", data) }
        NbtIo.writeCompressed(root, worldDirectory.resolve("level.dat"))
    }

    private fun writeJsonlRow(worldDirectory: Path) {
        val wdlDirectory = Files.createDirectories(worldDirectory.resolve("wdl"))
        val row =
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
                statistics = null,
                server = null,
                singleplayer = null,
                dimensions = null,
                players = null,
                settingsSnapshot = JsonObject(),
            )
        Files.writeString(wdlDirectory.resolve("download.jsonl"), Gson().toJson(row) + "\n")
    }

    private fun samplePayload() =
        SentinelPayload(
            downloadID = TestFixtures.SAMPLE_DOWNLOAD_ID,
            startedAt = TestFixtures.SAMPLE_STARTED_AT,
            wdlVersion = TestFixtures.SAMPLE_WDL_VERSION,
            mcVersion = TestFixtures.SAMPLE_MC_VERSION,
            loader = LoaderEntry(TestFixtures.SAMPLE_LOADER_NAME, TestFixtures.SAMPLE_LOADER_VERSION),
            downloadedBy = DownloadedBy(TestFixtures.SAMPLE_PLAYER_NAME, TestFixtures.SAMPLE_PLAYER_UUID),
            server = null,
            singleplayer = null,
            settingsSnapshot = JsonObject(),
        )
}
