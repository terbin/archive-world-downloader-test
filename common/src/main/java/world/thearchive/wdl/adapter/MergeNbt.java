package world.thearchive.wdl.adapter;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * Band-stable primitives over already-serialized chunk and entity NBT: locate a block entity by its saved
 * position, and carry a captured list or compound forward from an on-disk tag into a freshly captured one. Each
 * is a plain tag operation over the post-1.18 serialized form with no per-band codec, so one definition stays
 * byte-identical across the region layouts the read-merges span.
 */
final class MergeNbt {
    private MergeNbt() {}

    /** Whether {@code tag}'s value at {@code key} is a non-empty list. */
    static boolean isNonEmptyList(CompoundTag tag, String key) {
        return tag.get(key) instanceof ListTag list && !list.isEmpty();
    }

    /** Copy {@code key}'s list from {@code disk} when {@code fresh}'s is absent or empty; true if a copy happened. */
    static boolean carryList(CompoundTag disk, CompoundTag fresh, String key) {
        if (isNonEmptyList(fresh, key) || !(disk.get(key) instanceof ListTag diskList) || diskList.isEmpty()) {
            return false;
        }
        fresh.put(key, diskList.copy());
        return true;
    }

    /**
     * Copy {@code key}'s compound, and its optional {@code sidecarKey}, from {@code disk} when {@code fresh} holds
     * no compound at {@code key}; true if a copy happened. The compound sibling of {@link #carryList}: a lectern's
     * {@code "Book"}/{@code "Page"} and a jukebox's {@code "RecordItem"}/{@code "ticks_since_song_started"} share it.
     */
    static boolean carryCompound(CompoundTag disk, CompoundTag fresh, String key, String sidecarKey) {
        if (fresh.get(key) instanceof CompoundTag || !(disk.get(key) instanceof CompoundTag diskCompound)) {
            return false;
        }
        fresh.put(key, diskCompound.copy());
        Tag sidecar = disk.get(sidecarKey);
        if (sidecar != null) {
            fresh.put(sidecarKey, sidecar);
        }
        return true;
    }

    /**
     * Whether {@code blockEntity}'s saved {@code x/y/z} match {@code pos}, compared as {@link IntTag}s (band-stable).
     */
    static boolean isBlockEntityAt(CompoundTag blockEntity, BlockPos pos) {
        return IntTag.valueOf(pos.getX()).equals(blockEntity.get("x"))
                && IntTag.valueOf(pos.getY()).equals(blockEntity.get("y"))
                && IntTag.valueOf(pos.getZ()).equals(blockEntity.get("z"));
    }
}
