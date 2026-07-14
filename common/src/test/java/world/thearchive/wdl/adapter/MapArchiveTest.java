package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static world.thearchive.wdl.testsupport.MapHolderFixtures.holderReferencing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
import world.thearchive.wdl.core.MapManifest;
import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * The headless guard for the on-sight map archive: the live remap table ({@link MapManifest} plus the
 * memoized session-to-archive resolution and the data accumulator). The renumbering-server idempotency gate
 * (the design's correctness anchor) is driven entirely here with an injected image resolver, so neither a
 * live {@code Level} nor the {@code getMapData} resolution is needed.
 */
class MapArchiveTest {
    private static RegistryAccess registries;
    private final ContainerSink sink = new ContainerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        registries = TestRegistries.frozen();
    }

    /** A synthetic serialized inner map data tag: the three hashed fields plus a deliberately-ignored locked. */
    private static CompoundTag mapData(int colourFill, int scale, String dimension, boolean locked) {
        byte[] colors = new byte[16384];
        java.util.Arrays.fill(colors, (byte) colourFill);
        CompoundTag data = new CompoundTag();
        data.put("colors", new ByteArrayTag(colors));
        data.putByte("scale", (byte) scale);
        data.putString("dimension", dimension);
        data.putBoolean("locked", locked);
        return data;
    }

    private static CompoundTag picture(int colourFill) {
        return mapData(colourFill, 0, "minecraft:overworld", true);
    }

    private static Set<Integer> collect(CompoundTag holder) {
        Set<Integer> ids = new LinkedHashSet<>();
        MapIdCollector.collectFromItemList(holder, "Items", ids);
        return ids;
    }

    private static void writeDataFiles(Path dataDirectory, MapArchive archive) {
        archive.dataFiles().forEach((key, tag) -> {
            try {
                MapDataWriter.write(dataDirectory, key, tag);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Test
    void hashIgnoresLockedAndCentresButTracksColoursScaleDimension() {
        String base = MapArchive.hashOf(mapData(7, 1, "minecraft:overworld", true));
        assertEquals(base, MapArchive.hashOf(mapData(7, 1, "minecraft:overworld", false)),
                "a lock-state flip resolves to the same id");
        assertNotEquals(base, MapArchive.hashOf(mapData(8, 1, "minecraft:overworld", true)), "colours matter");
        assertNotEquals(base, MapArchive.hashOf(mapData(7, 2, "minecraft:overworld", true)), "scale matters");
        assertNotEquals(base, MapArchive.hashOf(mapData(7, 1, "minecraft:the_nether", true)), "dimension matters");
    }

    @Test
    void anImagedMapDedupsByContentAndSerializesOnce() {
        MapArchive archive = new MapArchive(MapManifest.empty(), id -> picture(1));
        int first = archive.archiveIdFor(100);
        int again = archive.archiveIdFor(200); // a different session id, same picture content
        assertEquals(first, again, "identical content dedups to one archive id");
        assertEquals(1, archive.dataFiles().size() - 1, "one map data file plus idcounts");
    }

    @Test
    void anImagelessMapTakesFreshIdAndWritesNoData() {
        MapArchive archive = new MapArchive(MapManifest.empty(), id -> null);
        int imageless = archive.archiveIdFor(500);
        assertEquals(0, imageless);
        Map<String, Tag> files = archive.dataFiles();
        assertTrue(files.containsKey("idcounts"), "idcounts still floors above the imageless id");
        assertEquals(1, files.size(), "no map_<id> data file for an imageless map");
    }

    @Test
    void aLaterImagedSourceUpgradesAnEarlierImagelessResolution() {
        // The map is first seen imageless (in a chest, no colours), then carried so colours arrive.
        boolean[] hasColours = { false };
        MapArchive archive = new MapArchive(MapManifest.empty(), id -> hasColours[0] ? picture(3) : null);
        int imageless = archive.archiveIdFor(42);
        hasColours[0] = true;
        int imaged = archive.archiveIdFor(42);
        assertNotEquals(imageless, imaged, "the carried copy resolves to a real, imaged archive id");
        assertEquals(imaged, archive.archiveIdFor(42), "imaged is then sticky");
    }

    @Test
    void remapRewritesHolderItemsToArchiveIds() {
        MapArchive archive = new MapArchive(MapManifest.empty(), id -> id == 1988 ? picture(1) : picture(2));
        CompoundTag holder = holderReferencing(sink, registries, 1988, 1993);

        archive.remap(holder, "Items");

        assertEquals(Set.of(archive.archiveIdFor(1988), archive.archiveIdFor(1993)), collect(holder));
    }

    @Test
    void renumberingServerResumeReResolvesToTheSameArchiveIds(@TempDir Path directory) throws IOException {
        CompoundTag pictureP = picture(1);
        CompoundTag pictureQ = picture(2);
        Path manifestA = directory.resolve("a").resolve("wdl").resolve("map-ids");
        Path dataA = directory.resolve("a").resolve("data");
        Path manifestB = directory.resolve("b").resolve("wdl").resolve("map-ids");
        Path dataB = directory.resolve("b").resolve("data");

        // Session A: pictures P and Q under one server's session ids 1988, 1993.
        MapArchive archiveA = new MapArchive(MapManifest.empty(),
                id -> id == 1988 ? pictureP : id == 1993 ? pictureQ : null);
        CompoundTag holderA = holderReferencing(sink, registries, 1988, 1993);
        archiveA.remap(holderA, "Items");
        writeDataFiles(dataA, archiveA);
        archiveA.manifest().save(manifestA);
        int idOfP = archiveA.archiveIdFor(1988);
        int idOfQ = archiveA.archiveIdFor(1993);

        // Session B: resume, seeded from A's manifest; the same pictures, session ids reshuffled to 0, 1.
        MapManifest resumed = MapManifest.load(manifestA, dataA);
        MapArchive archiveB = new MapArchive(resumed, id -> id == 0 ? pictureQ : id == 1 ? pictureP : null);
        CompoundTag holderB = holderReferencing(sink, registries, 0, 1);
        archiveB.remap(holderB, "Items");
        writeDataFiles(dataB, archiveB);
        archiveB.manifest().save(manifestB);

        assertEquals(idOfP, archiveB.archiveIdFor(1), "B's id 1 is picture P, re-resolved to A's archive id");
        assertEquals(idOfQ, archiveB.archiveIdFor(0), "B's id 0 is picture Q, re-resolved to A's archive id");
        assertArrayEquals(Files.readAllBytes(dataA.resolve("map_" + idOfP + ".dat")),
                Files.readAllBytes(dataB.resolve("map_" + idOfP + ".dat")), "picture P data byte-identical");
        assertArrayEquals(Files.readAllBytes(dataA.resolve("map_" + idOfQ + ".dat")),
                Files.readAllBytes(dataB.resolve("map_" + idOfQ + ".dat")), "picture Q data byte-identical");
        assertArrayEquals(Files.readAllBytes(manifestA), Files.readAllBytes(manifestB),
                "the manifest grows the id space by zero across the resume");
        assertEquals(Set.of(idOfP, idOfQ), collect(holderB), "B's remapped items carry A's archive ids");
    }

    @Test
    void offModeKeepsOriginalIdsAndSkipsDedup() {
        MapArchive archive = new MapArchive(MapManifest.empty(), id -> picture(1), false, -1);
        assertEquals(700, archive.archiveIdFor(700), "off-mode returns the original id unchanged");
        assertEquals(900, archive.archiveIdFor(900), "a second identical picture keeps its own original id");
        Map<String, Tag> files = archive.dataFiles();
        assertTrue(files.containsKey("map_700"), "data keyed by the original id");
        assertTrue(files.containsKey("map_900"), "no content dedup in off-mode: both ids get a file");
        assertEquals(MapDataWriter.serializeIdCounts(900), files.get("idcounts"),
                "idcounts floors at the highest referenced original id");
    }

    @Test
    void offModeImagelessKeepsIdWritesNoDataButRaisesIdcounts() {
        MapArchive archive = new MapArchive(MapManifest.empty(), id -> null, false, -1);
        assertEquals(900, archive.archiveIdFor(900), "an imageless map keeps its original id");
        Map<String, Tag> files = archive.dataFiles();
        assertFalse(files.containsKey("map_900"), "imageless writes no data file");
        assertEquals(MapDataWriter.serializeIdCounts(900), files.get("idcounts"),
                "the imageless id still raises the floor so it is never reused");
    }

    @Test
    void offModeFloorSeedsIdcountsAbovePriorSessionsHigherId() {
        MapArchive archive = new MapArchive(MapManifest.empty(), id -> picture(1), false, 50);
        archive.archiveIdFor(5); // a low imaged id this session
        assertEquals(MapDataWriter.serializeIdCounts(50), archive.dataFiles().get("idcounts"),
                "the seeded floor keeps idcounts above a prior session's higher id");
    }
}
