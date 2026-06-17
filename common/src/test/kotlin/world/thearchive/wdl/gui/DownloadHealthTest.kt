package world.thearchive.wdl.gui

import org.junit.jupiter.api.Test
import world.thearchive.wdl.TestFixtures
import world.thearchive.wdl.storage.report.Interruption
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DownloadHealthTest {
    private companion object {
        const val SAMPLE_SIZE_TEXT = "7.2 MB"
    }

    @Test
    fun `deriveHealth no leveldat no sentinel is corrupt`() {
        assertEquals(WorldHealth.CORRUPT, deriveHealth(isLevelDatReadable = false, isRecoverable = false, isLastRecordInterrupted = false))
    }

    @Test
    fun `deriveHealth no leveldat with sentinel is interrupted`() {
        assertEquals(
            WorldHealth.INTERRUPTED,
            deriveHealth(isLevelDatReadable = false, isRecoverable = true, isLastRecordInterrupted = false),
        )
    }

    @Test
    fun `deriveHealth readable leveldat with interrupted last record is interrupted`() {
        assertEquals(
            WorldHealth.INTERRUPTED,
            deriveHealth(isLevelDatReadable = true, isRecoverable = false, isLastRecordInterrupted = true),
        )
    }

    @Test
    fun `deriveHealth readable leveldat clean is ok`() {
        assertEquals(WorldHealth.OK, deriveHealth(isLevelDatReadable = true, isRecoverable = false, isLastRecordInterrupted = false))
    }

    @Test
    fun `deriveHealth corrupt-shaped but with interruption still corrupt`() {
        // no level.dat dominates: even a last-record interruption cannot upgrade it out of CORRUPT
        assertEquals(WorldHealth.CORRUPT, deriveHealth(isLevelDatReadable = false, isRecoverable = false, isLastRecordInterrupted = true))
    }

    @Test
    fun `isLastRecordInterrupted is false for empty history`() {
        assertEquals(false, isLastRecordInterrupted(emptyList()))
    }

    @Test
    fun `isLastRecordInterrupted is false for a single clean record`() {
        assertEquals(false, isLastRecordInterrupted(listOf(sampleRecordWithPlayers(emptyList()))))
    }

    @Test
    fun `isLastRecordInterrupted is false when last record was a clean DISCONNECT`() {
        val clean = sampleRecordWithPlayers(emptyList())
        assertEquals(false, isLastRecordInterrupted(listOf(clean.copy(interruptedBy = Interruption.DISCONNECT))))
    }

    @Test
    fun `isLastRecordInterrupted is true when last record was ERROR`() {
        val clean = sampleRecordWithPlayers(emptyList())
        assertEquals(true, isLastRecordInterrupted(listOf(clean.copy(interruptedBy = Interruption.ERROR))))
    }

    @Test
    fun `isLastRecordInterrupted is true when last record was CRASH`() {
        val clean = sampleRecordWithPlayers(emptyList())
        assertEquals(true, isLastRecordInterrupted(listOf(clean.copy(interruptedBy = Interruption.CRASH))))
    }

    @Test
    fun `isLastRecordInterrupted only inspects the last row so a clean tail after ERROR reads false`() {
        val clean = sampleRecordWithPlayers(emptyList())
        assertEquals(
            false,
            isLastRecordInterrupted(listOf(clean.copy(interruptedBy = Interruption.ERROR), clean)),
        )
    }

    @Test
    fun `chipFor isRecoverable wins over health and reports Recover`() {
        assertTrue(chipFor(isRecoverable = true, health = WorldHealth.CORRUPT, sizeText = SAMPLE_SIZE_TEXT) is Chip.Recover)
    }

    @Test
    fun `chipFor interrupted is Interrupted`() {
        assertTrue(chipFor(isRecoverable = false, health = WorldHealth.INTERRUPTED, sizeText = SAMPLE_SIZE_TEXT) is Chip.Interrupted)
    }

    @Test
    fun `chipFor corrupt is Corrupt`() {
        assertTrue(chipFor(isRecoverable = false, health = WorldHealth.CORRUPT, sizeText = SAMPLE_SIZE_TEXT) is Chip.Corrupt)
    }

    @Test
    fun `chipFor healthy returns the Size chip carrying the size text`() {
        val chip = chipFor(isRecoverable = false, health = WorldHealth.OK, sizeText = SAMPLE_SIZE_TEXT)
        val sized = assertIs<Chip.Size>(chip)
        assertEquals(SAMPLE_SIZE_TEXT, sized.text)
    }

    @Test
    fun `chipFor healthy with null size returns None so the slot is empty`() {
        assertTrue(chipFor(isRecoverable = false, health = WorldHealth.OK, sizeText = null) is Chip.None)
    }

    private fun sampleRecordWithPlayers(players: List<world.thearchive.wdl.storage.report.PlayerEntry>) =
        world.thearchive.wdl.storage.report.SessionRecord(
            downloadID = TestFixtures.SAMPLE_DOWNLOAD_ID,
            startedAt = TestFixtures.SAMPLE_STARTED_AT,
            finishedAt = null,
            durationSeconds = null,
            downloadedBy =
                world.thearchive.wdl.storage.report.DownloadedBy(
                    TestFixtures.SAMPLE_PLAYER_NAME,
                    TestFixtures.SAMPLE_PLAYER_UUID,
                ),
            wdlVersion = "v",
            mcVersion = "v",
            loader =
                world.thearchive.wdl.storage.report
                    .LoaderEntry("l", "v"),
            interruptedBy = null,
            errorMessage = null,
            statistics = null,
            server = null,
            singleplayer = null,
            dimensions = null,
            players = players,
            settingsSnapshot = com.google.gson.JsonObject(),
        )
}
