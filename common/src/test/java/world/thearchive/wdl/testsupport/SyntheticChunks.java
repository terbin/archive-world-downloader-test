package world.thearchive.wdl.testsupport;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.levelgen.Heightmap;

import world.thearchive.wdl.adapter.ChunkSnapshotSource;

/**
 * Synthetic {@link ChunkSnapshotSource} fixtures for the headless codec round-trip.
 *
 * <p>These build real {@link LevelChunkSection}s (known blocks, PLAINS biomes) with no {@code Level}
 * (the very thing a headless {@code LevelChunk} cannot avoid), so the round-trip genuinely exercises
 * the mod's encode slice.
 */
public final class SyntheticChunks {
    /** A standard 1.21.x overworld column: -64..384, so {@code minSectionY == -4}. */
    public static final int MIN_Y = -64;
    public static final int HEIGHT = 384;
    public static final long GAME_TIME = 1234L;

    /** A recognisable WORLD_SURFACE payload so the round-trip can assert the kept heightmap survives. */
    public static final long WORLD_SURFACE_SENTINEL = 0x0102030405060708L;

    /** Packed long[] length of a 384-tall world's heightmap: 256 columns × 9 bits, 7 per long → ⌈256/7⌉ = 37. */
    private static final int HEIGHTMAP_LONGS = 37;

    private SyntheticChunks() {}

    /** The height accessor matching {@link #full}: feed this to {@code SerializableChunkData.parse}. */
    public static LevelHeightAccessor heightAccessor() {
        return LevelHeightAccessor.create(MIN_Y, HEIGHT);
    }

    /**
     * A FULL chunk at (0,0): a single stone block in the bottom section, the rest air, PLAINS biomes.
     * Its heightmap set deliberately includes {@code OCEAN_FLOOR} (Usage.LIVE_WORLD, never sent to a
     * client) alongside the three CLIENT-usage maps, so the codec is proven to drop the one the client
     * never receives. {@code lightCorrect} is caller-controlled so a test can prove {@code isLightOn}
     * tracks the flag rather than being hardcoded.
     */
    public static ChunkSnapshotSource full(RegistryAccess registries, boolean lightCorrect) {
        return fullWithBlockEntities(registries, lightCorrect, List.of());
    }

    /**
     * As {@link #full} but with the given block-entity NBT (saved form, each carrying its own
     * {@code id} + {@code x/y/z}). Models a chunk re-captured after a block entity is placed, edited, or
     * broken, so the codec round-trip can prove a re-encode reflects the current block-entity set.
     */
    public static ChunkSnapshotSource fullWithBlockEntities(RegistryAccess registries, boolean lightCorrect,
            List<CompoundTag> blockEntities) {
        PalettedContainerFactory factory = PalettedContainerFactory.create(registries);
        int minSectionY = heightAccessor().getMinSectionY();

        LevelChunkSection bottom = new LevelChunkSection(factory);
        bottom.setBlockState(0, 0, 0, Blocks.STONE.defaultBlockState());
        LevelChunkSection air = new LevelChunkSection(factory);

        List<SerializableChunkData.SectionData> sections = new ArrayList<>();
        sections.add(new SerializableChunkData.SectionData(minSectionY, bottom, null, null));
        sections.add(new SerializableChunkData.SectionData(minSectionY + 1, air, null, null));

        Map<Heightmap.Types, long[]> heightmaps = new EnumMap<>(Heightmap.Types.class);
        heightmaps.put(Heightmap.Types.OCEAN_FLOOR, new long[HEIGHTMAP_LONGS]);                 // must be dropped
        heightmaps.put(Heightmap.Types.WORLD_SURFACE, filled(WORLD_SURFACE_SENTINEL)); // must be kept
        heightmaps.put(Heightmap.Types.MOTION_BLOCKING, new long[HEIGHTMAP_LONGS]);
        heightmaps.put(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new long[HEIGHTMAP_LONGS]);

        return new Snapshot(
                new ChunkPos(0, 0), minSectionY, GAME_TIME, 0L, ChunkStatus.FULL,
                lightCorrect, heightmaps, sections, List.copyOf(blockEntities));
    }

    /**
     * A snapshot of {@code worldPos}'s chunk carrying {@code state} at {@code worldPos} (the rest air), for the
     * reconcile gate's block-state read: only the one section containing {@code worldPos} is built, its
     * {@code y()} set so the section lookup ({@code pos.getY() >> 4}) resolves it.
     */
    public static ChunkSnapshotSource withBlockAt(RegistryAccess registries, BlockPos worldPos, BlockState state) {
        PalettedContainerFactory factory = PalettedContainerFactory.create(registries);
        LevelChunkSection section = new LevelChunkSection(factory);
        section.setBlockState(worldPos.getX() & 15, worldPos.getY() & 15, worldPos.getZ() & 15, state);
        List<SerializableChunkData.SectionData> sections = List
                .of(new SerializableChunkData.SectionData(worldPos.getY() >> 4, section, null, null));
        return new Snapshot(
                new ChunkPos(worldPos), heightAccessor().getMinSectionY(), GAME_TIME, 0L, ChunkStatus.FULL,
                true, new EnumMap<>(Heightmap.Types.class), sections, List.of());
    }

    private static long[] filled(long value) {
        long[] data = new long[HEIGHTMAP_LONGS];
        Arrays.fill(data, value);
        return data;
    }

    private record Snapshot(
            ChunkPos chunkPos,
            int minSectionY,
            long gameTime,
            long inhabitedTime,
            ChunkStatus status,
            boolean lightCorrect,
            Map<Heightmap.Types, long[]> heightmaps,
            List<SerializableChunkData.SectionData> sections,
            List<CompoundTag> blockEntities) implements ChunkSnapshotSource {}
}
