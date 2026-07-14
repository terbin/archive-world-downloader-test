package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * The automated guard for the privacy lodestone scrub: {@link ItemLocationScrub} blanks the lodestone
 * target on every item in a serialized item list (the inventory or the ender items), reaching items
 * nested inside a shulker box (the {@code minecraft:container} component) and inside a bundle (the
 * {@code minecraft:bundle_contents} component), while leaving the compass a valid lodestone compass and
 * every non-lodestone item untouched. Real {@link ItemStack}s serialized via the production
 * {@link ContainerSink#captureItems} drive the round-trip, so neither a live menu nor a {@code Level} is
 * needed; the scrub key strings are pinned by the assertions (a wrong key leaves the target and fails).
 */
class ItemLocationScrubTest {
    private static RegistryAccess registries;
    private final ContainerSink sink = new ContainerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        registries = TestRegistries.frozen();
    }

    private static GlobalPos basePos() {
        return GlobalPos.of(Level.OVERWORLD, new BlockPos(128, 64, -512));
    }

    private static ItemStack lodestoneCompass() {
        ItemStack compass = new ItemStack(Items.COMPASS);
        compass.set(DataComponents.LODESTONE_TRACKER, new LodestoneTracker(Optional.of(basePos()), true));
        return compass;
    }

    private static ItemStack shulkerHoldingLodestone() {
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(lodestoneCompass())));
        return shulker;
    }

    private static ItemStack bundleHoldingLodestone() {
        ItemStack bundle = new ItemStack(Items.BUNDLE);
        bundle.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(lodestoneCompass())));
        return bundle;
    }

    private CompoundTag holderOf(ItemStack... stacks) {
        NonNullList<ItemStack> items = NonNullList.withSize(stacks.length, ItemStack.EMPTY);
        for (int i = 0; i < stacks.length; i++) {
            items.set(i, stacks[i]);
        }
        return sink.captureItems(items, registries);
    }

    private NonNullList<ItemStack> readBack(CompoundTag holder, int size) {
        NonNullList<ItemStack> back = NonNullList.withSize(size, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(TagValueInput.create(ProblemReporter.DISCARDING, registries, holder), back);
        return back;
    }

    private static Optional<GlobalPos> targetOf(ItemStack stack) {
        LodestoneTracker tracker = stack.get(DataComponents.LODESTONE_TRACKER);
        return tracker == null ? Optional.empty() : tracker.target();
    }

    private CompoundTag blockEntityWithItem(ItemStack item) {
        TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registries);
        out.store("item", ItemStack.CODEC, item);
        CompoundTag blockEntity = out.buildResult();
        blockEntity.putString("id", "minecraft:decorated_pot");
        blockEntity.putInt("x", 0);
        blockEntity.putInt("y", 64);
        blockEntity.putInt("z", 0);
        return blockEntity;
    }

    private ItemStack itemOf(CompoundTag blockEntity) {
        return TagValueInput.create(ProblemReporter.DISCARDING, registries, blockEntity)
                .read("item", ItemStack.CODEC).orElse(ItemStack.EMPTY);
    }

    private CompoundTag blockEntityWithItems(ItemStack... stacks) {
        CompoundTag blockEntity = holderOf(stacks);
        blockEntity.putString("id", "minecraft:campfire");
        blockEntity.putInt("x", 0);
        blockEntity.putInt("y", 64);
        blockEntity.putInt("z", 0);
        return blockEntity;
    }

    @Test
    void scrubBlanksTheLodestoneTargetButKeepsTheCompass() {
        CompoundTag holder = holderOf(lodestoneCompass(), new ItemStack(Items.DIAMOND, 3));
        assertTrue(targetOf(readBack(holder, 2).get(0)).isPresent(), "precondition: the fixture compass has a target");

        ItemLocationScrub.scrub(holder, "Items");

        NonNullList<ItemStack> back = readBack(holder, 2);
        assertTrue(targetOf(back.get(0)).isEmpty(), "the lodestone target is blanked");
        assertNotNull(back.get(0).get(DataComponents.LODESTONE_TRACKER),
                "the lodestone_tracker component is kept: the compass stays a valid compass pointing nowhere");
        assertEquals(Items.COMPASS, back.get(0).getItem(), "still a compass");
        assertEquals(Items.DIAMOND, back.get(1).getItem(), "a non-lodestone item is untouched");
        assertEquals(3, back.get(1).getCount());
    }

    @Test
    void scrubReachesLodestonesNestedInShulkerAndBundle() {
        CompoundTag holder = holderOf(shulkerHoldingLodestone(), bundleHoldingLodestone());

        ItemLocationScrub.scrub(holder, "Items");

        NonNullList<ItemStack> back = readBack(holder, 2);
        ItemContainerContents container = back.get(0).get(DataComponents.CONTAINER);
        assertNotNull(container, "the shulker keeps its container component");
        ItemStack nestedInShulker = container.nonEmptyStream().toList().get(0);
        assertTrue(targetOf(nestedInShulker).isEmpty(), "a lodestone nested in a shulker box is blanked");

        BundleContents bundle = back.get(1).get(DataComponents.BUNDLE_CONTENTS);
        assertNotNull(bundle, "the bundle keeps its contents component");
        ItemStack nestedInBundle = bundle.itemCopyStream().toList().get(0);
        assertTrue(targetOf(nestedInBundle).isEmpty(), "a lodestone nested in a bundle is blanked");
    }

    @Test
    void anUnscrubbedHolderKeepsTheTarget() {
        // The other direction: the savePlayerLodestone=true (keep) path never calls scrub, so the target
        // survives. The scrub itself is whether-to-call decided at the call site; here it is simply not called.
        CompoundTag holder = holderOf(lodestoneCompass());
        assertTrue(targetOf(readBack(holder, 1).get(0)).isPresent(), "with scrub not run, the target survives");
    }

    @Test
    void scrubBlockEntityBlanksLodestoneStoredUnderItem() {
        CompoundTag pot = blockEntityWithItem(lodestoneCompass());
        assertTrue(targetOf(itemOf(pot)).isPresent(), "precondition: the pot's compass has a target");

        ItemLocationScrub.scrubBlockEntity(pot);

        ItemStack back = itemOf(pot);
        assertTrue(targetOf(back).isEmpty(), "the lodestone target under the block entity's item key is blanked");
        assertNotNull(back.get(DataComponents.LODESTONE_TRACKER),
                "the lodestone_tracker component is kept: the compass stays a valid compass pointing nowhere");
        assertEquals(Items.COMPASS, back.getItem(), "still a compass");
    }

    @Test
    void scrubBlockEntityBlanksLodestoneInItemsList() {
        CompoundTag campfire = blockEntityWithItems(lodestoneCompass(), new ItemStack(Items.DIAMOND, 3));

        ItemLocationScrub.scrubBlockEntity(campfire);

        NonNullList<ItemStack> back = readBack(campfire, 2);
        assertTrue(targetOf(back.get(0)).isEmpty(), "a lodestone in the block entity's Items list is blanked");
        assertEquals(Items.DIAMOND, back.get(1).getItem(), "a non-lodestone item is untouched");
        assertEquals(3, back.get(1).getCount());
    }

    @Test
    void scrubBlockEntityReachesLodestonesNestedInShulkerAndBundle() {
        CompoundTag potWithShulker = blockEntityWithItem(shulkerHoldingLodestone());
        ItemLocationScrub.scrubBlockEntity(potWithShulker);
        ItemContainerContents container = itemOf(potWithShulker).get(DataComponents.CONTAINER);
        assertNotNull(container, "the shulker keeps its container component");
        assertTrue(targetOf(container.nonEmptyStream().toList().get(0)).isEmpty(),
                "a lodestone nested in a shulker stored as the block entity's item is blanked");

        CompoundTag potWithBundle = blockEntityWithItem(bundleHoldingLodestone());
        ItemLocationScrub.scrubBlockEntity(potWithBundle);
        BundleContents bundle = itemOf(potWithBundle).get(DataComponents.BUNDLE_CONTENTS);
        assertNotNull(bundle, "the bundle keeps its contents component");
        assertTrue(targetOf(bundle.itemCopyStream().toList().get(0)).isEmpty(),
                "a lodestone nested in a bundle stored as the block entity's item is blanked");
    }

    @Test
    void scrubBlockEntityLeavesNonItemBlockEntityUnchanged() {
        CompoundTag blockEntity = new CompoundTag();
        blockEntity.putString("id", "minecraft:decorated_pot");
        blockEntity.putInt("x", 1);
        blockEntity.putInt("y", 2);
        blockEntity.putInt("z", 3);
        CompoundTag components = new CompoundTag();
        components.putString("minecraft:custom_name", "\"urn\"");
        blockEntity.put("components", components);
        ListTag sherds = new ListTag();
        CompoundTag sherd = new CompoundTag();
        sherd.putString("front", "minecraft:brick");
        sherds.add(sherd);
        blockEntity.put("sherds", sherds);

        CompoundTag before = blockEntity.copy();
        ItemLocationScrub.scrubBlockEntity(blockEntity);

        assertEquals(before, blockEntity, "a block entity carrying no real item round-trips unchanged");
    }

    @Test
    void anUnscrubbedBlockEntityKeepsTheTarget() {
        CompoundTag pot = blockEntityWithItem(lodestoneCompass());
        assertTrue(targetOf(itemOf(pot)).isPresent(), "with the block-entity scrub not run, the target survives");
    }
}
