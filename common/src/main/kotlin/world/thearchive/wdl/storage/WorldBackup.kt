package world.thearchive.wdl.storage

import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.config
import world.thearchive.wdl.log
import world.thearchive.wdl.mc
import world.thearchive.wdl.resolveContained
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// Pre-merge world backup. Before a download merges into an existing world, zip
// that world's current state to "<world>-backup.zip" so a bad merge can be
// rolled back. The zip runs on a worker coroutine so the client never blocks;
// the result is marshaled back to the client thread, which clears the
// CaptureController.isBackingUp guard and then starts the capture (success) or
// reports the failure (error / cancellation), never starting on a failed backup.
internal object WorldBackup {
    // Own SupervisorJob + Dispatchers.IO scope, mirroring StoragePipeline: it
    // outlives any one backup and a failure must not tear down a sibling or
    // lock out later backups.
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO + CoroutineName("wdl-world-backup"),
        )

    fun run(
        worldFolderName: String,
        onDone: () -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        val savesDirectory = mc.levelSource.baseDir
        val source =
            savesDirectory.resolveContained(worldFolderName) ?: run {
                onError(IOException("Refusing backup source outside saves dir: $worldFolderName"))
                return
            }
        val destName =
            try {
                FolderZipper.resolveUniqueZipName("$worldFolderName-backup")
            } catch (e: IOException) {
                onError(e)
                return
            }
        val dest =
            savesDirectory.resolveContained(destName) ?: run {
                onError(IOException("Refusing backup destination outside saves dir: $destName"))
                return
            }
        scope.launch {
            runBackupBody(
                source = source,
                dest = dest,
                zip = { FolderZipper.zipFolder(source, dest, {}, config.debug.logCompressionProgress) },
                marshal = { block -> mc.execute { block() } },
                onDone = onDone,
                onError = onError,
            )
        }
    }

    // The mc-free core of run(): zip, then on any exit clear the guard, delete a
    // partial, and route the outcome. Held apart from run()'s saves-dir reads and
    // its client-thread marshal so :common:test can pin the failure routing
    // without a live client, the way StartSeedActionTest pins the teardown-race
    // decision the gametests cannot force. run() injects the real zip op and the
    // mc.execute marshal; the decision path is unchanged.
    internal fun runBackupBody(
        source: Path,
        dest: Path,
        zip: () -> Unit,
        marshal: (() -> Unit) -> Unit,
        onDone: () -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        var ok = false
        var failure: Throwable? = null
        try {
            zip()
            ok = true
        } catch (e: IOException) {
            failure = e
            log.error("Failed to back up $source before merge", e)
        } finally {
            // Reset the guard in finally, not in the success/failure paths, so
            // success, failure, and coroutine cancellation all clear it; a guard
            // left true would silently disable every later download until
            // restart. Delete the partial on any non-success exit so a
            // half-written zip is never mistaken for a valid rollback point.
            if (!ok) runCatching { Files.deleteIfExists(dest) }
            marshal {
                CaptureController.isBackingUp = false
                if (ok) onDone() else onError(failure ?: IOException("World backup did not complete"))
            }
        }
    }

    // JVM-shutdown entry point invoked from Wdl.onJvmShutdown. Cancels the
    // scope's SupervisorJob, which cascades CancellationException into any
    // in-flight zip launch; the existing try/finally then deletes the partial
    // .zip and clears CaptureController.isBackingUp via mc.execute (no-op if the
    // client task queue is gone by this point). Bounded by a grace timeout so
    // a long zip cannot stall the shutdown hook.
    internal fun requestShutdown() {
        val job = scope.coroutineContext[Job] ?: return
        if (!job.isActive) return
        runBlocking {
            withTimeoutOrNull(SHUTDOWN_GRACE) { job.cancelAndJoin() }
        }
        scope.cancel()
    }

    private val SHUTDOWN_GRACE: Duration = 5.seconds
}
