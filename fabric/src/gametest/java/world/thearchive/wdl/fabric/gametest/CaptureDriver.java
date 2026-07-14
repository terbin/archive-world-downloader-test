package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.ServiceLoader;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import world.thearchive.wdl.Wdl;
import world.thearchive.wdl.adapter.LiveCaptureSession;
import world.thearchive.wdl.adapter.VersionAdapter;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.CaptureController;
import world.thearchive.wdl.core.CaptureState;
import world.thearchive.wdl.core.CapturedContainers;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.fabric.FabricPlatformBridge;
import world.thearchive.wdl.platform.PlatformBridge;

/**
 * Drives a real capture lifecycle from a client game test the way the production client tick does: start a
 * {@link LiveCaptureSession} on its own {@link CaptureController}, pump the controller each client tick while
 * recording, stop, then poll the asynchronous save to completion. It goes through the real capture SPI (the
 * same {@code LiveCaptureSession} the keybind path builds), so what runs here is the production capture loop
 * reading the live {@code ClientLevel} and the inbound entity tee, not a direct call into the encoder.
 *
 * <p>It passes the production activation gate rather than skipping it: {@link #start} asserts {@code
 * bridge.isInMultiplayer()}, the {@code !isLocalServer()} entry condition {@code Wdl.startDownload} guards on,
 * holds before recording begins, so the suite exercises the path the mod actually runs rather than just the
 * capture engine. That gate holds on the dedicated-server connection the fixture provides; on a singleplayer
 * integrated server's memory connection it would not, turning the run red instead of silently passing. The
 * residual divergence from {@code Wdl.startDownload} is a documented, mechanical boundary, not a skipped
 * gate: the driver runs the session on its own {@link CaptureController} with an explicit {@link
 * DownloadTarget}, so a test starts, stops, and awaits the save deterministically, where production uses a
 * static singleton controller and server-name folder resolution (adding a shipped-jar stop entry point for
 * the test is out of scope).
 *
 * <p>It is a handle, not a one-shot, so a test can record, perform a server action mid-capture (such as
 * spawning an entity so the inbound packet tee, not the loaded-chunk prime, captures it), record more, then
 * stop. {@link #capture} is the one-shot convenience for the simple record-then-save case.
 */
@SuppressWarnings("UnstableApiUsage")
final class CaptureDriver {
    /** Client ticks to wait for the background writer to finish after stop before declaring the save stuck. */
    private static final int SAVE_TIMEOUT_TICKS = 200;

    private final ClientGameTestContext context;
    private final CaptureController controller;
    private final DownloadTarget target;
    private final WdlConfig config;

    private CaptureDriver(ClientGameTestContext context, CaptureController controller, DownloadTarget target,
            WdlConfig config) {
        this.context = context;
        this.controller = controller;
        this.target = target;
        this.config = config;
    }

    /** Begin recording {@code target} from the connected world; pump it with {@link #tick} and end with stop. */
    static CaptureDriver start(ClientGameTestContext context, DownloadTarget target, WdlConfig config) {
        // XaeroPlus is off the gametest classpath (it hard-depends on Xaero's maps, whose startup modal blocks a
        // headless run), so the overlay is inert here unless a test explicitly arms it.
        return start(context, target, config, false);
    }

    /**
     * As {@link #start(ClientGameTestContext, DownloadTarget, WdlConfig)}, forcing {@code overlayActive} so a test
     * can exercise the XaeroPlus overlay resume seed even though XaeroPlus is off the gametest classpath.
     */
    static CaptureDriver start(ClientGameTestContext context, DownloadTarget target, WdlConfig config,
            boolean overlayActive) {
        CaptureController controller = new CaptureController();
        PlatformBridge bridge = new FabricPlatformBridge();
        context.runOnClient(client -> {
            Check.that(bridge.isInMultiplayer(), "activation gate failed: the fixture is not a real multiplayer "
                    + "connection (isLocalServer must be false for the production !isLocalServer() gate to hold)");
            VersionAdapter adapter = ServiceLoader.load(VersionAdapter.class, Wdl.class.getClassLoader())
                    .findFirst().orElseThrow();
            controller.start(() -> new LiveCaptureSession(adapter, bridge, config, client.level, target,
                    controller.savedChunks(), overlayActive, BobbyChunkFilter.resolve(bridge)));
        });
        return new CaptureDriver(context, controller, target, config);
    }

    /**
     * Evaluate {@code query} against the live captured-set on the client thread, for asserting the
     * content-gate while still recording. The query runs on the client thread because the published view
     * wraps the session's live sets, which only that thread may read; call it before
     * {@link #stopAndAwaitSave}, since the controller returns the empty set once idle.
     */
    boolean isCaptured(Predicate<CapturedContainers> query) {
        return context.computeOnClient(client -> query.test(controller.capturedContainers()));
    }

    /**
     * The saved-chunk overlay snapshot for the driven capture's controller, mirroring the gate {@code
     * Wdl.overlaySavedChunks} applies in production: the raw index when {@code renderXaeroPlusOverlay} is on,
     * an empty set when it is off, read live from this run's config. Read off the client thread on purpose: the
     * index is thread-safe, mirroring XaeroPlus's async draw-thread read.
     */
    long[] overlaySavedChunks(String dimensionId) {
        if (!config.renderXaeroPlusOverlay()) {
            return new long[0];
        }
        return controller.savedChunks().snapshot(dimensionId);
    }

    /**
     * The raw saved-chunk index snapshot, bypassing the {@code renderXaeroPlusOverlay} gate that {@link
     * #overlaySavedChunks} applies, so a test can assert the index actually filled during capture independently
     * of the overlay read (proving the gate hides a populated index, not a trivially empty one).
     */
    long[] rawSavedChunks(String dimensionId) {
        return controller.savedChunks().snapshot(dimensionId);
    }

    /** Advance {@code ticks} client ticks, pumping the controller each one as the production tick hook does. */
    CaptureDriver tick(int ticks) {
        for (int tick = 0; tick < ticks; tick++) {
            context.runOnClient(client -> controller.tick());
            context.waitTick();
        }
        return this;
    }

    /** Stop recording and pump until the background writer reports done; returns the save root on disk. */
    Path stopAndAwaitSave() {
        context.runOnClient(client -> controller.stop());
        boolean saved = false;
        for (int tick = 0; tick < SAVE_TIMEOUT_TICKS && !saved; tick++) {
            saved = context.computeOnClient(client -> {
                controller.tick();
                return controller.state() == CaptureState.IDLE;
            });
            if (!saved) {
                context.waitTick();
            }
        }
        if (!saved) {
            throw new AssertionError("capture '" + target.folderName() + "' did not finish saving within "
                    + SAVE_TIMEOUT_TICKS + " ticks");
        }
        return context.computeOnClient(client -> client.getLevelSource().getBaseDir().resolve(target.folderName()));
    }

    /** One-shot: record {@code captureTicks} then save. The simple record-then-save case (no mid-capture action). */
    static Path capture(ClientGameTestContext context, DownloadTarget target, WdlConfig config, int captureTicks) {
        return start(context, target, config).tick(captureTicks).stopAndAwaitSave();
    }
}
