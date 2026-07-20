package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.storage.TagValueInput;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * The automated guard for the band-agnostic {@link PlayerTag} ops on an already-serialized player tag:
 * the strip knobs (drop {@code Inventory}/{@code SelectedItemSlot}/{@code EnderItems}), the unconditional
 * Death-location double strip ({@code LastDeathLocation} + {@code current_explosion_impact_pos}), the
 * {@code Dimension} write, and the ender-items remap ({@code Items} -> {@code EnderItems}). Pure
 * NBT, so it round-trips headless on hand-built tags and {@link ContainerSink}-captured holders.
 */
class PlayerTagTest {
    private static RegistryAccess registries;
    private final ContainerSink sink = new ContainerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        registries = TestRegistries.frozen();
    }

    /** A player-like tag carrying the strip-able keys plus an unrelated field that must always survive. */
    private static CompoundTag playerTag() {
        CompoundTag tag = new CompoundTag();
        tag.put("Inventory", new ListTag());
        tag.putInt("SelectedItemSlot", 4);
        tag.put("EnderItems", new ListTag());
        tag.putShort("Air", (short) 300); // an Entity field the strips must never touch
        return tag;
    }

    @Test
    void stripKnobInventoryOffRemovesInventoryAndSelectedSlotOnly() {
        CompoundTag tag = playerTag();
        PlayerTag.applyStripKnobs(tag, false, true);
        assertFalse(tag.contains("Inventory"), "Inventory dropped");
        assertFalse(tag.contains("SelectedItemSlot"), "SelectedItemSlot dropped with it");
        assertTrue(tag.contains("EnderItems"), "ender items kept when only the inventory knob is off");
        assertTrue(tag.contains("Air"), "an unrelated Entity field survives");
    }

    @Test
    void stripKnobEnderChestOffRemovesEnderItemsOnly() {
        CompoundTag tag = playerTag();
        PlayerTag.applyStripKnobs(tag, true, false);
        assertFalse(tag.contains("EnderItems"), "EnderItems dropped");
        assertTrue(tag.contains("Inventory"), "inventory kept when only the ender knob is off");
        assertTrue(tag.contains("SelectedItemSlot"));
    }

    @Test
    void stripKnobsAllOnKeepEverything() {
        CompoundTag tag = playerTag();
        PlayerTag.applyStripKnobs(tag, true, true);
        assertTrue(tag.contains("Inventory"));
        assertTrue(tag.contains("SelectedItemSlot"));
        assertTrue(tag.contains("EnderItems"));
    }

    @Test
    void stripDeathLocationRemovesBothCoordinateFieldsAndNoToggleRestoresThem() {
        CompoundTag tag = playerTag();
        tag.put("LastDeathLocation", new CompoundTag());
        tag.put("current_explosion_impact_pos", new ListTag()); // value shape irrelevant; the strip drops the key

        PlayerTag.stripDeathLocation(tag);

        assertFalse(tag.contains("LastDeathLocation"), "the last death location is removed");
        assertFalse(tag.contains("current_explosion_impact_pos"), "the explosion-impact coordinate too");

        // There is no flag on stripDeathLocation, and applying the keep-everything knobs cannot bring them back.
        PlayerTag.applyStripKnobs(tag, true, true);
        assertFalse(tag.contains("LastDeathLocation"), "no config combination restores the death location");
        assertFalse(tag.contains("current_explosion_impact_pos"), "nor the explosion-impact coordinate");
        assertTrue(tag.contains("Air"), "the strip leaves the rest of the tag intact");
    }

    @Test
    void setDimensionWritesCanonicalVanillaIdForCanonicalKey() {
        CompoundTag tag = playerTag();
        PlayerTag.setDimension(tag, VanillaDimensions.forType(BuiltinDimensionTypes.NETHER));
        assertEquals("minecraft:the_nether", tag.getStringOr("Dimension", ""));
    }

    @Test
    void setDimensionWritesGivenIdVerbatim() {
        CompoundTag tag = playerTag();
        ResourceKey<Level> datapackDimension = ResourceKey.create(Registries.DIMENSION,
                Identifier.fromNamespaceAndPath("examplepack", "skylands"));
        PlayerTag.setDimension(tag, datapackDimension);
        assertEquals("examplepack:skylands", tag.getStringOr("Dimension", ""),
                "setDimension writes the id it is handed verbatim; the by-type canonicalization is VanillaDimensions");
    }

    @Test
    void setEnderItemsRemapsTheCapturedItemsListIntoEnderItems() {
        CompoundTag tag = playerTag(); // EnderItems starts as the empty list saveWithoutId wrote
        NonNullList<ItemStack> ender = NonNullList.withSize(27, ItemStack.EMPTY);
        ender.set(5, new ItemStack(Items.ENDER_PEARL, 9));
        CompoundTag holder = sink.captureItems(ender, registries); // an "Items" list in ItemStackWithSlot form

        PlayerTag.setEnderItems(tag, holder);

        assertTrue(tag.get("EnderItems") instanceof ListTag, "EnderItems is now the captured list");
        CompoundTag probe = new CompoundTag();
        probe.put("Items", tag.getListOrEmpty("EnderItems")); // read the remapped list via the same codec
        NonNullList<ItemStack> back = NonNullList.withSize(27, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(TagValueInput.create(ProblemReporter.DISCARDING, registries, probe), back);
        assertEquals(Items.ENDER_PEARL, back.get(5).getItem(), "the captured ender item lands at its EnderItems slot");
        assertEquals(9, back.get(5).getCount());
    }

    private static ListTag itemList(String... ids) {
        ListTag list = new ListTag();
        for (String id : ids) {
            CompoundTag item = new CompoundTag();
            item.putString("id", id);
            item.putInt("count", 1);
            list.add(item);
        }
        return list;
    }

    private static CompoundTag priorPlayer(ListTag enderItems) {
        CompoundTag player = new CompoundTag();
        player.put("EnderItems", enderItems);
        return player;
    }

    @Test
    void aPriorEnderChestCarriesForwardWhenTheFreshOneIsEmpty() {
        CompoundTag prior = priorPlayer(itemList("minecraft:diamond", "minecraft:gold_ingot"));
        CompoundTag fresh = playerTag(); // EnderItems is the empty list saveWithoutId wrote (not re-opened)

        boolean carried = PlayerTag.carryForwardEnderItems(prior, fresh);

        assertTrue(carried, "the prior ender chest carried forward on the resume");
        assertEquals(2, fresh.getListOrEmpty("EnderItems").size(), "the prior contents survive the resume");
    }

    @Test
    void aFreshEnderChestIsKeptOverThePrior() {
        CompoundTag prior = priorPlayer(itemList("minecraft:dirt"));
        CompoundTag fresh = priorPlayer(itemList("minecraft:diamond", "minecraft:emerald")); // re-opened this session

        boolean carried = PlayerTag.carryForwardEnderItems(prior, fresh);

        assertFalse(carried, "the re-captured ender chest is authoritative, nothing carried back");
        assertEquals(2, fresh.getListOrEmpty("EnderItems").size(), "the fresh contents win");
    }

    @Test
    void anEmptyPriorEnderChestCarriesNothing() {
        CompoundTag prior = priorPlayer(new ListTag());
        CompoundTag fresh = playerTag();

        assertFalse(PlayerTag.carryForwardEnderItems(prior, fresh), "an empty prior is not a recovery");
    }

    @Test
    void aPriorWithNoEnderItemsKeyCarriesNothing() {
        CompoundTag prior = new CompoundTag(); // a pre-engine or absent prior player tag
        CompoundTag fresh = playerTag();

        assertFalse(PlayerTag.carryForwardEnderItems(prior, fresh));
    }
}
