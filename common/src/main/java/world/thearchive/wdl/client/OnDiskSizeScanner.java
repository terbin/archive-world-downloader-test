package world.thearchive.wdl.client;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import world.thearchive.wdl.core.export.FolderSize;

/**
 * Walks download folders off the render thread so the download screen can fill in each row's on-disk size: the
 * screen submits a folder here the first time the row is drawn and drains the true on-disk total when it lands;
 * a row shows no size until then. The walk reuses {@link FolderSize#onDiskSize} (the one size algorithm) on a
 * single daemon thread, so folders are walked sequentially and cannot saturate disk I/O on weak hardware. Each
 * completed walk crosses back as a {@link Result} on a queue the screen drains on its tick, never a callback,
 * matching the mod's hand-off discipline.
 *
 * <p>{@link #close()} stops the scanner when its screen closes: queued walks are dropped, and because the
 * underlying {@link FolderSize} walk is uninterruptible, a walk already running simply finishes on the daemon
 * thread and its {@link Result} is discarded rather than written into the replaced screen. Daemon threads also
 * mean a survivor walk can never block JVM exit.
 */
final class OnDiskSizeScanner implements AutoCloseable {
    /** One finished walk: the folder and its on-disk size, {@linkplain OptionalLong#empty() empty} if it failed. */
    record Result(Path folder, OptionalLong size) {}

    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "wdl-size-scanner");
        thread.setDaemon(true);
        return thread;
    });
    private final Queue<Result> completed = new ConcurrentLinkedQueue<>();
    private volatile boolean closed;

    /** Schedule an off-thread walk of {@code folder}; its size is delivered through {@link #drainCompleted()}. */
    void submit(Path folder) {
        if (closed) {
            return;
        }
        try {
            executor.execute(() -> {
                OptionalLong size = FolderSize.onDiskSize(folder);
                if (!closed) {
                    completed.add(new Result(folder, size));
                }
            });
        } catch (RejectedExecutionException e) {
            // Closed concurrently with this submit; the screen the result would feed is already gone.
        }
    }

    /** Whether the scanner has been closed; a closed scanner accepts no walks and must be replaced to scan again. */
    boolean isClosed() {
        return closed;
    }

    /** The walks finished since the last drain, oldest first; called on the render thread (the screen tick). */
    List<Result> drainCompleted() {
        List<Result> drained = new ArrayList<>();
        Result result;
        while ((result = completed.poll()) != null) {
            drained.add(result);
        }
        return drained;
    }

    @Override
    public void close() {
        closed = true;
        executor.shutdownNow();
    }
}
