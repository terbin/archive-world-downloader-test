package world.thearchive.wdl.compat.xaeroplus;

import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2LongMaps;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import xaeroplus.Globals;
import xaeroplus.feature.render.DrawFeatureFactory;
import xaeroplus.util.ChunkUtils;

import world.thearchive.wdl.Wdl;
import world.thearchive.wdl.core.CaptureState;

/**
 * Holds every {@code xaeroplus.*} reference for the overlay, reached only after
 * {@link XaeroPlusIntegration}'s present-check. Registers one single-colour async chunk-highlight feature: the
 * supplier hands XaeroPlus the saved chunk longs for the player's current dimension while a download records; the
 * colour supplier packs a fixed ~39% alpha onto the user's live marker hue.
 */
final class XaeroPlusBinding {
    // The feature id doubles as the label in XaeroPlus's Draw-Order screen (it draws the raw id), so it is the mod
    // display name, not a machine id. XaeroPlus validates ids with an unanchored find() over [a-zA-Z0-9_-]+ and
    // round-trips the internal space, so the space is fine.
    private static final String FEATURE_ID = "Archive World Downloader";
    // Fixed overlay alpha, 100/255 (~39%), packed onto the live hue's rgb() at draw.
    private static final int OVERLAY_ALPHA = 0x64000000;

    private XaeroPlusBinding() {}

    static void register() {
        Globals.drawManager.registry().register(
                DrawFeatureFactory.asyncChunkHighlights(FEATURE_ID, XaeroPlusBinding::supplyHighlights,
                        XaeroPlusBinding::color));
    }

    /** The live overlay colour: the user's current marker hue with the fixed overlay alpha. */
    private static int color() {
        return OVERLAY_ALPHA | Wdl.config().xaeroPlusHighlightColor().rgb();
    }

    /**
     * The saved chunk longs for the dimension XaeroPlus is drawing, or an empty map. Gated twice: only while a
     * download is RECORDING, and only for the player's current physical dimension (so overworld chunks vanish
     * while in the nether). The single-colour factory ignores the map values, so 0L is correct. Runs on
     * XaeroPlus's async draw thread; the snapshot is thread-safe, and because the index is cleared on stop a
     * stale RECORDING read simply sees an empty index.
     */
    private static Long2LongMap supplyHighlights(int regionX, int regionZ, int regionSize,
            ResourceKey<Level> dimension) {
        if (Wdl.state() != CaptureState.RECORDING) {
            return Long2LongMaps.EMPTY_MAP;
        }
        if (!ChunkUtils.getActualDimension().equals(dimension)) {
            return Long2LongMaps.EMPTY_MAP;
        }
        long[] saved = Wdl.overlaySavedChunks(dimension.identifier().toString());
        if (saved.length == 0) {
            return Long2LongMaps.EMPTY_MAP;
        }
        Long2LongOpenHashMap out = new Long2LongOpenHashMap(saved.length);
        for (long pos : saved) {
            out.put(pos, 0L);
        }
        return out;
    }
}
