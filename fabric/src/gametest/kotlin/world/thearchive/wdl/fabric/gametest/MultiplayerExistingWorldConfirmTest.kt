package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.gui.screens.ConfirmScreen
import world.thearchive.wdl.capture.CaptureController
import java.nio.file.Files
import java.nio.file.Path

/**
 * The merge-confirm dialog routes the user's choice when a download targets a save folder that already
 * exists on disk. Requesting a download into an existing folder without pre-confirming the merge raises
 * the dialog; clicking Continue resumes the download into that same folder, and clicking Cancel starts
 * nothing and returns to the download screen, leaving the existing folder untouched.
 *
 * Every other harness scenario enters capture with the merge already confirmed, so this is the only test
 * that drives the unconfirmed entry and the dialog the download screen's Start button raises on an
 * existing-world row. A routing regression here, Continue failing to resume or Cancel silently starting a
 * download the user declined, would otherwise go uncaught.
 *
 * The dialog must actually appear before a button is clicked, or the test proves nothing: each facet runs
 * a real capture into the folder first so it exists on disk, then waits for the ConfirmScreen before
 * clicking. The default configuration backs the world up before merging, so the Continue assertion waits
 * for the capture to begin rather than assuming it starts synchronously; the wait passes whether the
 * backup runs first or not, so the routing pin does not depend on the backup setting.
 */
class MultiplayerExistingWorldConfirmTest : FabricClientGameTest {
    private companion object {
        const val CONTINUE_CAPTURE = "existing-world-confirm-continue"
        const val CANCEL_CAPTURE = "existing-world-confirm-cancel"

        const val CONTINUE_BUTTON_KEY = "wdl.gui.capture.existing_world_confirm.button.continue"
        const val CANCEL_BUTTON_KEY = "wdl.gui.capture.existing_world_confirm.button.cancel"

        // DownloadScreen is internal to the common module, so the gametest cannot reference the type; the
        // current-screen assertion matches on its fully qualified class name instead.
        const val DOWNLOAD_SCREEN_CLASS = "world.thearchive.wdl.gui.DownloadScreen"

        const val SCAN_TICKS = 20

        // The default pre-merge backup zips the existing world before the resume begins, so the
        // capture-begin wait gets room beyond the immediate, no-backup path.
        const val RESUME_BEGIN_TIMEOUT_TICKS = 200

        const val CANCEL_SETTLE_TICKS = 10
    }

    override fun runTest(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.onDedicatedServer(context) { _ ->
            assertContinueResumesIntoExistingWorld(context)
            assertCancelLeavesExistingWorldUntouched(context)
        }
    }

    // Continue resumes the download into the same existing folder. A first capture writes the folder and
    // its single session-report row; requesting a second capture into it without pre-confirming raises the
    // dialog; Continue must begin a capture (isCapturing flips true) that finalizes its report row into the
    // same folder, so its download.jsonl grows from one row to two. A fresh-folder regression would leave
    // the row count at one.
    private fun assertContinueResumesIntoExistingWorld(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.startCapture(context, CONTINUE_CAPTURE)
        context.waitTicks(SCAN_TICKS)
        MultiplayerCaptureDriver.stopCaptureAndDrain(context)

        val report = MultiplayerCaptureDriver.captureSessionReport(context, CONTINUE_CAPTURE)
        assertReportRowCount(report, 1, "after the first capture wrote the folder")

        openMergeConfirmDialog(context, CONTINUE_CAPTURE)
        if (CaptureController.isCapturing) {
            throw AssertionError("a capture started while the merge dialog was open; the dialog must gate it")
        }

        context.clickScreenButton(CONTINUE_BUTTON_KEY)
        context.waitFor({ CaptureController.isCapturing }, RESUME_BEGIN_TIMEOUT_TICKS)
        MultiplayerCaptureDriver.stopCaptureAndDrain(context)

        assertReportRowCount(report, 2, "after Continue resumed into the same folder")
    }

    // Cancel starts nothing and returns to the download screen, leaving the existing folder untouched. A
    // first capture writes the folder; its level.dat bytes are snapshotted; requesting a second capture
    // without pre-confirming raises the dialog; Cancel must leave isCapturing false, show the download
    // screen, and leave the folder's level.dat byte-identical. A regression that started a download on
    // Cancel would flip isCapturing and rewrite level.dat.
    private fun assertCancelLeavesExistingWorldUntouched(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.startCapture(context, CANCEL_CAPTURE)
        context.waitTicks(SCAN_TICKS)
        MultiplayerCaptureDriver.stopCaptureAndDrain(context)

        val levelData = MultiplayerCaptureDriver.captureLevelData(context, CANCEL_CAPTURE)
        val before = Files.readAllBytes(levelData)

        openMergeConfirmDialog(context, CANCEL_CAPTURE)
        context.clickScreenButton(CANCEL_BUTTON_KEY)
        context.waitTicks(CANCEL_SETTLE_TICKS)

        if (CaptureController.isCapturing) {
            throw AssertionError("Cancel started a capture the user declined; declining the merge must start nothing")
        }
        assertCurrentScreenIsDownloadScreen(context)
        val after = Files.readAllBytes(levelData)
        if (!before.contentEquals(after)) {
            throw AssertionError(
                "Cancel changed the existing world's level.dat; declining the merge must leave the folder untouched",
            )
        }

        // onConfirmNo left the download screen open; return to the game so the connection close ends the
        // run on the title screen, as every other scenario does.
        context.setScreen { null }
    }

    // Requests a capture into an existing folder without pre-confirming the merge, the entry the download
    // screen's Start button takes on an existing-world row. With the folder present this raises the merge
    // dialog (a ConfirmScreen); waiting for it is the vacuity guard, since a missing dialog would let the
    // following button click match nothing or the wrong screen.
    private fun openMergeConfirmDialog(
        context: ClientGameTestContext,
        captureName: String,
    ) {
        context.runOnClient<RuntimeException> {
            CaptureController.start(captureName, verbatim = true, confirmed = false)
        }
        context.waitForScreen(ConfirmScreen::class.java)
    }

    private fun assertCurrentScreenIsDownloadScreen(context: ClientGameTestContext) {
        context.runOnClient<RuntimeException> { minecraft ->
            val screenName = minecraft.screen?.javaClass?.name
            if (screenName != DOWNLOAD_SCREEN_CLASS) {
                error("Cancel did not return to the download screen; the current screen is $screenName")
            }
        }
    }

    private fun assertReportRowCount(
        report: Path,
        expected: Int,
        whenLabel: String,
    ) {
        val rows = Files.readAllLines(report).count { it.isNotBlank() }
        if (rows != expected) {
            throw AssertionError("expected $expected session-report row(s) $whenLabel but found $rows in $report")
        }
    }
}
