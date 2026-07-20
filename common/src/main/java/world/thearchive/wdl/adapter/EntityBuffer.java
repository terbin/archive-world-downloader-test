package world.thearchive.wdl.adapter;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

/**
 * The per-tick entity accumulation buffer: the entity analog of the keep-hot chunk buffer. Entities are
 * encoded the moment they are seen near the player and held by UUID, so one that unloads mid-roam (the client
 * loads entities only within the server's tracking range, narrower than render distance) is still captured
 * rather than lost at finish. Keyed by UUID, so re-seeing an entity in a new chunk re-homes it and drops the
 * stale copy (the write-time dedup, within-session); chunks drain independently, so the buffer stays
 * bounded as the player roams.
 *
 * <p>Holds already-serialized entity tags (the snapshot-on-main discipline: each entity is encoded on the main
 * thread when seen, and only finished tags are later handed across the writer queue). MC-typed only in
 * {@code ChunkPos}/{@code CompoundTag}; the accumulation and dedup are plain map operations.
 */
final class EntityBuffer {
    private final Map<UUID, Entry> byUuid = new LinkedHashMap<>();

    private record Entry(ChunkPos pos, CompoundTag tag) {}

    /**
     * Accumulate (or re-home) an entity's encoded tag, keyed by UUID. The latest chunk wins: if the entity was
     * buffered in another chunk, that copy is implicitly dropped (this entry replaces it), the write-time dedup.
     */
    void accumulate(UUID uuid, ChunkPos pos, CompoundTag tag) {
        byUuid.put(uuid, new Entry(pos, tag));
    }

    /** The chunk an entity is currently buffered in, or null if it is not buffered (the new-or-moved check). */
    @Nullable
    ChunkPos chunkOf(UUID uuid) {
        Entry entry = byUuid.get(uuid);
        return entry == null ? null : entry.pos();
    }

    /** Drain and return the encoded tags for the entities in {@code pos}'s chunk, removing them from the buffer. */
    List<CompoundTag> drainChunk(ChunkPos pos) {
        List<CompoundTag> drained = new ArrayList<>();
        Iterator<Map.Entry<UUID, Entry>> entries = byUuid.entrySet().iterator();
        while (entries.hasNext()) {
            Entry entry = entries.next().getValue();
            if (entry.pos().equals(pos)) {
                drained.add(entry.tag());
                entries.remove();
            }
        }
        return drained;
    }

    /** Every chunk currently holding at least one buffered entity (a snapshot, safe to iterate while draining). */
    Set<ChunkPos> bufferedChunks() {
        Set<ChunkPos> chunks = new LinkedHashSet<>();
        for (Entry entry : byUuid.values()) {
            chunks.add(entry.pos());
        }
        return chunks;
    }

    boolean isEmpty() {
        return byUuid.isEmpty();
    }
}
