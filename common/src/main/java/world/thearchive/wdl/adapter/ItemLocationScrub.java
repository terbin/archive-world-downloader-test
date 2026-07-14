package world.thearchive.wdl.adapter;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * Reusable, band-agnostic privacy scrub for item-borne location data: blanks the lodestone-compass
 * target on every item in a serialized item list, recursing into shulker boxes (the
 * {@code minecraft:container} component) and bundles (the {@code minecraft:bundle_contents} component) over
 * the shared {@link ItemTreeWalk}. Blanking removes the {@code "target"} subkey of the
 * {@code minecraft:lodestone_tracker} component, leaving the {@code tracked} flag: the compass stays a valid
 * lodestone compass that points nowhere, exactly the state vanilla produces when a tracked lodestone is destroyed.
 *
 * <p>Operates only on already-serialized NBT (our own captured copy), never on a live {@code ItemStack},
 * so it cannot corrupt the player's session. Uses only the post-1.20.5-stable component NBT shape
 * ({@code {id, count, components}}) and the band-stable {@code get}/{@code instanceof}/{@code remove} NBT
 * ops (the {@link ContainerMerge} discipline), so it is byte-identical across the era bands. Kept callable
 * at any item-bearing persist surface (the inventory list, the ender-items list, and a future
 * entity-borne container) by taking the holder plus the list key rather than hard-coding the player tag.
 *
 * <p>Reaches items two ways: an item-list holder via {@link #scrub(CompoundTag, String)} (the inventory, the
 * ender items, a drained container) and a chunk-path block entity via {@link #scrubBlockEntity(CompoundTag)}
 * (a decorated pot, a shelf).
 *
 * <p><b>Scope (stated so the toggle does not over-promise).</b> The scrub blanks the lodestone target only.
 * A filled map's {@code minecraft:map_decorations} is not a base-coordinate leak: a client-side map is always
 * 0,0-centred (the server never sends the real center) and the component carries structure markers only, which
 * the download already holds from the seed. Opaque {@code minecraft:custom_data} is the one named residual: it
 * is left published because a server that stores coordinates there does leak them, but a default whole-component
 * blank would be tree-wide and destructive (it corrupts any legitimate datapack or adventure item) and its leak
 * is speculative, so it is not blanked.
 */
final class ItemLocationScrub {
    private static final String LODESTONE_TRACKER = "minecraft:lodestone_tracker";
    private static final String TARGET = "target";

    private ItemLocationScrub() {}

    /**
     * Blank the lodestone target on every item in {@code holder}'s {@code listKey} list (each list element
     * is an item-NBT compound, with or without a leading {@code "Slot"}), recursing into nested containers
     * and bundles. A missing or non-list {@code listKey} is a no-op. The holder is mutated in place.
     */
    public static void scrub(CompoundTag holder, String listKey) {
        if (holder.get(listKey) instanceof ListTag list) {
            ItemTreeWalk.walkList(list, ItemLocationScrub::scrubComponents);
        }
    }

    /**
     * Blank the lodestone target on every item held by {@code blockEntity}, wherever the block entity stores it
     * (a decorated pot's {@code item}, a campfire's {@code Items}, and so on), recursing into nested containers
     * and bundles. Walks the block entity's direct children through {@link ItemTreeWalk}, which acts only on a
     * real item {@code components} map, so non-item children (the block entity's own {@code components} metadata,
     * its coordinates, its type id) are a no-op. Robust to every block-entity type without a per-type key list.
     */
    public static void scrubBlockEntity(CompoundTag blockEntity) {
        for (String key : blockEntity.keySet()) {
            Tag value = blockEntity.get(key);
            if (value instanceof ListTag list) {
                ItemTreeWalk.walkList(list, ItemLocationScrub::scrubComponents);
            } else if (value instanceof CompoundTag compound) {
                ItemTreeWalk.walkItem(compound, ItemLocationScrub::scrubComponents);
            }
        }
    }

    /** Blank the lodestone target on {@code components}, if it carries a lodestone tracker. */
    private static void scrubComponents(CompoundTag components) {
        if (components.get(LODESTONE_TRACKER) instanceof CompoundTag tracker) {
            tracker.remove(TARGET);
        }
    }
}
