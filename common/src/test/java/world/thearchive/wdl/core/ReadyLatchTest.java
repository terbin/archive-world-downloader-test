package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ReadyLatchTest {
    @Test
    void stashedRunnableRunsOnceAtDrainThenImmediatelyAfter() {
        ReadyLatch latch = new ReadyLatch();
        AtomicInteger runs = new AtomicInteger();
        latch.runWhenReady(runs::incrementAndGet);
        assertEquals(0, runs.get(), "stashed until ready");
        latch.markReadyAndDrain();
        assertEquals(1, runs.get(), "drained once");
        latch.runWhenReady(runs::incrementAndGet);
        assertEquals(2, runs.get(), "after ready, a later runnable runs immediately");
    }
}
