package world.thearchive.wdl.storage

import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import world.thearchive.wdl.log
import world.thearchive.wdl.mc
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

// Background folder-size walk for the download screen's existing-worlds list. Walking a
// multi-GB capture must not block the client thread, so the walk runs on a
// worker coroutine (own SupervisorJob + Dispatchers.IO, mirroring WorldBackup)
// and the result is marshaled back to the client thread via the onSize
// callback. A failed or empty walk yields 0 and is simply not displayed.
internal object WorldSizeScanner {
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO + CoroutineName("wdl-world-size"),
        )

    // In-flight walk per world folder. Re-opening the download screen or hitting
    // resize-driven init() rebuilds would otherwise spawn fresh launches over
    // the already-running walks, fanning the IO dispatcher with redundant work
    // and pinning the prior screen's callback closures. Each launch removes its
    // own entry on completion (success, failure, or cancellation) so the next
    // genuine open re-walks the same folder.
    private val inFlight = ConcurrentHashMap<String, Job>()

    // Sum of regular-file sizes under directory, recursively. Returns 0 for a missing
    // or unreadable tree rather than throwing; the size badge is best-effort.
    fun sumFolderBytes(directory: Path): Long {
        if (!Files.isDirectory(directory)) return 0L
        return try {
            Files.walk(directory).use { stream ->
                stream
                    .filter { Files.isRegularFile(it) }
                    .mapToLong { runCatching { Files.size(it) }.getOrDefault(0L) }
                    .sum()
            }
        } catch (e: Exception) {
            log.warn("Failed to walk world folder size for {}", directory, e)
            0L
        }
    }

    // Walk worldFolderName under the saves directory off-thread; deliver the result on
    // the client thread. Dedup-skips when a walk for the same folder is already
    // in flight, so a resize wave or a quick reopen does not stack launches.
    // onSize is not called if the walk throws unexpectedly.
    fun scan(
        worldFolderName: String,
        onSize: (Long) -> Unit,
    ) {
        if (inFlight.containsKey(worldFolderName)) return
        val directory = mc.levelSource.baseDir.resolve(worldFolderName)
        val job =
            scope.launch {
                try {
                    val size = sumFolderBytes(directory)
                    mc.execute { onSize(size) }
                } finally {
                    inFlight.remove(worldFolderName)
                }
            }
        inFlight[worldFolderName] = job
    }

    // Cancel every in-flight walk. Called at screen close to release the
    // closure refs that pin the prior screen's entry list, and at JVM
    // shutdown so a folder walk is not still holding file descriptors when
    // the JVM exits.
    internal fun cancelAll() {
        inFlight.values.forEach(Job::cancel)
        inFlight.clear()
    }

    // JVM-shutdown entry point invoked from Wdl.onJvmShutdown. Folder walks
    // are best-effort and hold no on-disk state that needs finalization, so
    // cancel-no-wait is sufficient; the scope.cancel cascades to any survivor.
    internal fun requestShutdown() {
        cancelAll()
        scope.cancel()
    }
}
