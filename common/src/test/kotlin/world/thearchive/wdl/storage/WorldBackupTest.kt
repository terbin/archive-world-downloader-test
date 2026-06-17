package world.thearchive.wdl.storage

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import world.thearchive.wdl.capture.CaptureController
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Pins the pre-merge backup fail-safe at its mc-free core. WorldBackup.run wraps
// runBackupBody in a worker coroutine and the mc.execute marshal; the routing it
// performs is the data-safety promise of an archival tool: a failed backup must
// never become a merge, must clear the isBackingUp guard, and must delete the
// half-written zip. The guard-clear and the partial-delete are the
// irreversible-loss risks, a stuck guard silently disables every later download
// and a kept partial is a false rollback point, so they are pinned here directly
// rather than left to the client-only gametest, which can reach neither the
// internal guard nor a deterministic zip failure.
class WorldBackupTest {
    @AfterEach
    fun clearGuard() {
        CaptureController.isBackingUp = false
    }

    // A failed backup routes to onError, never onDone. run()'s onDone lambda is the
    // sole caller of CaptureController.start, so routing away from it is exactly
    // "never merge into a world we could not back up".
    @Test
    fun `failed backup routes to onError and never onDone`(
        @TempDir workspace: Path,
    ) {
        val outcome = drive(workspace, zipSucceeds = false)
        assertTrue(outcome.errored, "a failed backup must route to onError")
        assertFalse(
            outcome.completed,
            "a failed backup must not route to onDone; onDone is the only path that starts the merge",
        )
    }

    @Test
    fun `failed backup clears the isBackingUp guard`(
        @TempDir workspace: Path,
    ) {
        CaptureController.isBackingUp = true
        drive(workspace, zipSucceeds = false)
        assertFalse(
            CaptureController.isBackingUp,
            "a failed backup must clear isBackingUp; a stuck guard silently blocks every later download until restart",
        )
    }

    @Test
    fun `failed backup deletes the half-written zip`(
        @TempDir workspace: Path,
    ) {
        val dest = workspace.resolve("world-backup.zip")
        Files.writeString(dest, "half-written zip bytes")
        driveWithDest(workspace, dest, zipSucceeds = false)
        assertFalse(
            Files.exists(dest),
            "a failed backup must delete its partial zip; a half-written zip must never survive as a false rollback point",
        )
    }

    // The existing world the backup reads is never written by the backup path, so a
    // failed backup leaves it byte-untouched; this pins that the source is only read.
    @Test
    fun `failed backup leaves the existing world untouched`(
        @TempDir workspace: Path,
    ) {
        val source = Files.createDirectories(workspace.resolve("world"))
        val levelDat = source.resolve("level.dat")
        Files.writeString(levelDat, "existing world bytes")
        val before = Files.readAllBytes(levelDat)

        WorldBackup.runBackupBody(
            source = source,
            dest = workspace.resolve("world-backup.zip"),
            zip = { throw IOException("forced zip failure") },
            marshal = { it() },
            onDone = {},
            onError = {},
        )

        assertTrue(
            before.contentEquals(Files.readAllBytes(levelDat)),
            "a failed backup must leave the existing world byte-untouched",
        )
    }

    // The success twin: the same core routes a clean zip to onDone, still clears the
    // guard, and keeps the finished zip. Without it the failure assertions could pass
    // against a core that simply does nothing.
    @Test
    fun `successful backup routes to onDone, clears the guard, and keeps the zip`(
        @TempDir workspace: Path,
    ) {
        CaptureController.isBackingUp = true
        val dest = workspace.resolve("world-backup.zip")
        val outcome = driveWithDest(workspace, dest, zipSucceeds = true)

        assertTrue(outcome.completed, "a clean backup must route to onDone")
        assertFalse(outcome.errored, "a clean backup must not route to onError")
        assertFalse(CaptureController.isBackingUp, "the guard clears on success too")
        assertTrue(Files.exists(dest), "a finished backup zip must be kept as the rollback point")
    }

    private class Outcome {
        var completed = false
        var errored = false
    }

    private fun drive(
        workspace: Path,
        zipSucceeds: Boolean,
    ): Outcome = driveWithDest(workspace, workspace.resolve("world-backup.zip"), zipSucceeds)

    private fun driveWithDest(
        workspace: Path,
        dest: Path,
        zipSucceeds: Boolean,
    ): Outcome {
        val source = Files.createDirectories(workspace.resolve("world"))
        val outcome = Outcome()
        WorldBackup.runBackupBody(
            source = source,
            dest = dest,
            zip = {
                if (zipSucceeds) Files.writeString(dest, "finished zip") else throw IOException("forced zip failure")
            },
            // The production marshal is mc.execute, a hop onto the client thread; the
            // test runs the block inline so the routing resolves synchronously.
            marshal = { it() },
            onDone = { outcome.completed = true },
            onError = { outcome.errored = true },
        )
        return outcome
    }
}
