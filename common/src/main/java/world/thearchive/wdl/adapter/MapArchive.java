package world.thearchive.wdl.adapter;

import com.mojang.serialization.Codec;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.saveddata.maps.MapId;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.MapHash;
import world.thearchive.wdl.core.MapManifest;

/**
 * The on-sight map archive: the live remap table that resolves a server's session-local map id to a
 * content-stable archive id and accumulates each received map's data as it is seen, so a map in a chest whose
 * chunk flushes mid-roam is captured before the holder drains rather than being lost at finish (the unload
 * fix). It wraps a {@link MapManifest} (the persisted hash-to-id table and the shared monotonic counter),
 * memoizes each session id's resolution, and serializes each archive id's data exactly once.
 *
 * <p>The resolution is imaged-sticky and imageless-upgradeable: an id first seen without colours (a chest-only
 * map) takes a fresh counter id, but if the same id is later seen with colours (carried, so the server sent
 * them) it upgrades to the content-dedup archive id, so a carried map always renders. The remap rewrite is
 * single-pass: each captured holder is a fresh serialized copy and is remapped exactly once, at
 * the point it is consumed.
 *
 * <p>Band-agnostic: the three hashed fields are read off the serialized inner {@code "data"} tag through the
 * band-stable {@code Codec}/{@code NbtOps} pattern ({@link MapIdCollector}'s precedent), so hashing adds no
 * per-band coupling across the 1.21.5 codec cut. {@code locked} and the centres are excluded from the hash.
 */
final class MapArchive {
    /** Resolves a session-local map id to its serialized inner data tag, or null if the colours were not received. */
    @FunctionalInterface
    public interface ImageResolver {
        @Nullable
        Tag resolve(int sessionId);
    }

    private final MapManifest manifest;
    private final ImageResolver resolver;
    private final boolean remap;
    private int identityHighWater;
    private final Map<Integer, Integer> archiveIdBySessionId = new LinkedHashMap<>();
    private final Map<Integer, Tag> dataByArchiveId = new LinkedHashMap<>();

    public MapArchive(MapManifest manifest, ImageResolver resolver) {
        this(manifest, resolver, true, -1);
    }

    public MapArchive(MapManifest manifest, ImageResolver resolver, boolean remap, int identityFloor) {
        this.manifest = manifest;
        this.resolver = resolver;
        this.remap = remap;
        this.identityHighWater = identityFloor;
    }

    public MapManifest manifest() {
        return manifest;
    }

    /**
     * The archive id for {@code sessionId}: memoized so repeated occurrences resolve consistently. An imaged
     * resolution is sticky and dedups by content hash; an imageless one takes a fresh counter id but upgrades
     * if the same id is later seen imaged. The image data is accumulated exactly once per archive id.
     */
    public int archiveIdFor(int sessionId) {
        if (!remap) {
            return identityIdFor(sessionId);
        }
        Integer cached = archiveIdBySessionId.get(sessionId);
        if (cached != null && dataByArchiveId.containsKey(cached)) {
            return cached; // already imaged: sticky and idempotent
        }
        Tag dataTag = resolver.resolve(sessionId);
        if (dataTag != null) {
            int archiveId = manifest.lookupOrInsert(hashOf(dataTag));
            dataByArchiveId.putIfAbsent(archiveId, dataTag);
            archiveIdBySessionId.put(sessionId, archiveId);
            return archiveId;
        }
        if (cached != null) {
            return cached; // still imageless: keep the id already allocated for it
        }
        int archiveId = manifest.allocateImageless();
        archiveIdBySessionId.put(sessionId, archiveId);
        return archiveId;
    }

    /**
     * Off-mode resolution: the archive id is the original session id. The image is still accumulated on-sight
     * (keyed by the original id), and the id raises the idcounts high-water even when imageless, so a reopened
     * world never re-issues it. Re-resolves an id first seen imageless so a later carried copy still images it.
     */
    private int identityIdFor(int sessionId) {
        identityHighWater = Math.max(identityHighWater, sessionId);
        if (!dataByArchiveId.containsKey(sessionId)) {
            Tag dataTag = resolver.resolve(sessionId);
            if (dataTag != null) {
                dataByArchiveId.put(sessionId, dataTag);
            }
        }
        return sessionId;
    }

    /**
     * Rewrite every map id referenced by {@code holder}'s {@code listKey} list to its archive id, recursing
     * into nested shulkers and bundles, and accumulate each imaged map's data on the way (the on-sight serialize).
     * Single-pass: call exactly once per captured holder.
     */
    public void remap(CompoundTag holder, String listKey) {
        MapIdRemap.remapFromItemList(holder, listKey, this::archiveIdFor);
    }

    /**
     * Remap (and on-sight serialize) the maps referenced by a single entity-borne item (an item frame's or a
     * dropped item entity's {@code "Item"}). Single-pass: call exactly once per captured entity item.
     */
    public void remapItem(CompoundTag item) {
        MapIdRemap.remapItem(item, this::archiveIdFor);
    }

    /**
     * The {@code data/} files to write: {@code map_<archiveId>.dat} for each accumulated image plus
     * {@code idcounts} floored at the counter high-water, so the reopened world's allocator issues the next id
     * above every captured id. Empty when no map was referenced this session.
     */
    public Map<String, Tag> dataFiles() {
        Map<String, Tag> files = new LinkedHashMap<>();
        List<Map.Entry<Integer, Tag>> entries = new ArrayList<>(dataByArchiveId.entrySet());
        entries.sort((a, b) -> Integer.compare(a.getKey(), b.getKey()));
        for (Map.Entry<Integer, Tag> entry : entries) {
            files.put(new MapId(entry.getKey()).key(), entry.getValue());
        }
        int highWater = remap ? manifest.highestAssignedId() : identityHighWater;
        if (highWater >= 0) {
            files.put("idcounts", MapDataWriter.serializeIdCounts(highWater));
        }
        return files;
    }

    /**
     * The content hash of a serialized inner map data tag: SHA-256 over the colours, scale and dimension read
     * band-agnostically through {@code Codec}/{@code NbtOps}; {@code locked} and the centres are excluded.
     */
    static String hashOf(Tag dataTag) {
        if (!(dataTag instanceof CompoundTag data)) {
            return MapHash.of(new byte[0], 0, "");
        }
        return MapHash.of(readColors(data), readByte(data, "scale"), readString(data, "dimension"));
    }

    private static byte[] readColors(CompoundTag data) {
        Tag tag = data.get("colors");
        if (tag == null) {
            return new byte[0];
        }
        return Codec.BYTE_BUFFER.parse(NbtOps.INSTANCE, tag).result().map(MapArchive::toArray).orElse(new byte[0]);
    }

    private static byte[] toArray(ByteBuffer buffer) {
        ByteBuffer view = buffer.duplicate();
        byte[] out = new byte[view.remaining()];
        view.get(out);
        return out;
    }

    private static int readByte(CompoundTag data, String key) {
        Tag tag = data.get(key);
        if (tag == null) {
            return 0; // the 1.21.5 codec form omits a defaulted scale
        }
        return Codec.BYTE.parse(NbtOps.INSTANCE, tag).result().map(Byte::intValue).orElse(0);
    }

    private static String readString(CompoundTag data, String key) {
        Tag tag = data.get(key);
        if (tag == null) {
            return "";
        }
        return Codec.STRING.parse(NbtOps.INSTANCE, tag).result().orElse("");
    }
}
