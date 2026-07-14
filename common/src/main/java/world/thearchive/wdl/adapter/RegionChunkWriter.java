package world.thearchive.wdl.adapter;

import com.mojang.logging.LogUtils;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Writes captured chunk tags to a region storage with per-chunk failure isolation: if a read, merge, or
 * write throws for one chunk, it is logged and the chunk skipped so it cannot abort the whole save. A
 * {@code null} tag means "nothing to write for this chunk" (e.g. an entity-chunk whose entities all filter
 * out) and is skipped, not written, not a failure. The caller drains the storage afterwards via
 * {@code synchronize(true)} + {@code close()}.
 */
final class RegionChunkWriter {
    private static final Logger LOGGER = LogUtils.getLogger();

    private RegionChunkWriter() {}

    /** Carry forward the on-disk tag's interaction-captured data into the fresh tag; returns the merge-back count. */
    @FunctionalInterface
    public interface ChunkReadMerge {
        int merge(CompoundTag onDisk, CompoundTag fresh);
    }

    /** Fold detached open-time holders into an on-disk chunk tag in place; returns how many block entities got them. */
    @FunctionalInterface
    public interface ChunkRewrite {
        int apply(CompoundTag onDisk);
    }

    /** The outcome of a read-merge write: a fresh write (no prior), a re-captured merge, a preserve, or a failure. */
    public enum MergeOutcome {
        WRITTEN_NEW,
        WRITTEN_RECAPTURED,
        PRESERVED,
        FAILED
    }

    /** A read-merge write's outcome plus, for a re-captured chunk, how many block entities carried forward. */
    record MergeWriteResult(MergeOutcome outcome, int mergeBacks) {}

    /**
     * Write one tag with an on-disk read-merge (the resume path): read the existing chunk on the writer thread
     * (the storage's sole owner), carry its interaction-captured data forward into the fresh
     * tag when present (re-captured), then write. A pos with no prior is a plain write (new); a {@code null} tag
     * is {@link MergeOutcome#FAILED}-free SKIP folded into the new path by the caller. Failure isolation per the
     * per-chunk discipline: an on-disk read failure {@link MergeOutcome#PRESERVED}s the prior chunk untouched
     * rather than write-fresh (which would silently drop the prior session's carry-forward), a merge
     * failure degrades to writing the fresh capture, and a write failure is {@link MergeOutcome#FAILED}.
     */
    public static MergeWriteResult writeMerging(SimpleRegionStorage storage, ChunkPos pos,
            @Nullable CompoundTag tag, ChunkReadMerge merge) {
        if (tag == null) {
            return new MergeWriteResult(MergeOutcome.PRESERVED, 0); // nothing to write (an empty entity chunk)
        }
        @Nullable
        CompoundTag onDisk;
        try {
            Optional<CompoundTag> read = storage.read(pos).join();
            onDisk = read.orElse(null);
        } catch (RuntimeException e) {
            LOGGER.warn("Preserving chunk {} - on-disk read failed", pos, e);
            return new MergeWriteResult(MergeOutcome.PRESERVED, 0); // keep the prior copy, do not write-fresh
        }
        int mergeBacks = 0;
        boolean reCaptured = onDisk != null;
        if (onDisk != null) {
            try {
                mergeBacks = merge.merge(onDisk, tag);
            } catch (RuntimeException e) {
                LOGGER.warn("Chunk {} carry-forward merge failed; writing the fresh capture", pos, e);
            }
        }
        try {
            storage.write(pos, tag).join();
        } catch (RuntimeException e) {
            LOGGER.warn("Skipping chunk {} - write failed", pos, e);
            return new MergeWriteResult(MergeOutcome.FAILED, 0);
        }
        return new MergeWriteResult(reCaptured ? MergeOutcome.WRITTEN_RECAPTURED : MergeOutcome.WRITTEN_NEW,
                mergeBacks);
    }

    /**
     * Read an already-written chunk, fold detached open-time holders onto its block entities in place, and write it
     * back: the recovery path for a container or lectern opened in a chunk that had already flushed and left the
     * keep-hot buffer, so its captured contents never reached the on-disk block entity through the normal
     * per-chunk drain. The prior chunk carries the terrain and every already-saved container, so {@code rewrite}
     * only adds the newly-captured contents. Returns how many block entities the fold landed contents on, and
     * zero when there is no on-disk prior to fold into (the contents are logged as lost rather than synthesised
     * onto a terrainless chunk) or a read, fold, or write failure isolates the chunk per the per-chunk
     * discipline, never aborting the drain.
     */
    public static int rewriteExisting(SimpleRegionStorage storage, ChunkPos pos, ChunkRewrite rewrite) {
        CompoundTag onDisk;
        try {
            Optional<CompoundTag> read = storage.read(pos).join();
            onDisk = read.orElse(null);
        } catch (RuntimeException e) {
            LOGGER.warn("Orphaned-content merge for chunk {} - on-disk read failed; its captured contents are lost",
                    pos, e);
            return 0;
        }
        if (onDisk == null) {
            LOGGER.warn("Orphaned-content merge for chunk {} - no on-disk prior; its captured contents are lost", pos);
            return 0;
        }
        int mergeBacks;
        try {
            mergeBacks = rewrite.apply(onDisk);
        } catch (RuntimeException e) {
            LOGGER.warn("Orphaned-content merge for chunk {} - fold failed; its captured contents are lost", pos, e);
            return 0;
        }
        try {
            storage.write(pos, onDisk).join();
        } catch (RuntimeException e) {
            LOGGER.warn("Orphaned-content merge for chunk {} - write-back failed", pos, e);
            return 0;
        }
        return mergeBacks;
    }
}
