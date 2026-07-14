package world.thearchive.wdl;

import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

import world.thearchive.wdl.core.WorldType;

/**
 * Pre-download dispatch for the client-side worldgen reconstruction: when the download screen opens, submit the
 * band's warm to a background worker so the first DEFAULT/FLAT download finds the registries already built
 * instead of decoding them on the render thread. The gate is {@link WorldType#needsWorldgenReconstruction()},
 * shared with the level-data build so the two cannot drift; dispatch is idempotent through the reconstruction's
 * own memo, so a repeated trigger just hits the cache.
 *
 * <p>Only the manual (screen-open) path warms. The screen opens while connected, so the reconstruction's
 * transitively-read item tags are bound. The auto-download path cannot be warmed pre-join: the reconstruction
 * needs those tags, which a client binds only on server join, and the auto-download itself fires at join, so
 * there is no pre-flush window in which a warm could complete.
 *
 * <p>This helper names no {@code net.minecraft} type, so it logs through java.util.logging to stay
 * Minecraft-free (the same reason core/ does); the loader's {@link CoreLogHandler} bridge forwards the
 * {@code world.thearchive.wdl} namespace to the Minecraft log, so the one failure line still reaches
 * latest.log, and the test can capture it with a plain java.util.logging Handler.
 */
final class WorldgenWarm {
    private static final Logger LOGGER = Logger.getLogger(WorldgenWarm.class.getName());

    private WorldgenWarm() {}

    /** Warm when the download screen opens, if the chosen generator needs worldgen. */
    static void dispatchForScreenOpen(WorldType worldType, Runnable warm, Executor worker) {
        if (worldType.needsWorldgenReconstruction()) {
            submit(warm, worker);
        }
    }

    private static void submit(Runnable warm, Executor worker) {
        worker.execute(() -> {
            try {
                warm.run();
            } catch (Throwable thrown) {
                // Never poison the download: a failed warm leaves the memo cold, so the render thread's own
                // reconstruction at first flush re-attempts and surfaces the real failure. Log once and return.
                LOGGER.log(Level.WARNING,
                        "worldgen registry warm failed; the download will reconstruct it on the render thread",
                        thrown);
            }
        });
    }
}
