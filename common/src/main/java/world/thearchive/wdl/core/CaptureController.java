package world.thearchive.wdl.core;

import java.util.Objects;
import java.util.OptionalLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * The version-agnostic capture orchestrator: a small state machine driving
 * {@code IDLE -> RECORDING -> SAVING -> IDLE}. It imports no {@code net.minecraft.*} type
 * (CI-enforced): the MC-typed work (snapshotting loaded chunks, writing the region files and
 * level.dat) lives behind the {@link Session} seam, whose impl the loader/adapter layer supplies.
 *
 * <p>Threading: {@link #tick()} runs on the client main thread, and so does the whole
 * per-chunk snapshot inside {@code Session.captureTick()}; only immutable tags cross to the async IO
 * worker. This controller holds no locks and must only ever be touched from that one thread.
 *
 * <p>The save is asynchronous: {@link Session#finish()} only <em>begins</em> the background write and
 * returns at once (so the keybind/command never freezes), and the controller stays {@link
 * CaptureState#SAVING} (polling {@link Session#saveComplete()} each tick on the main thread) until
 * the write reports done, then returns to {@link CaptureState#IDLE}. A second capture cannot start
 * until then.
 *
 * <p>For the HUD the controller carries three time-aware reads past the live session's teardown: the
 * counts freeze at {@code /wdl stop} and hold through the save and a post-save done linger; the elapsed
 * timer freezes the same way; and {@link #doneElapsedMillis()} reports time since the save completed so
 * the overlay can draw the done frame and fade it out.
 */
public final class CaptureController {
    /**
     * The window the frozen counts and elapsed timer stay readable after a save completes, comfortably past
     * the longest configurable HUD done linger plus its fade, so the overlay never reads a blanked snapshot
     * mid-linger. The overlay applies its own (shorter) configured linger to decide when to stop drawing.
     */
    private static final long DONE_LINGER_HOLD_MILLIS = 60_000L;

    /** The MC-typed capture work, abstracted so the controller stays MC-free. */
    public interface Session {
        /** Snapshot any newly-eligible loaded chunks (called once per client tick while recording). */
        void captureTick();

        /**
         * Begin the asynchronous save (write level.dat, drain and close the region storage, report the
         * saved world). Returns immediately; the controller then polls {@link #saveComplete()} each tick.
         */
        void finish();

        /**
         * Polled on the client main thread each tick while saving: {@code true} once the background write
         * has finished (success or failure). The session surfaces its own outcome message on completion.
         */
        boolean saveComplete();

        /** Live progress so far, as MC-free counts (read for the status command and HUD). */
        CaptureCounts counts();

        /**
         * The live captured-set: which loaded containers had their contents captured this session, read by
         * the unsaved-container outline to decide which still carry a rim. Same-thread read, no snapshot.
         */
        CapturedContainers capturedContainers();

        /**
         * The prior-session recovered coverage the resume scan has published, read by the outline so a
         * re-arriving prior-captured container settles to the recovered hue rather than unsaved. Empty on
         * a fresh download; published by the writer thread as one atomic reference swap, read here.
         */
        RecoveredCoverage recoveredCoverage();

        /** The current finalization phase while the background save drains, for the HUD bar. */
        SaveStage saveStage();

        /** The current finalization phase's fraction in {@code [0, 1]}; 0 unless a save is draining. */
        float saveProgress();
    }

    private final LongSupplier clockMillis;

    private CaptureState state = CaptureState.IDLE;
    private @Nullable Session session;

    // Saved chunk positions for the XaeroPlus overlay: owned here, on the singleton that outlives
    // individual sessions, so the off-render-thread overlay reads a stably published reference. The live session
    // writes to it; it is cleared at start and stop so the overlay is empty whenever a capture is not recording.
    private final SavedChunkIndex savedChunks = new SavedChunkIndex();

    // The stop-time snapshot held through SAVING and the done linger (the live session is gone during the
    // save). Armed at stop(), read by counts() while not recording, cleared at the next start() or once the
    // controller has been idle past the hold window.
    private CaptureCounts frozenCounts = CaptureCounts.EMPTY;
    private long startMillis;
    private long frozenElapsedMillis;
    private long saveCompletedMillis;
    private boolean hasCompletedSave;

    public CaptureController() {
        this(System::currentTimeMillis);
    }

    CaptureController(LongSupplier clockMillis) {
        this.clockMillis = clockMillis;
    }

    public CaptureState state() {
        return state;
    }

    /**
     * Capture counts for the status command and HUD: live while recording, the stop-time frozen snapshot
     * through saving and the done linger, {@link CaptureCounts#EMPTY} when idle and past the linger.
     */
    public CaptureCounts counts() {
        if (state == CaptureState.RECORDING && session != null) {
            return session.counts();
        }
        if (state == CaptureState.SAVING || isWithinDoneHold()) {
            return frozenCounts;
        }
        return CaptureCounts.EMPTY;
    }

    /**
     * The live captured-set while recording, {@link CapturedContainers#EMPTY} otherwise. Unlike the counts it
     * is not held through saving: the unsaved-container rims are a live to-do list that stops the moment the
     * capture ends and the drain begins, so the outline reads an empty set once idle.
     */
    public CapturedContainers capturedContainers() {
        if (state == CaptureState.RECORDING && session != null) {
            return session.capturedContainers();
        }
        return CapturedContainers.EMPTY;
    }

    /** The saved-chunk-position index for the XaeroPlus overlay; snapshotted off-thread by the supplier. */
    public SavedChunkIndex savedChunks() {
        return savedChunks;
    }

    /** The prior-session recovered coverage while recording, {@link RecoveredCoverage#EMPTY} otherwise. */
    public RecoveredCoverage recoveredCoverage() {
        if (state == CaptureState.RECORDING && session != null) {
            return session.recoveredCoverage();
        }
        return RecoveredCoverage.EMPTY;
    }

    /**
     * The capture's elapsed wall-clock time: counting up while recording, frozen at the {@code /wdl stop}
     * duration through saving and the done linger, 0 when idle and past the linger.
     */
    public long elapsedMillis() {
        if (state == CaptureState.RECORDING) {
            return Math.max(0L, clockMillis.getAsLong() - startMillis);
        }
        if (state == CaptureState.SAVING || isWithinDoneHold()) {
            return frozenElapsedMillis;
        }
        return 0L;
    }

    /** The finalization phase while saving; {@link SaveStage#NONE} otherwise (no bar during capture or idle). */
    public SaveStage saveStage() {
        return state == CaptureState.SAVING && session != null ? session.saveStage() : SaveStage.NONE;
    }

    /** The finalization phase's fraction while saving; 0 otherwise. */
    public float saveProgress() {
        return state == CaptureState.SAVING && session != null ? session.saveProgress() : 0.0f;
    }

    /**
     * Milliseconds since the last save completed, while the controller is idle within the done-linger hold;
     * {@linkplain OptionalLong#empty() empty} while recording or saving, before any save has completed, or
     * once past the hold. The overlay reads this to draw and fade the done frame.
     */
    public OptionalLong doneElapsedMillis() {
        if (!isWithinDoneHold()) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(clockMillis.getAsLong() - saveCompletedMillis);
    }

    /** Begin recording with a fresh session (no-op if already recording/saving). */
    public void start(Supplier<Session> sessionFactory) {
        if (state == CaptureState.IDLE) {
            savedChunks.clear();
            session = sessionFactory.get();
            state = CaptureState.RECORDING;
            startMillis = clockMillis.getAsLong();
            frozenCounts = CaptureCounts.EMPTY;
            frozenElapsedMillis = 0L;
            hasCompletedSave = false; // a fresh capture clears any lingering done frame
        }
    }

    /**
     * Per-tick hook (main thread): capture eligible chunks while recording, or (while saving) poll the
     * background write and return to idle once it has completed, stamping the done-linger start.
     */
    public void tick() {
        if (session == null) {
            return;
        }
        if (state == CaptureState.RECORDING) {
            session.captureTick();
        } else if (state == CaptureState.SAVING && session.saveComplete()) {
            // The save drain grows the counts past the stop-time freeze (chunk-prime entity snapshots and
            // promoted packet frames), so the done linger must show the written totals, not the stop figures.
            frozenCounts = session.counts();
            session = null;
            state = CaptureState.IDLE;
            saveCompletedMillis = clockMillis.getAsLong();
            hasCompletedSave = true;
        }
    }

    /** Begin saving the world to disk (no-op unless recording); the write drains asynchronously. */
    public void stop() {
        if (state == CaptureState.RECORDING) {
            Session active = Objects.requireNonNull(session, "session is set whenever state is RECORDING");
            // Snapshot the counts and elapsed time before finish() tears the live session down, so the HUD
            // keeps showing the stop-time figures through the save and the done linger.
            frozenCounts = active.counts();
            frozenElapsedMillis = Math.max(0L, clockMillis.getAsLong() - startMillis);
            state = CaptureState.SAVING;
            active.finish(); // returns at once; tick() polls saveComplete() until the write is done
            savedChunks.clear();
        }
    }

    /** Auto-flush when the player disconnects mid-recording. */
    public void onDisconnect() {
        stop();
    }

    private boolean isWithinDoneHold() {
        return state == CaptureState.IDLE && hasCompletedSave
                && clockMillis.getAsLong() - saveCompletedMillis <= DONE_LINGER_HOLD_MILLIS;
    }
}
