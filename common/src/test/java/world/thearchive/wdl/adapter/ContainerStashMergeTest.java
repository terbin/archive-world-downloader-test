package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.blockEntity;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.chunkTagWith;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.findByPos;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.TagValueInput;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * The automated guard for the save-time container injection: {@link ContainerMerge#mergeChunkStash}
 * locates a stashed container's block entity inside the captured chunk tag by {@code BlockPos} (matching
 * the {@code "block_entities"} list's {@code x/y/z}) and sets its {@code "Items"}, touching no other block
 * entity, then drains the merged entry as the chunk is flushed. This is the part that must never mis-target
 * (writing the wrong block's items corrupts the archive), so it is proven headless with hand-built chunk
 * tags (no live client, no {@code Level}).
 */
class ContainerStashMergeTest {
    private static RegistryAccess registries;
    private final ContainerSink sink = new ContainerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        registries = TestRegistries.frozen();
    }

    private CompoundTag holderWith(int slot, ItemStack stack) {
        NonNullList<ItemStack> items = NonNullList.withSize(27, ItemStack.EMPTY);
        items.set(slot, stack);
        return sink.captureItems(items, registries);
    }

    @Test
    void mergeChunkStashFillsTheMatchingBlockEntityAndDrainsOnlyThatChunksEntries() {
        BlockPos chestPos = new BlockPos(10, 70, 20);
        CompoundTag chunkTag = chunkTagWith(
                blockEntity("minecraft:chest", 10, 70, 20),
                blockEntity("minecraft:furnace", 11, 70, 20)); // a neighbour BE that must stay untouched

        Map<BlockPos, CompoundTag> stash = new LinkedHashMap<>();
        stash.put(chestPos, holderWith(2, new ItemStack(Items.EMERALD, 7)));
        BlockPos elsewhere = new BlockPos(100, 70, 200); // a container in a different chunk, not being flushed
        stash.put(elsewhere, holderWith(0, new ItemStack(Items.DIAMOND, 1)));

        int merged = ContainerMerge.mergeChunkStash(sink, chunkTag, new ChunkPos(chestPos), stash).merged();

        assertEquals(1, merged, "only the flushed chunk's container merges");
        assertFalse(stash.containsKey(chestPos), "the flushed chunk's stash entry is drained as the tag leaves memory");
        assertTrue(stash.containsKey(elsewhere), "another chunk's stash entry is left until its own flush");

        ListTag blockEntities = chunkTag.getListOrEmpty("block_entities");
        NonNullList<ItemStack> back = NonNullList.withSize(27, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(
                TagValueInput.create(ProblemReporter.DISCARDING, registries, findByPos(blockEntities, 10, 70, 20)),
                back);
        assertEquals(Items.EMERALD, back.get(2).getItem(), "the chest gains exactly the captured stack");
        assertEquals(7, back.get(2).getCount());
        assertFalse(findByPos(blockEntities, 11, 70, 20).contains("Items"), "the neighbour block entity is untouched");
    }

    @Test
    void mergeChunkStashDrainsButDoesNotMergeWhenNoBlockEntityAtThePos() {
        BlockPos pos = new BlockPos(1, 64, 1);
        CompoundTag chunkTag = chunkTagWith(blockEntity("minecraft:chest", 2, 64, 1)); // a chest, but elsewhere

        Map<BlockPos, CompoundTag> stash = new LinkedHashMap<>();
        stash.put(pos, holderWith(0, new ItemStack(Items.DIAMOND, 1)));

        int merged = ContainerMerge.mergeChunkStash(sink, chunkTag, new ChunkPos(pos), stash).merged();

        assertEquals(0, merged, "no captured block entity at the stashed pos -> nothing merges");
        assertFalse(stash.containsKey(pos),
                "the entry is still drained: the chunk is leaving memory, so it cannot wait");
        assertFalse(findByPos(chunkTag.getListOrEmpty("block_entities"), 2, 64, 1).contains("Items"),
                "the unrelated chest is left alone");
    }

    @Test
    void mergeChunkStashCountsThrowingMergeAsFailedButStillDrains() {
        // A band merge that throws must be isolated: the block's items are lost, the entry is still drained (its
        // chunk is leaving memory, so it cannot wait for a retry), and the loss is counted so the caller reports a
        // partial save honestly instead of a clean one.
        ContainerSink throwingSink = new ContainerSink() {
            @Override
            public CompoundTag captureItems(NonNullList<ItemStack> items, RegistryAccess registries) {
                throw new AssertionError("the failure path never serializes items");
            }

            @Override
            public CompoundTag merge(CompoundTag blockEntityTag, CompoundTag capturedItemsHolder) {
                throw new IllegalStateException("a band merge blew up");
            }
        };
        BlockPos chestPos = new BlockPos(10, 70, 20);
        CompoundTag chunkTag = chunkTagWith(blockEntity("minecraft:chest", 10, 70, 20));
        Map<BlockPos, CompoundTag> stash = new LinkedHashMap<>();
        stash.put(chestPos, new CompoundTag()); // an empty holder makes no type claim, so the merge is reached

        MergeTally tally = ContainerMerge.mergeChunkStash(throwingSink, chunkTag, new ChunkPos(chestPos), stash);

        assertEquals(0, tally.merged(), "a throwing merge folds in nothing");
        assertEquals(1, tally.failed(), "and the loss is counted for the honest partial-save report");
        assertFalse(stash.containsKey(chestPos), "the entry is still drained: its chunk is leaving memory");
    }
}
