package world.thearchive.wdl.fabric.gametest;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/**
 * Paints a created map with content so a captured map proves the live loop carried the colour bytes to disk, not
 * merely the 128x128 array shape, and is visually verifiable when the save is opened: a blank map (all zeroes)
 * and a corrupt one read alike, but a few distinct bands do not. The bands use the oldest basic colour values
 * (band-stable since early versions, though the {@code MapColor} and {@code MapId} API itself floors at 1.20.5),
 * and the readback ({@link CaptureReadback#distinctNonZeroColors}) counts distinct colours rather than pinning
 * palette bytes, which change between versions. Field-level pixel fidelity stays the
 * unit suite's ({@code MapArchiveTest}, {@code MapSinkRoundTripTest}).
 */
final class MapFixture {
    /** Four basic colours present on every band (green, red, blue, white), painted as horizontal bands. */
    private static final MapColor[] BANDS = { MapColor.GRASS, MapColor.FIRE, MapColor.WATER, MapColor.SNOW };

    private MapFixture() {}

    /** Fill {@code mapId}'s image with horizontal colour bands; the map must already carry saved data. */
    static void paintBands(ServerLevel level, MapId mapId) {
        MapItemSavedData data = level.getMapData(mapId);
        if (data == null) {
            throw new AssertionError("map " + mapId + " has no saved data to paint");
        }
        for (int z = 0; z < 128; z++) {
            byte color = BANDS[z * BANDS.length / 128].getPackedId(MapColor.Brightness.NORMAL);
            for (int x = 0; x < 128; x++) {
                data.setColor(x, z, color);
            }
        }
    }
}
