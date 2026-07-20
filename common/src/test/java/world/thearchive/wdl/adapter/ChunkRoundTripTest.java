package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.ChunkCodecImpl;
import world.thearchive.wdl.testsupport.RegionRoundTrip;
import world.thearchive.wdl.testsupport.SyntheticChunks;
import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * The automated guard for chunk capture: the mod's {@link ChunkCodec#encode(ChunkSnapshotSource, RegistryAccess)}
 * slice, written through vanilla's real region pipeline and read back, is self-consistent. Sections
 * decode via {@code SerializableChunkData.parse}, {@code OCEAN_FLOOR} is dropped, and {@code isLightOn}
 * tracks the captured light flag (not a hardcoded {@code true}). Full game-load validity is not
 * exercised headless.
 */
class ChunkRoundTripTest {
    private final ChunkCodec codec = new ChunkCodecImpl();

    @Test
    void chunkRoundTripsSelfConsistently(@TempDir Path directory) {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        LevelHeightAccessor heightAccessor = SyntheticChunks.heightAccessor();

        CompoundTag tag = codec.encode(SyntheticChunks.full(registries, true), registries, false);
        CompoundTag back = RegionRoundTrip.writeThenRead(directory, new ChunkPos(0, 0), tag);

        // write() stamps DataVersion, and it survives the on-disk region round-trip.
        assertTrue(tag.getIntOr("DataVersion", -1) > 0, "codec must stamp a DataVersion");
        assertEquals(tag.getIntOr("DataVersion", -1), back.getIntOr("DataVersion", -2));

        // OCEAN_FLOOR (LIVE_WORLD, never sent to a client) is omitted so vanilla read() re-primes it;
        // the three CLIENT-usage heightmaps are kept. (Re-prime itself is ServerLevel-only, not exercised
        // headless; this asserts the omission.)
        CompoundTag heightmaps = back.getCompoundOrEmpty("Heightmaps");
        assertFalse(heightmaps.contains("OCEAN_FLOOR"), "OCEAN_FLOOR must be dropped from the written tag");
        assertTrue(heightmaps.contains("WORLD_SURFACE"), "client-sent heightmaps must be kept");

        // The serverless parse proves codec self-consistency (block-state/biome containers decode).
        SerializableChunkData parsed = SerializableChunkData.parse(heightAccessor,
                PalettedContainerFactory.create(registries),
                back);
        assertNotNull(parsed, "parse() must accept the round-tripped tag");
    }

    @Test
    void isLightOnTracksCapturedLightNotHardcoded() {
        RegistryAccess.Frozen registries = TestRegistries.frozen();

        CompoundTag lit = codec.encode(SyntheticChunks.full(registries, true), registries, false);
        CompoundTag dark = codec.encode(SyntheticChunks.full(registries, false), registries, false);

        assertTrue(lit.getBooleanOr("isLightOn", false), "lightCorrect chunk -> isLightOn=true");
        assertFalse(dark.getBooleanOr("isLightOn", false), "non-lightCorrect chunk -> isLightOn omitted");
    }
}
