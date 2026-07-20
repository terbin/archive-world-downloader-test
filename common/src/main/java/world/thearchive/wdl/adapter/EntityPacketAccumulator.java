package world.thearchive.wdl.adapter;

import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * The inbound entity packet state accumulator: holds each entity's synced packet state independent
 * of whether the client still has it loaded, so an entity flown past fast and unloaded can still be written.
 * It holds the post-spawn packets for every non-player type: position (so a moving entity re-homes
 * to the chunk it ends in), equipment (one value per slot), passengers, and the leash holder.
 *
 * <p>Keyed by the integer entity id, the packet-layer key every post-spawn packet carries, and bridged to the
 * UUID, the save-layer key the {@link EntityBuffer} and the report count on ({@code AddEntity} carries both).
 * A {@code RemoveEntities} is deliberately not handled at all: a client removal is {@code RemovalReason.DISCARDED}
 * and tells you nothing about death versus unload, so eviction would defeat holding entities independent
 * of unload. Stale state is instead superseded the only correct way, a fresh {@link #spawn} for a reused id
 * replaces the prior entity wholesale (a new identity, all post-spawn state cleared). The capture one layer up
 * samples {@code RemoveEntities} for the range estimator and drops its book entry, but the accumulator itself
 * must never evict: reconstruction owns every tracked entity until finish.
 *
 * <p>State is taken one chunk at a time by {@link #dropChunk}: the main thread drains a chunk's entities and
 * removes them from here as that chunk leaves the keep-hot window, so this stays bounded as the player roams
 * and a drained entity is never re-promoted (the no-double-write property). A rider is positioned client-side at
 * its vehicle, so the server need not move it; {@link #passengers} and {@link #reposition} re-home each rider to
 * its vehicle's chunk so vehicle and riders drain in one batch and the reconstruct can nest them. Generic over
 * the spawn payload {@code P}, the synced-value payload {@code V}, and the equipment payload {@code E} so the
 * bookkeeping is Minecraft-free and headless-testable; {@code EntityPacketCapture} binds the Minecraft packet
 * types and adds the connection-scoped publication.
 *
 * <p>Threading: the inbound tee writes (every mutator) on the single Netty event-loop thread while the client
 * main thread reads and drains ({@link #chunks}/{@link #dropChunk}/{@link #positionOf}). The map is concurrent,
 * the mutable per-entity fields are volatile for cross-thread visibility, and the per-entity writes for one id
 * are all on that one Netty thread, so the only cross-thread race is a drain observing a concurrent update,
 * which the accepted-ghosting trade already covers.
 */
class EntityPacketAccumulator<P, V, E> {
    private static final int[] NO_PASSENGERS = new int[0];

    private final Map<Integer, Held<P, V, E>> byId = new ConcurrentHashMap<>();

    /**
     * Total {@link #spawn} calls this session, the count of spawn packets the tee fed in, for the finish
     * diagnostic that reconciles received against written (it does not deduplicate a reused id or a reload).
     * Written only on the single Netty thread; volatile for the main-thread read at finish.
     */
    private volatile long spawnCount;

    private static final class Held<P, V, E> {
        private final UUID uuid;
        private final P spawn;
        private final Map<Integer, V> synced = new ConcurrentHashMap<>();
        private final Map<Integer, E> equipment = new ConcurrentHashMap<>();
        private volatile long chunkPos;
        private volatile EntityPos pos;
        private volatile int[] passengers = NO_PASSENGERS;
        private volatile int leashHolderId;

        private Held(UUID uuid, long chunkPos, EntityPos pos, P spawn) {
            this.uuid = uuid;
            this.chunkPos = chunkPos;
            this.pos = pos;
            this.spawn = spawn;
        }
    }

    /** Record (or wholesale replace, for a reused id) the entity at {@code id}, clearing all post-spawn state. */
    public void spawn(int id, UUID uuid, long chunkPos, EntityPos pos, P spawn) {
        byId.put(id, new Held<>(uuid, chunkPos, pos, spawn));
        spawnCount++;
    }

    /** Total spawn packets fed in this session (the finish diagnostic's received tally). */
    public long spawnCount() {
        return spawnCount;
    }

    /** Merge one synced value, keyed by its accessor {@code key} so the latest wins; ignored if id is unspawned. */
    public void recordData(int id, int key, V value) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.synced.put(key, value);
        }
    }

    /** Merge one equipment value, keyed by its slot {@code key} so the latest wins; ignored if id is unspawned. */
    public void recordEquipment(int id, int key, E value) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.equipment.put(key, value);
        }
    }

    /**
     * Replace the passenger int ids of {@code id} wholesale (the client ejects then re-seats), and re-home each
     * tracked rider to this vehicle's chunk so they drain together. Ignored if {@code id} is unspawned.
     */
    public void recordPassengers(int id, int[] passengerIds) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.passengers = passengerIds.clone();
            reHomePassengers(held);
        }
    }

    /** Record the leash holder int id of {@code id} (0 unleashes); ignored if id is unspawned. */
    public void recordLeash(int id, int holderId) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.leashHolderId = holderId;
        }
    }

    /**
     * Move {@code id} to an absolute position and the chunk it now sits in, carrying its riders along. Ignored if
     * {@code id} is unspawned. The Minecraft specialization resolves relative moves against {@link #positionOf}
     * before calling this.
     */
    public void reposition(int id, long chunkPos, EntityPos pos) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.chunkPos = chunkPos;
            held.pos = pos;
            reHomePassengers(held);
        }
    }

    /** The current position of {@code id}, for resolving a relative move; null if unspawned. */
    public @Nullable EntityPos positionOf(int id) {
        Held<P, V, E> held = byId.get(id);
        return held != null ? held.pos : null;
    }

    /** Whether {@code id} has an accumulated entry, so the tee can skip merging an untracked entity's data. */
    public boolean tracks(int id) {
        return byId.containsKey(id);
    }

    /** The chunks currently holding accumulated entities (a snapshot, safe to iterate while draining). */
    public LongSet chunks() {
        LongSet result = new LongLinkedOpenHashSet();
        for (Held<P, V, E> held : byId.values()) {
            result.add(held.chunkPos);
        }
        return result;
    }

    /** Remove and return every accumulated entity in {@code chunkPos}, for the main thread to reconstruct. */
    public List<PacketEntity<P, V, E>> dropChunk(long chunkPos) {
        List<PacketEntity<P, V, E>> drained = new ArrayList<>();
        Iterator<Map.Entry<Integer, Held<P, V, E>>> entries = byId.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<Integer, Held<P, V, E>> entry = entries.next();
            if (entry.getValue().chunkPos == chunkPos) {
                drained.add(snapshot(entry.getKey(), entry.getValue()));
                entries.remove();
            }
        }
        return drained;
    }

    private static <P, V, E> PacketEntity<P, V, E> snapshot(int id, Held<P, V, E> held) {
        return new PacketEntity<>(id, held.uuid, held.chunkPos, held.pos, held.spawn,
                List.copyOf(held.synced.values()), List.copyOf(held.equipment.values()),
                held.passengers.clone(), held.leashHolderId);
    }

    private void reHomePassengers(Held<P, V, E> vehicle) {
        for (int passengerId : vehicle.passengers) {
            Held<P, V, E> rider = byId.get(passengerId);
            if (rider != null) {
                rider.chunkPos = vehicle.chunkPos;
            }
        }
    }
}
