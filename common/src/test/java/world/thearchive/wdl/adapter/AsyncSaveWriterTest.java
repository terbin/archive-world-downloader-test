package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.blockEntity;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.findByPosOrNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.minecraft.world.level.storage.TagValueInput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.ChunkCodecImpl;
import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
import world.thearchive.wdl.adapter.impl.LecternSinkImpl;
import world.thearchive.wdl.core.SaveProgress;
import world.thearchive.wdl.core.SaveStage;
import world.thearchive.wdl.testsupport.SyntheticChunks;
import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * The off-main-thread save writer drained against a real {@link SimpleRegionStorage}: chunk encode-and-fold
 * thunks submitted from the (test) main thread are resolved on the writer's own thread, the finalizer (the
 * level.dat stand-in) runs there too, and the completion future reports the per-target tallies. This is the
 * headless half of the no-render-freeze contract; the live freeze itself is not exercised headless.
 */
class AsyncSaveWriterTest {
    private final ChunkCodec codec = new ChunkCodecImpl();

    private static SimpleRegionStorage storage(Path directory, String type) {
        return new SimpleRegionStorage(new RegionStorageInfo("wdl", Level.OVERWORLD, type), directory,
                DataFixers.getDataFixer(), false,
                "entities".equals(type) ? DataFixTypes.ENTITY_CHUNK : DataFixTypes.CHUNK);
    }

    @Test
    void drainsSubmittedChunksOnTheWriterThreadAndReportsTallies(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));
        AtomicBoolean finalized = new AtomicBoolean(false);

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {},                  // preflight: the resume backup
                (chunksFailed, entityChunksFailed) -> finalized.set(true), // the level.dat write stand-in
                () -> null,                  // outputs: export + size
                () -> {}, new SaveProgress());                 // the LevelStorageAccess close stand-in

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        writer.submitChunk(Level.OVERWORLD, new ChunkPos(31, 31),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain succeeded");
        assertEquals(2, result.chunksWritten());
        assertEquals(0, result.chunksFailed());
        assertEquals(0, result.entityChunksWritten());
        assertTrue(finalized.get(), "the finalizer (level.dat) ran on the writer thread after the drain");

        try (SimpleRegionStorage in = storage(region, "chunk")) {
            assertTrue(in.read(new ChunkPos(0, 0)).join().isPresent(), "submitted chunk reached disk");
            assertTrue(in.read(new ChunkPos(31, 31)).join().isPresent(), "submitted chunk reached disk");
        }
    }

    @Test
    void reportsTheChunkDrainPhaseToTheProgressSink(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));
        SaveProgress progress = new SaveProgress();

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {},
                (chunksFailed, entityChunksFailed) -> {},
                () -> null,
                () -> {},
                progress);

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        writer.submitChunk(Level.OVERWORLD, new ChunkPos(31, 31),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        writer.finish().get(30, TimeUnit.SECONDS);

        assertEquals(SaveStage.WRITING_CHUNKS, progress.stage(), "the drain reports the chunks phase");
        assertEquals(1.0f, progress.fraction(), 1.0e-6f, "every submitted task drained, so the phase reads complete");
    }

    @Test
    void drainsChunksAndEntitiesToSeparateStoragesTalliedApart(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));
        Path entities = Files.createDirectories(save.resolve("entities"));

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> storage(entities, "entities"),
                () -> {},
                (chunksFailed, entityChunksFailed) -> {},
                () -> null,
                () -> {}, new SaveProgress());

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(2, 2),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        CompoundTag entityChunk = new CompoundTag();
        entityChunk.putInt("DataVersion", 1);
        writer.submitEntity(Level.OVERWORLD, new ChunkPos(2, 2), entityChunk);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed());
        assertEquals(1, result.chunksWritten(), "the terrain chunk went to region/");
        assertEquals(1, result.entityChunksWritten(), "the entity chunk went to entities/");

        try (SimpleRegionStorage in = storage(entities, "entities")) {
            assertTrue(in.read(new ChunkPos(2, 2)).join().isPresent(), "the entity chunk reached entities/");
        }
    }

    @Test
    void routesEachDimensionToItsOwnStorage(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path overworldRegion = Files.createDirectories(save.resolve("region"));
        Path netherRegion = Files.createDirectories(save.resolve("DIM-1").resolve("region"));

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(dimension == Level.NETHER ? netherRegion : overworldRegion, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {},
                (chunksFailed, entityChunksFailed) -> {},
                () -> null,
                () -> {}, new SaveProgress());

        // The same chunk position in two dimensions: with a single storage these would collide; the writer
        // opens a storage per dimension on demand so each lands in its own folder.
        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        writer.submitChunk(Level.NETHER, new ChunkPos(0, 0),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed());
        assertEquals(2, result.chunksWritten(), "both dimensions' same-position chunks were written");
        try (SimpleRegionStorage in = storage(overworldRegion, "chunk")) {
            assertTrue(in.read(new ChunkPos(0, 0)).join().isPresent(), "the overworld chunk reached region/");
        }
        try (SimpleRegionStorage in = storage(netherRegion, "chunk")) {
            assertTrue(in.read(new ChunkPos(0, 0)).join().isPresent(), "the nether chunk reached DIM-1/region/");
        }
    }

    @Test
    void offThreadChunkEncodeIsByteIdenticalToOnThreadEncode(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path overworldRegion = Files.createDirectories(save.resolve("region"));
        Path netherRegion = Files.createDirectories(save.resolve("DIM-1").resolve("region"));

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(dimension == Level.NETHER ? netherRegion : overworldRegion, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {},
                (chunksFailed, entityChunksFailed) -> {},
                () -> null,
                () -> {}, new SaveProgress());

        // The same snapshot encoded two ways through the same region pipeline: the thunk resolved on the
        // writer thread and a direct on-thread encode. The disk results must be identical.
        ChunkSnapshotSource snapshot = SyntheticChunks.full(registries, true);
        CompoundTag onThread = codec.encode(snapshot, registries, false);
        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0), () -> codec.encode(snapshot, registries, false));
        writer.submitChunk(Level.NETHER, new ChunkPos(0, 0), () -> onThread);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed());
        CompoundTag offThreadOnDisk;
        CompoundTag onThreadOnDisk;
        try (SimpleRegionStorage in = storage(overworldRegion, "chunk")) {
            offThreadOnDisk = in.read(new ChunkPos(0, 0)).join().orElseThrow();
        }
        try (SimpleRegionStorage in = storage(netherRegion, "chunk")) {
            onThreadOnDisk = in.read(new ChunkPos(0, 0)).join().orElseThrow();
        }
        assertEquals(onThreadOnDisk, offThreadOnDisk,
                "the writer-thread encode is byte-identical to the main-thread encode");
    }

    @Test
    void aThrowingEncodeThunkIsIsolatedToItsChunk(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));
        AtomicBoolean finalized = new AtomicBoolean(false);

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {},
                (chunksFailed, entityChunksFailed) -> finalized.set(true),
                () -> null,
                () -> {}, new SaveProgress());

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        writer.submitChunk(Level.OVERWORLD, new ChunkPos(1, 1), () -> {
            throw new RuntimeException("encode blew up for this one chunk");
        });
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "one chunk's encode throwing must not abort the whole save");
        assertEquals(1, result.chunksWritten(), "the good chunk still reached disk");
        assertEquals(1, result.chunksFailed(), "the throwing chunk is counted failed and skipped");
        assertTrue(result.chunksFailed() > 0 && !result.failed(),
                "a soft chunk loss with no hard error is a partial finish; the aggregate must not read it as clean");
        assertTrue(finalized.get(), "finish() still completed past the isolated failure");

        try (SimpleRegionStorage in = storage(region, "chunk")) {
            assertTrue(in.read(new ChunkPos(0, 0)).join().isPresent(), "the good chunk landed");
            assertFalse(in.read(new ChunkPos(1, 1)).join().isPresent(), "the throwing chunk wrote nothing");
        }
    }

    @Test
    void theWriterThreadFoldMergesContainerItemsIntoTheChunk(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));
        ContainerSink sink = new ContainerSinkImpl();

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {},
                (chunksFailed, entityChunksFailed) -> {},
                () -> null,
                () -> {}, new SaveProgress());

        // A captured chunk carrying an empty chest block entity, plus the open-time Items holder for that chest:
        // the fold runs inside the writer-thread thunk, on the freshly encoded tag.
        ChunkSnapshotSource snapshot = SyntheticChunks.fullWithBlockEntities(registries, true,
                List.of(blockEntity("minecraft:chest", 2, 64, 2)));
        NonNullList<ItemStack> items = NonNullList.withSize(27, ItemStack.EMPTY);
        items.set(0, new ItemStack(Items.DIAMOND, 5));
        Map<BlockPos, CompoundTag> holders = new LinkedHashMap<>();
        holders.put(new BlockPos(2, 64, 2), sink.captureItems(items, registries));

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0), () -> {
            CompoundTag tag = codec.encode(snapshot, registries, false);
            ContainerMerge.mergeChunkStash(sink, tag, new ChunkPos(0, 0), holders);
            return tag;
        });
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed());
        try (SimpleRegionStorage in = storage(region, "chunk")) {
            CompoundTag back = in.read(new ChunkPos(0, 0)).join().orElseThrow();
            CompoundTag chest = findByPosOrNull(back, 2, 64, 2);
            assertNotNull(chest, "the chest block entity is on disk");
            NonNullList<ItemStack> decoded = NonNullList.withSize(27, ItemStack.EMPTY);
            ContainerHelper.loadAllItems(TagValueInput.create(ProblemReporter.DISCARDING, registries, chest), decoded);
            assertEquals(Items.DIAMOND, decoded.get(0).getItem(), "the writer-thread fold merged the captured Items");
            assertEquals(5, decoded.get(0).getCount());
        }
    }

    @Test
    void theWriterThreadFoldMergesLecternBookIntoTheChunk(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));
        LecternSink sink = new LecternSinkImpl();

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {},
                (chunksFailed, entityChunksFailed) -> {},
                () -> null,
                () -> {}, new SaveProgress());

        ChunkSnapshotSource snapshot = SyntheticChunks.fullWithBlockEntities(registries, true,
                List.of(blockEntity("minecraft:lectern", 3, 64, 3)));
        Map<BlockPos, CompoundTag> holders = new LinkedHashMap<>();
        holders.put(new BlockPos(3, 64, 3), sink.captureBook(new ItemStack(Items.WRITABLE_BOOK), 4, registries));

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0), () -> {
            CompoundTag tag = codec.encode(snapshot, registries, false);
            ContainerMerge.mergeLecternChunkStash(sink, tag, new ChunkPos(0, 0), holders);
            return tag;
        });
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed());
        try (SimpleRegionStorage in = storage(region, "chunk")) {
            CompoundTag back = in.read(new ChunkPos(0, 0)).join().orElseThrow();
            CompoundTag lectern = findByPosOrNull(back, 3, 64, 3);
            assertNotNull(lectern, "the lectern block entity is on disk");
            assertTrue(lectern.getCompoundOrEmpty("Book").contains("id"), "the writer-thread fold merged the Book");
            assertEquals(4, lectern.getIntOr("Page", -1), "and its Page");
        }
    }

    @Test
    void preflightRunsBeforeAnyChunkReachesStorage(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));
        AtomicInteger order = new AtomicInteger();
        AtomicInteger preflightAt = new AtomicInteger(-1);
        AtomicInteger firstStorageOpenAt = new AtomicInteger(-1);

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> {
                    firstStorageOpenAt.set(order.getAndIncrement());
                    return storage(region, "chunk");
                },
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> preflightAt.set(order.getAndIncrement()), // preflight: the resume backup
                (chunksFailed, entityChunksFailed) -> {},                                        // finalizer: level.dat
                () -> null,                                        // outputs: export + size
                () -> {}, new SaveProgress());                                       // access close

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed());
        assertEquals(0, preflightAt.get(), "preflight runs first of all, before the drain opens any storage");
        assertTrue(preflightAt.get() < firstStorageOpenAt.get(),
                "the pre-merge backup runs before any chunk is written into the folder");
    }

    @Test
    void outputsRunAfterTheStoragesAndAccessAreClosed(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));
        AtomicInteger order = new AtomicInteger();
        AtomicInteger finalizerAt = new AtomicInteger(-1);
        AtomicInteger accessCloseAt = new AtomicInteger(-1);
        AtomicInteger outputsAt = new AtomicInteger(-1);

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {},                                          // preflight
                (chunksFailed, entityChunksFailed) -> finalizerAt.set(order.getAndIncrement()), // finalizer
                () -> {                                            // outputs: export + size
                    outputsAt.set(order.getAndIncrement());
                    return null;
                },
                () -> accessCloseAt.set(order.getAndIncrement()), new SaveProgress()); // access close

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed());
        assertTrue(finalizerAt.get() < accessCloseAt.get(), "the level.dat finalizer runs before the folder closes");
        assertTrue(accessCloseAt.get() < outputsAt.get(),
                "the export zip runs after the folder is fully written and closed");
    }

    @Test
    void reportsTheWrittenZipFileNameFromTheOutputsStep(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {},
                (chunksFailed, entityChunksFailed) -> {},
                () -> "world.zip", // outputs: the export reports the zip it wrote
                () -> {}, new SaveProgress());

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed());
        assertEquals("world.zip", result.zipFileName(),
                "the outputs step's written zip name rides the result to the completion surfaces");
    }

    @Test
    void aThrowingOutputsHookNeverFailsTheOpenableSave(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {},
                (chunksFailed, entityChunksFailed) -> {},
                () -> {
                    throw new RuntimeException("disk full while writing the export zip");
                },
                () -> {}, new SaveProgress());

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "a failed finalize-output (the zip) never fails the openable save");
        assertEquals(1, result.chunksWritten(), "the chunk still reached disk regardless of the zip outcome");
        assertNull(result.zipFileName(), "a throwing export reports no zip name");
    }

    @Test
    void aThrowingPreflightHookNeverAbortsTheDrain(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {
                    throw new RuntimeException("the resume backup blew up");
                },
                (chunksFailed, entityChunksFailed) -> {},
                () -> null,
                () -> {}, new SaveProgress());

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "a failed pre-merge backup never aborts the save");
        assertEquals(1, result.chunksWritten(), "the drain still ran past the failed preflight");
        try (SimpleRegionStorage in = storage(region, "chunk")) {
            assertTrue(in.read(new ChunkPos(0, 0)).join().isPresent(), "the chunk still reached disk");
        }
    }

    @Test
    void outputsDoNotRunWhenTheSaveFailed(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));
        AtomicBoolean outputsRan = new AtomicBoolean(false);

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {},
                (chunksFailed, entityChunksFailed) -> {
                    throw new RuntimeException("the level.dat write failed"); // the finalizer fails -> the save fails
                },
                () -> {
                    outputsRan.set(true); // the export + size must NOT run on a failed save
                    return null;
                },
                () -> {}, new SaveProgress());

        writer.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0),
                () -> codec.encode(SyntheticChunks.full(registries, true), registries, false));
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertTrue(result.failed(), "the finalizer failure aborts the save");
        assertFalse(outputsRan.get(), "a failed save is never zipped or sized (the export + size outputs are skipped)");
        assertNull(result.zipFileName(), "a failed save reports no zip name");
    }

    @Test
    void resumeScanReportsThePriorOnDiskChunkToTheObserver(@TempDir Path save) throws Exception {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Path region = Files.createDirectories(save.resolve("region"));
        ContainerSink sink = new ContainerSinkImpl();

        // Prior session: write a chunk carrying a filled chest to disk.
        AsyncSaveWriter first = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {}, (chunksFailed, entityChunksFailed) -> {}, () -> null, () -> {}, new SaveProgress());
        ChunkSnapshotSource snapshot = SyntheticChunks.fullWithBlockEntities(registries, true,
                List.of(blockEntity("minecraft:chest", 2, 64, 2)));
        NonNullList<ItemStack> items = NonNullList.withSize(27, ItemStack.EMPTY);
        items.set(0, new ItemStack(Items.DIAMOND, 5));
        Map<BlockPos, CompoundTag> holders = new LinkedHashMap<>();
        holders.put(new BlockPos(2, 64, 2), sink.captureItems(items, registries));
        first.submitChunk(Level.OVERWORLD, new ChunkPos(0, 0), () -> {
            CompoundTag tag = codec.encode(snapshot, registries, false);
            ContainerMerge.mergeChunkStash(sink, tag, new ChunkPos(0, 0), holders);
            return tag;
        });
        assertFalse(first.finish().get(30, TimeUnit.SECONDS).failed());

        // Resume: a read-only scan hands the prior on-disk chunk and its dimension to the observer, without writing.
        AtomicReference<ResourceKey<Level>> observedDimension = new AtomicReference<>();
        AtomicReference<CompoundTag> observed = new AtomicReference<>();
        AsyncSaveWriter second = new AsyncSaveWriter(
                dimension -> storage(region, "chunk"),
                dimension -> {
                    throw new AssertionError("no entities were submitted, so the entities storage must not open");
                },
                () -> {}, (chunksFailed, entityChunksFailed) -> {}, () -> null, () -> {}, new SaveProgress());
        second.observeResumeReads((dimension, onDisk) -> {
            observedDimension.set(dimension);
            observed.set(onDisk);
        });
        second.submitResumeScan(Level.OVERWORLD, new ChunkPos(0, 0));
        assertFalse(second.finish().get(30, TimeUnit.SECONDS).failed());

        assertEquals(Level.OVERWORLD, observedDimension.get(), "the scan reported the chunk's dimension");
        CompoundTag onDisk = observed.get();
        assertNotNull(onDisk, "the scan handed the prior on-disk chunk to the observer");
        CompoundTag chest = findByPosOrNull(onDisk, 2, 64, 2);
        assertNotNull(chest, "the observer saw the prior chest block entity");
        assertFalse(chest.getListOrEmpty("Items").isEmpty(), "the prior chest carries the captured Items");
    }

    @Test
    void resumeEntityScanReportsThePriorOnDiskEntityChunkToTheObserver(@TempDir Path save) throws Exception {
        TestRegistries.frozen();
        Path entities = Files.createDirectories(save.resolve("entities"));
        UUID cart = new UUID(0x1234L, 0x5678L);

        // Prior session: write an entity chunk carrying a filled chest minecart to the entities store.
        AsyncSaveWriter first = new AsyncSaveWriter(
                dimension -> {
                    throw new AssertionError("no chunks were submitted, so the region storage must not open");
                },
                dimension -> storage(entities, "entities"),
                () -> {}, (chunksFailed, entityChunksFailed) -> {}, () -> null, () -> {}, new SaveProgress());
        first.submitEntity(Level.OVERWORLD, new ChunkPos(0, 0), entityChunk(filledVehicle(cart)));
        assertFalse(first.finish().get(30, TimeUnit.SECONDS).failed());

        // Resume: a read-only scan hands the prior on-disk entity chunk and its dimension to the entity observer.
        AtomicReference<ResourceKey<Level>> observedDimension = new AtomicReference<>();
        AtomicReference<CompoundTag> observed = new AtomicReference<>();
        AsyncSaveWriter second = new AsyncSaveWriter(
                dimension -> {
                    throw new AssertionError("no chunks were submitted, so the region storage must not open");
                },
                dimension -> storage(entities, "entities"),
                () -> {}, (chunksFailed, entityChunksFailed) -> {}, () -> null, () -> {}, new SaveProgress());
        second.observeEntityResumeReads((dimension, onDisk) -> {
            observedDimension.set(dimension);
            observed.set(onDisk);
        });
        second.submitEntityResumeScan(Level.OVERWORLD, new ChunkPos(0, 0));
        assertFalse(second.finish().get(30, TimeUnit.SECONDS).failed());

        assertEquals(Level.OVERWORLD, observedDimension.get(), "the scan reported the entity chunk's dimension");
        CompoundTag onDisk = observed.get();
        assertNotNull(onDisk, "the scan handed the prior on-disk entity chunk to the observer");
        CompoundTag vehicle = onDisk.getListOrEmpty("Entities").getCompoundOrEmpty(0);
        assertNotNull(vehicle.get("UUID"), "the prior container entity kept its UUID");
        assertFalse(vehicle.getListOrEmpty("Items").isEmpty(), "the prior container entity carries the captured Items");
    }

    /**
     * The entity-borne sibling of the block orphan sweep: a container vehicle opened after its chunk flushed
     * is recovered by re-approach rather than by an on-disk sweep. To open a vehicle the player is adjacent, so
     * the server is tracking it, so a fresh AddEntity has re-accumulated it in the packet path (it left the
     * tracking view when its chunk left the keep-hot square, KEEP_HOT_MARGIN wider than the view), and its
     * chunk flushes a second time. That second write to an already-written entity chunk read-modifies the prior
     * on disk ({@link AsyncSaveWriter#submitEntity} routes through {@link RegionChunkWriter#writeMerging} with
     * {@link EntityMerge}), so the opened contents survive in either order. Pinned here, at the real writer and
     * storage, because a change of that route to a plain overwrite would silently drop the contents and no
     * {@link EntityMerge} unit test would catch it.
     */
    @Test
    void aSecondEntityWriteToTheSameChunkReadMergesRatherThanOverwrites(@TempDir Path save) throws Exception {
        TestRegistries.frozen();
        Path entities = Files.createDirectories(save.resolve("entities"));
        UUID openedAfterFlush = new UUID(0xA1L, 0xB2L); // flushed empty, then re-flushed with the opened contents
        UUID openedBeforeFlush = new UUID(0xC3L, 0xD4L); // flushed with contents, then re-flushed empty on a revisit

        AsyncSaveWriter writer = new AsyncSaveWriter(
                dimension -> {
                    throw new AssertionError("no chunks were submitted, so the region storage must not open");
                },
                dimension -> storage(entities, "entities"),
                () -> {}, (chunksFailed, entityChunksFailed) -> {}, () -> null, () -> {}, new SaveProgress());

        // The open-after-flush recovery: the vehicle first flushed empty (seen but not opened), then the return
        // approach re-accumulated it and the re-flush folded in the contents the player then opened.
        writer.submitEntity(Level.OVERWORLD, new ChunkPos(0, 0), entityChunk(emptyVehicle(openedAfterFlush)));
        writer.submitEntity(Level.OVERWORLD, new ChunkPos(0, 0), entityChunk(filledVehicle(openedAfterFlush)));

        // The revisit clobber the recovery must not cause: the vehicle first flushed with its opened contents,
        // then a revisit re-accumulated it empty (the packet path carries no container items) and re-flushed;
        // the empty re-write must read-merge the on-disk items, not wipe them.
        writer.submitEntity(Level.OVERWORLD, new ChunkPos(0, 1), entityChunk(filledVehicle(openedBeforeFlush)));
        writer.submitEntity(Level.OVERWORLD, new ChunkPos(0, 1), entityChunk(emptyVehicle(openedBeforeFlush)));

        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed());
        try (SimpleRegionStorage in = storage(entities, "entities")) {
            assertFalse(vehicleItems(in, new ChunkPos(0, 0), openedAfterFlush).isEmpty(),
                    "the re-flush folded the opened contents onto the on-disk vehicle (open-after-flush recovers)");
            assertFalse(vehicleItems(in, new ChunkPos(0, 1), openedBeforeFlush).isEmpty(),
                    "the empty re-flush read-merged the prior on-disk items rather than overwriting them");
        }
    }

    private static CompoundTag filledVehicle(UUID uuid) {
        CompoundTag vehicle = new CompoundTag();
        vehicle.putString("id", "minecraft:chest_minecart");
        vehicle.store("UUID", UUIDUtil.CODEC, uuid);
        ListTag items = new ListTag();
        CompoundTag item = new CompoundTag();
        item.putString("id", "minecraft:diamond");
        item.putInt("count", 1);
        items.add(item);
        vehicle.put("Items", items);
        return vehicle;
    }

    private static CompoundTag emptyVehicle(UUID uuid) {
        CompoundTag vehicle = new CompoundTag();
        vehicle.putString("id", "minecraft:chest_minecart");
        vehicle.store("UUID", UUIDUtil.CODEC, uuid);
        return vehicle;
    }

    private static ListTag vehicleItems(SimpleRegionStorage storage, ChunkPos pos, UUID uuid) {
        CompoundTag chunk = storage.read(pos).join().orElseThrow();
        ListTag list = chunk.getListOrEmpty("Entities");
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entity = list.getCompoundOrEmpty(i);
            if (uuid.equals(EntityMerge.readUuid(entity))) {
                return entity.getListOrEmpty("Items");
            }
        }
        throw new AssertionError("no entity " + uuid + " in " + pos);
    }

    private static CompoundTag entityChunk(CompoundTag... entities) {
        CompoundTag chunk = new CompoundTag();
        ListTag list = new ListTag();
        for (CompoundTag entity : entities) {
            list.add(entity);
        }
        chunk.put("Entities", list);
        return chunk;
    }
}
