package world.thearchive.wdl.compat.xaeroplus;

import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2LongMaps;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import world.thearchive.wdl.capture.CaptureController;
import world.thearchive.wdl.storage.cache.SessionCache;
import xaeroplus.Globals;
import xaeroplus.feature.render.DrawFeatureFactory;
import xaeroplus.util.ChunkUtils;

/**
 * The XaeroPlus side of the chunk-highlight integration. Package-private and
 * only loaded by {@link XaeroPlusIntegration#init()} after the loader-side
 * presence gate passes; never reference this class from anywhere that runs at
 * mod bootstrap without the gate.
 *
 * <p>The {@code DrawFeatureFactory.asyncChunkHighlights} wiring shape (registry
 * registration, async chunk supplier, color provider) is derived from rfresh2's
 * WorldDownloadX integration: {@code rfresh2/WorldDownloadX@1f9d25d} (LGPL-3.0).
 */
final class XaeroPlusBinding {
    private XaeroPlusBinding() {}

    static void register() {
        Globals.drawManager.registry().register(
            DrawFeatureFactory.asyncChunkHighlights(
                "Archive World Downloader",
                XaeroPlusBinding::supplyHighlights,
                XaeroPlusConfig::highlightColor
            )
        );
    }

    private static Long2LongMap supplyHighlights(
        int windowRegionX, int windowRegionZ, int windowRegionSize,
        ResourceKey<Level> dimension
    ) {
        if (!CaptureController.INSTANCE.isCapturing()) return Long2LongMaps.EMPTY_MAP;
        if (!ChunkUtils.getActualDimension().equals(dimension)) return Long2LongMaps.EMPTY_MAP;
        var saved = SessionCache.INSTANCE.savedChunksFor(dimension);
        if (saved.isEmpty()) return Long2LongMaps.EMPTY_MAP;
        var out = new Long2LongOpenHashMap(saved.size());
        for (LongIterator it = saved.iterator(); it.hasNext(); ) {
            out.put(it.nextLong(), 0L);
        }
        return out;
    }
}
