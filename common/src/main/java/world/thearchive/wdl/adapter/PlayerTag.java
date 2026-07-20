package world.thearchive.wdl.adapter;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Band-agnostic NBT ops on an already-serialized player tag (the {@code saveWithoutId} result), using only
 * the band-stable {@code get}/{@code remove}/{@code put} NBT ops (the {@link ContainerMerge} discipline)
 * and vanilla-verbatim keys. Operates on our own captured copy, never on a live entity, so it cannot
 * corrupt the player's session.
 *
 * <ul>
 * <li>{@link #applyStripKnobs} drops the inventory and/or ender-chest keys per the opt-out config.
 * <li>{@link #stripDeathLocation} is the unconditional privacy strip (no toggle).
 * <li>{@link #setDimension} writes the {@code "Dimension"} (absent from a {@code LocalPlayer}
 * serialize, so we own that single write).
 * <li>{@link #setEnderItems} remaps a captured container holder's {@code "Items"} into {@code "EnderItems"}.
 * </ul>
 */
final class PlayerTag {
    private PlayerTag() {}

    /**
     * Apply the strip opt-outs to {@code raw}: when {@code saveInventory} is false, drop {@code "Inventory"}
     * and {@code "SelectedItemSlot"}; when {@code saveEnderChest} is false, drop {@code "EnderItems"}. Each
     * removal leaves a tag vanilla loads (every dropped key is an optional list/int).
     */
    static void applyStripKnobs(CompoundTag raw, boolean saveInventory, boolean saveEnderChest) {
        if (!saveInventory) {
            raw.remove("Inventory");
            raw.remove("SelectedItemSlot");
        }
        if (!saveEnderChest) {
            raw.remove("EnderItems");
        }
    }

    /**
     * Unconditional privacy strip: remove BOTH coordinate-bearing real-world location fields, the last
     * death location and the last explosion-impulse impact position. Both are written by vanilla
     * only when present, so removing them leaves a valid compound, and there is deliberately no toggle that
     * restores either.
     */
    static void stripDeathLocation(CompoundTag raw) {
        raw.remove("LastDeathLocation");
        raw.remove("current_explosion_impact_pos");
    }

    /**
     * Write the canonical {@code "Dimension"} id. The value is whatever {@code dimension} carries,
     * verbatim: the caller passes the by-type-canonicalized capture dimension ({@code targetDimension}), so
     * a non-standard server level key already resolves to its vanilla folder while a genuine datapack id is
     * kept. Matches {@code ServerPlayer.addAdditionalSaveData}, which writes the plain id string.
     */
    static void setDimension(CompoundTag raw, ResourceKey<Level> dimension) {
        raw.putString("Dimension", dimension.identifier().toString());
    }

    /**
     * Remap a captured ender-chest holder's {@code "Items"} list (the {@link ContainerSink#captureItems}
     * shape) into the player tag's {@code "EnderItems"} (the same {@code ItemStackWithSlot} element form on
     * this band, so the list transplants directly). A holder with no {@code "Items"} list leaves the
     * existing {@code "EnderItems"} untouched.
     */
    static void setEnderItems(CompoundTag raw, CompoundTag enderHolder) {
        if (enderHolder.get("Items") instanceof ListTag items) {
            raw.put("EnderItems", items);
        }
    }

    /**
     * Carry the prior session's ender chest forward into {@code freshRaw} on a resume that did not re-open it:
     * the ender chest reaches the client only through its open menu, so a resume that never opens it
     * produces a fresh player tag with empty {@code "EnderItems"} that would wipe the previously-downloaded one.
     * Prefer non-empty, the {@link ChunkMerge} discipline: if the fresh tag already has a non-empty ender chest
     * (re-opened this session) it wins and nothing carries; otherwise the prior {@code "EnderItems"}, read from
     * the prior level.dat's {@code Data.Player}, is copied in. Returns whether a carry-forward happened.
     */
    static boolean carryForwardEnderItems(CompoundTag priorPlayer, CompoundTag freshRaw) {
        if (freshRaw.get("EnderItems") instanceof ListTag fresh && !fresh.isEmpty()) {
            return false;
        }
        if (!(priorPlayer.get("EnderItems") instanceof ListTag prior) || prior.isEmpty()) {
            return false;
        }
        freshRaw.put("EnderItems", prior.copy());
        return true;
    }
}
