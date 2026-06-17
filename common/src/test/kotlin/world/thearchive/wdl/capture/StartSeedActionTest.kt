package world.thearchive.wdl.capture

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

// Pure decision-table tests for the start-of-capture seed. The action itself
// (syncCacheFromWorldState / re-emit) is MC-coupled and exercised by the
// client gametests; the three-way choice is the locus of the
// stop-before-subscribe teardown race, so it lives in a pure function this
// suite pins directly.
class StartSeedActionTest {
    @Test
    fun live_capture_seeds_world_state() {
        assertEquals(
            StartSeedAction.SEED,
            startSeedAction(drainAlive = true, stopRequested = false, levelPresent = true),
        )
    }

    @Test
    fun stop_before_subscribe_signals_done() {
        // The drain is still suspended on its channel but a stop was requested
        // before the subscriber existed: re-emit the done tail so the live
        // collect loop receives it and reaches its cleanup.
        assertEquals(
            StartSeedAction.SIGNAL_DONE,
            startSeedAction(drainAlive = true, stopRequested = true, levelPresent = true),
        )
    }

    @Test
    fun disconnect_before_subscribe_signals_done() {
        // The disconnect form of the same race: the level is gone but the drain
        // is still live, so the done tail must still reach the collect loop.
        assertEquals(
            StartSeedAction.SIGNAL_DONE,
            startSeedAction(drainAlive = true, stopRequested = false, levelPresent = false),
        )
    }

    @Test
    fun terminated_drain_takes_no_action() {
        // The teardown race: a fast stop let the IO drain close its channel and
        // run its cleanup tail before the render thread dequeued this seed, and
        // onDrainComplete reset stopRequested back to false. Keying on the
        // reset flag alone seeds the whole render-distance set into the closed
        // channel, escalating ~150 spurious "data dropped" errors. A terminated
        // drain needs nothing further.
        assertEquals(
            StartSeedAction.NONE,
            startSeedAction(drainAlive = false, stopRequested = false, levelPresent = true),
        )
    }

    @Test
    fun terminated_drain_does_not_re_emit_even_when_stop_still_set() {
        // Liveness must short-circuit ahead of the stop / level checks. If the
        // drain has terminated, re-emitting the done tail would land in the
        // closed channel and escalate one spurious drop, so NONE has to win
        // over SIGNAL_DONE regardless of the lingering stop flag.
        assertEquals(
            StartSeedAction.NONE,
            startSeedAction(drainAlive = false, stopRequested = true, levelPresent = false),
        )
    }
}
