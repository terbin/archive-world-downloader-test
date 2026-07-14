package world.thearchive.wdl.fabric.gametest;

import java.util.Properties;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

/**
 * XaeroPlus overlay data axis (no XaeroPlus needed, this proves the wdl side): a real capture populates the
 * off-thread saved-chunk index under the LIVE client dimension id, and stop clears it. It also pins the
 * renderXaeroPlusOverlay toggle: a capture at the same spawn with the overlay off yields an empty highlight set
 * even while chunks are captured. The render integration itself is not exercised headless; this guards the
 * record-site write + facade + clear-on-stop + the overlay-enabled gate.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlXaeroOverlayIndexTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            CaptureDriver driver = CaptureDriver.start(context,
                    new DownloadTarget("wdl-overlay", "wdl-overlay", DownloadMode.NEW), WdlConfig.DEFAULTS);
            driver.tick(10); // load + capture the render-distance square (the player's own chunk is captured first)

            String dimension = context.computeOnClient(client -> client.level.dimension().identifier().toString());
            long playerChunk = context.computeOnClient(client -> client.player.chunkPosition().toLong());
            Check.that(ContainerDrive.contains(driver.overlaySavedChunks(dimension), playerChunk),
                    "overlay index lacks the player's chunk during capture (dimension=" + dimension + ")");

            driver.stopAndAwaitSave();
            Check.that(driver.overlaySavedChunks(dimension).length == 0,
                    "overlay index was not cleared after stop");

            // Overlay toggled off: the raw index still fills as chunks are captured (the write is un-gated), but
            // the overlay read returns empty. Asserting both in this one run isolates the renderXaeroPlusOverlay
            // gate, so a regression that instead gated the write path would fail here rather than pass vacuously.
            Properties overlayOff = new Properties();
            overlayOff.setProperty("renderXaeroPlusOverlay", "false");
            CaptureDriver offDriver = CaptureDriver.start(context,
                    new DownloadTarget("wdl-overlay-off", "wdl-overlay-off", DownloadMode.NEW),
                    WdlConfig.parse(overlayOff));
            offDriver.tick(10);
            Check.that(offDriver.rawSavedChunks(dimension).length > 0,
                    "overlay-off run captured no chunks, so the empty gated read below would prove nothing");
            Check.that(offDriver.overlaySavedChunks(dimension).length == 0,
                    "overlay toggled off must yield an empty highlight set while chunks are captured");
            offDriver.stopAndAwaitSave();
        }
    }
}
