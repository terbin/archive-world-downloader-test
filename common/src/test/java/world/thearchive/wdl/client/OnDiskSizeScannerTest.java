package world.thearchive.wdl.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The off-thread folder-size walk feeding the download screen's on-disk size: delivery and close. */
class OnDiskSizeScannerTest {
    private static final long AWAIT_MILLIS = 2000;

    @Test
    void deliversTheOnDiskTotalBack(@TempDir Path folder) throws IOException, InterruptedException {
        Files.write(folder.resolve("level.dat"), new byte[100]);
        Path region = Files.createDirectories(folder.resolve("region"));
        Files.write(region.resolve("r.0.0.mca"), new byte[50]);

        OnDiskSizeScanner scanner = new OnDiskSizeScanner();
        try {
            scanner.submit(folder);
            OnDiskSizeScanner.Result result = awaitOne(scanner, folder);
            assertEquals(OptionalLong.of(150), result.size(), "the walk delivers the recursive on-disk total");
        } finally {
            scanner.close();
        }
    }

    @Test
    void deliversEmptyWhenTheWalkFails(@TempDir Path parent) throws InterruptedException {
        Path missing = parent.resolve("does-not-exist");

        OnDiskSizeScanner scanner = new OnDiskSizeScanner();
        try {
            scanner.submit(missing);
            OnDiskSizeScanner.Result result = awaitOne(scanner, missing);
            assertTrue(result.size().isEmpty(), "a failed walk delivers no size, so the row shows none");
        } finally {
            scanner.close();
        }
    }

    @Test
    void submitAfterCloseSchedulesNothing(@TempDir Path folder) {
        OnDiskSizeScanner scanner = new OnDiskSizeScanner();
        assertFalse(scanner.isClosed(), "a fresh scanner is open");
        scanner.close();
        assertTrue(scanner.isClosed(), "close() marks the scanner closed");

        scanner.submit(folder); // never throws and schedules nothing for the screen the next open has replaced

        assertTrue(scanner.drainCompleted().isEmpty(), "a walk submitted after close is never delivered");
    }

    @Test
    void drainDeliversEveryFolderSubmitted(@TempDir Path parent) throws IOException, InterruptedException {
        Path first = Files.createDirectories(parent.resolve("first"));
        Files.write(first.resolve("a.bin"), new byte[10]);
        Path second = Files.createDirectories(parent.resolve("second"));
        Files.write(second.resolve("b.bin"), new byte[20]);

        OnDiskSizeScanner scanner = new OnDiskSizeScanner();
        try {
            scanner.submit(first);
            scanner.submit(second);
            Map<Path, OptionalLong> delivered = awaitAll(scanner, first, second);
            assertEquals(OptionalLong.of(10), delivered.get(first), "the first folder's size lands");
            assertEquals(OptionalLong.of(20), delivered.get(second), "the second folder's size lands");
        } finally {
            scanner.close();
        }
    }

    /** Drain until the submitted folder's result lands, failing after a bounded wait rather than blocking forever. */
    private static OnDiskSizeScanner.Result awaitOne(OnDiskSizeScanner scanner, Path folder)
            throws InterruptedException {
        return awaitDrained(scanner, byFolder -> byFolder.containsKey(folder), byFolder -> byFolder.get(folder),
                "the walk result did not arrive within " + AWAIT_MILLIS + " ms");
    }

    /** Drain until every submitted folder's result has landed; order across folders is not guaranteed. */
    private static Map<Path, OptionalLong> awaitAll(OnDiskSizeScanner scanner, Path... folders)
            throws InterruptedException {
        return awaitDrained(scanner, byFolder -> {
            for (Path folder : folders) {
                if (!byFolder.containsKey(folder)) {
                    return false;
                }
            }
            return true;
        }, byFolder -> {
            Map<Path, OptionalLong> delivered = new HashMap<>();
            for (Map.Entry<Path, OnDiskSizeScanner.Result> entry : byFolder.entrySet()) {
                delivered.put(entry.getKey(), entry.getValue().size());
            }
            return delivered;
        }, "not all walk results arrived within " + AWAIT_MILLIS + " ms");
    }

    /**
     * The shared bounded-polling loop: drain completed walks into a folder-keyed map every 5 ms until
     * {@code ready} accepts the accumulation, then hand it to {@code extract}; on timeout fail with
     * {@code timeoutMessage} rather than block forever. The two await helpers differ only in that predicate
     * and what they extract.
     */
    private static <T> T awaitDrained(OnDiskSizeScanner scanner,
            Predicate<Map<Path, OnDiskSizeScanner.Result>> ready,
            Function<Map<Path, OnDiskSizeScanner.Result>, T> extract, String timeoutMessage)
            throws InterruptedException {
        Map<Path, OnDiskSizeScanner.Result> byFolder = new HashMap<>();
        long deadline = System.nanoTime() + AWAIT_MILLIS * 1_000_000L;
        while (System.nanoTime() < deadline) {
            for (OnDiskSizeScanner.Result result : scanner.drainCompleted()) {
                byFolder.put(result.folder(), result);
            }
            if (ready.test(byFolder)) {
                return extract.apply(byFolder);
            }
            Thread.sleep(5);
        }
        throw new AssertionError(timeoutMessage);
    }
}
