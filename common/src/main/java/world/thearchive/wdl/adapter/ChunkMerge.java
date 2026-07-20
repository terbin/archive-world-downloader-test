package world.thearchive.wdl.adapter;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jspecify.annotations.Nullable;

/**
 * The resume read-merge for the {@code region/} target: carry forward every interaction-captured datum from
 * the on-disk chunk into a freshly re-captured one, in place, so a re-walk live-updates the terrain without
 * wiping what only an open could capture. Driven by the fresh chunk's block entities (the current terrain is
 * authoritative, so a container removed since the prior session is not resurrected), matched to the on-disk
 * chunk by {@code x/y/z}, preferring non-empty: a container captured rich in either session keeps it, captured
 * in neither stays empty, re-captured this session takes the fresher copy.
 *
 * <p>The on-disk layer beside {@link ContainerMerge}'s in-session stash merge: where {@code ContainerMerge}
 * folds an open-time stash holder into the fresh chunk on the main thread before the tag is queued, this folds
 * the prior on-disk chunk into the fresh one on the writer thread after the on-disk read.
 * Pure {@code CompoundTag} in/out and band-agnostic over the post-1.18 {@code "block_entities"} layout: both
 * tags are already in the region's own serialized form, so a carry-forward is a direct tag copy with no
 * per-band serialize. The carry-forward fields are a block container's {@code "Items"} (chiseled bookshelves
 * included), a lectern's {@code "Book"}/{@code "Page"}, a jukebox disc's {@code "RecordItem"} (and its
 * {@code "ticks_since_song_started"}), and a beehive's {@code "bees"}.
 */
final class ChunkMerge {
    private ChunkMerge() {}

    /**
     * Carry forward the on-disk chunk's interaction-captured block-entity contents into {@code fresh}, in
     * place, returning how many block entities received a carry-forward. A fresh chunk with no
     * {@code "block_entities"} list, or an on-disk chunk with none, is a no-op.
     */
    public static int merge(CompoundTag onDisk, CompoundTag fresh) {
        if (!(fresh.get("block_entities") instanceof ListTag freshBlockEntities)
                || !(onDisk.get("block_entities") instanceof ListTag diskBlockEntities)) {
            return 0;
        }
        int merged = 0;
        for (int i = 0; i < freshBlockEntities.size(); i++) {
            if (!(freshBlockEntities.get(i) instanceof CompoundTag freshBlockEntity)) {
                continue;
            }
            CompoundTag diskBlockEntity = matching(diskBlockEntities, freshBlockEntity);
            if (diskBlockEntity != null && carryForward(diskBlockEntity, freshBlockEntity)) {
                merged++;
            }
        }
        return merged;
    }

    /**
     * Whether {@code blockEntity}'s on-disk tag holds interaction-captured content: a non-empty container
     * ({@code "Items"}), a lectern book ({@code "Book"}), a jukebox disc ({@code "RecordItem"}), or beehive
     * occupants ({@code "bees"}). The single definition of prior-captured content, shared with
     * {@link RecoveredScan} so the outline's recovered set tracks exactly what {@link #carryForward} preserves;
     * this and {@code carryForward} extend together.
     */
    static boolean hasCapturedContent(CompoundTag blockEntity) {
        return NbtMerge.isNonEmptyList(blockEntity, "Items") || blockEntity.get("Book") instanceof CompoundTag
                || blockEntity.get("RecordItem") instanceof CompoundTag
                || NbtMerge.isNonEmptyList(blockEntity, "bees");
    }

    /** Carry forward every empty interaction field of the fresh block entity from the disk one; true if any was. */
    private static boolean carryForward(CompoundTag disk, CompoundTag fresh) {
        boolean carried = NbtMerge.carryList(disk, fresh, "Items"); // block containers
        carried |= NbtMerge.carryCompound(disk, fresh, "Book", "Page"); // lecterns
        carried |= NbtMerge.carryCompound(disk, fresh, "RecordItem", "ticks_since_song_started"); // jukeboxes
        carried |= NbtMerge.carryList(disk, fresh, "bees"); // beehives
        return carried;
    }

    /**
     * The on-disk block entity sharing {@code freshBlockEntity}'s position and type, or null. Position is the
     * {@code x/y/z}
     * {@link IntTag} compare; type is the {@code id}, so a position whose block entity changed type between two
     * visits (a chest replaced by a barrel at the same spot) is treated as new-and-empty rather than inheriting
     * the prior type's contents. A fresh block entity missing either its position or its {@code id} matches
     * nothing, so the carry-forward reaches only positions whose type is confirmed unchanged.
     */
    private static @Nullable CompoundTag matching(ListTag diskBlockEntities, CompoundTag freshBlockEntity) {
        Tag x = freshBlockEntity.get("x");
        Tag y = freshBlockEntity.get("y");
        Tag z = freshBlockEntity.get("z");
        Tag id = freshBlockEntity.get("id");
        if (!(x instanceof IntTag) || !(y instanceof IntTag) || !(z instanceof IntTag) || id == null) {
            return null;
        }
        for (int i = 0; i < diskBlockEntities.size(); i++) {
            if (diskBlockEntities.get(i) instanceof CompoundTag diskBlockEntity && id.equals(diskBlockEntity.get("id"))
                    && x.equals(diskBlockEntity.get("x")) && y.equals(diskBlockEntity.get("y"))
                    && z.equals(diskBlockEntity.get("z"))) {
                return diskBlockEntity;
            }
        }
        return null;
    }
}
