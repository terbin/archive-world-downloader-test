package world.thearchive.wdl.adapter;

import com.mojang.datafixers.util.Pair;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The production specialization of {@link EntityPacketAccumulator}, binding the Minecraft packet types and
 * mapping each inbound entity packet to the generic state the main thread reconstructs from: {@code AddEntity}
 * as the spawn payload, {@code SynchedEntityData.DataValue} as the synced-value payload, and the equipment
 * slot/stack pair as the equipment payload. The reconstruct applies each post-spawn packet the way the client
 * handlers do, so this only has to decode each packet to the same state the client would hold.
 *
 * <p>Every accessor used here is public Minecraft API, so this compiles in {@code common} against the
 * un-widened vanilla jar. The one exception is {@code ClientboundMoveEntityPacket}'s entity id, which is
 * {@code protected}; the per-loader tee, where the access widener / transformer applies, reads it and calls
 * {@link #onMove} with it. {@code RemoveEntities} is deliberately not handled (a client removal is
 * {@code RemovalReason.DISCARDED} and tells nothing about death versus unload, so not handling it is correct).
 *
 * <p>It also carries the connection-scoped publication point. The per-loader inbound tee is installed once per
 * connection and has no reference to the per-download session, so the running capture publishes its accumulator
 * here for the tee to feed. A process singleton because at most one capture runs at a time
 * ({@link world.thearchive.wdl.core.CaptureController}); {@code null} when none is running, so the tee no-ops
 * and the accumulator never grows outside a capture.
 */
public final class EntityPacketCapture
        extends
        EntityPacketAccumulator<ClientboundAddEntityPacket, SynchedEntityData.DataValue<?>, EquipmentEntry> {
    private static volatile @Nullable EntityPacketCapture active;

    /**
     * Diagnostic only (gated by {@code dumpReceivedFrames}, default off): the {@code (blockX blockY blockZ facing)}
     * key of every item-frame spawn packet received, deduped, matching the key a saved frame's
     * {@code block_pos} and {@code Facing} yield. Dumped at finish so a missing frame can
     * be checked against what the client actually received (received-but-not-saved would be a capture bug;
     * never-received is the server not sending it). Empty, and never populated, when the diagnostic is off.
     */
    private final Set<String> receivedFrames = ConcurrentHashMap.newKeySet();

    /** Whether to populate {@link #receivedFrames} (the {@code dumpReceivedFrames} diagnostic config knob). */
    private final boolean dumpReceivedFrames;

    EntityPacketCapture(boolean dumpReceivedFrames) {
        this.dumpReceivedFrames = dumpReceivedFrames;
    }

    static void activate(EntityPacketCapture capture) {
        active = capture;
    }

    static void deactivate(EntityPacketCapture capture) {
        if (active == capture) {
            active = null;
        }
    }

    /** The connection-scoped publication point the per-loader inbound tee resolves cross-subproject. */
    public static @Nullable EntityPacketCapture active() {
        return active;
    }

    /**
     * Route one inbound packet (already unbundled by the tee) to the accumulator. Handles every entity packet
     * whose entity id is public API; {@code ClientboundMoveEntityPacket} is fed via {@link #onMove} instead,
     * because its id is not.
     */
    public void accept(Packet<?> packet) {
        if (packet instanceof ClientboundAddEntityPacket add) {
            onAdd(add);
        } else if (packet instanceof ClientboundSetEntityDataPacket synced) {
            onSetData(synced);
        } else if (packet instanceof ClientboundSetEquipmentPacket equip) {
            onSetEquipment(equip);
        } else if (packet instanceof ClientboundSetPassengersPacket passengers) {
            onSetPassengers(passengers);
        } else if (packet instanceof ClientboundSetEntityLinkPacket link) {
            onSetLink(link);
        } else if (packet instanceof ClientboundTeleportEntityPacket teleport) {
            onTeleport(teleport);
        } else if (packet instanceof ClientboundEntityPositionSyncPacket sync) {
            onPositionSync(sync);
        }
    }

    private void onAdd(ClientboundAddEntityPacket add) {
        if (add.getType() == EntityType.PLAYER) {
            return; // the client builds a RemotePlayer for PLAYER, and players are not saved as entities
        }
        EntityPos pos = new EntityPos(add.getX(), add.getY(), add.getZ(), add.getYRot(), add.getXRot());
        spawn(add.getId(), add.getUUID(), chunkKey(add.getX(), add.getZ()), pos, add);
        if (dumpReceivedFrames
                && (add.getType() == EntityType.ITEM_FRAME || add.getType() == EntityType.GLOW_ITEM_FRAME)) {
            // Diagnostic key for the received-frame diff: block_pos = floor(spawn pos), Facing = the data int
            // (the frame's get3DDataValue, which is also what it saves). floor recovers the block whether the
            // packet carries the block pos or the entity pos (the offset is in [0,1)).
            receivedFrames.add(Mth.floor(add.getX()) + " " + Mth.floor(add.getY()) + " " + Mth.floor(add.getZ())
                    + " " + add.getData());
        }
    }

    /** Diagnostic: the deduped received item-frame keys, dumped at finish for the missing-vs-received diff. */
    public Set<String> receivedFrames() {
        return receivedFrames;
    }

    private void onSetData(ClientboundSetEntityDataPacket packet) {
        if (tracks(packet.id())) {
            for (SynchedEntityData.DataValue<?> value : packet.packedItems()) {
                data(packet.id(), value.id(), value);
            }
        }
    }

    private void onSetEquipment(ClientboundSetEquipmentPacket packet) {
        if (tracks(packet.getEntity())) {
            for (Pair<EquipmentSlot, ItemStack> slot : packet.getSlots()) {
                equipment(packet.getEntity(), slot.getFirst().ordinal(),
                        new EquipmentEntry(slot.getFirst(), slot.getSecond()));
            }
        }
    }

    private void onSetPassengers(ClientboundSetPassengersPacket packet) {
        if (tracks(packet.getVehicle())) {
            passengers(packet.getVehicle(), packet.getPassengers());
        }
    }

    private void onSetLink(ClientboundSetEntityLinkPacket packet) {
        if (tracks(packet.getSourceId())) {
            leash(packet.getSourceId(), packet.getDestId());
        }
    }

    private void onTeleport(ClientboundTeleportEntityPacket packet) {
        EntityPos current = positionOf(packet.id());
        if (current != null) {
            PositionMoveRotation base = new PositionMoveRotation(
                    new Vec3(current.x(), current.y(), current.z()), Vec3.ZERO, current.yRot(), current.xRot());
            applyAbsolute(packet.id(), PositionMoveRotation.calculateAbsolute(base, packet.change(),
                    packet.relatives()));
        }
    }

    private void onPositionSync(ClientboundEntityPositionSyncPacket packet) {
        if (tracks(packet.id())) {
            applyAbsolute(packet.id(), packet.values());
        }
    }

    /**
     * Apply a relative move ({@code ClientboundMoveEntityPacket}, the common walk update) keyed by the entity id
     * the tee read from the packet's non-public field. A relative move is a short delta in 1/4096 of a block off
     * the last sent base, so it is resolved against the current accumulated position (vanilla's VecDeltaCodec).
     */
    public void onMove(int id, ClientboundMoveEntityPacket move) {
        EntityPos current = positionOf(id);
        if (current == null) {
            return;
        }
        double x = current.x();
        double y = current.y();
        double z = current.z();
        if (move.hasPosition()) {
            x = decodeAxis(current.x(), move.getXa());
            y = decodeAxis(current.y(), move.getYa());
            z = decodeAxis(current.z(), move.getZa());
        }
        float yRot = move.hasRotation() ? move.getYRot() : current.yRot();
        float xRot = move.hasRotation() ? move.getXRot() : current.xRot();
        reposition(id, chunkKey(x, z), new EntityPos(x, y, z, yRot, xRot));
    }

    private void applyAbsolute(int id, PositionMoveRotation values) {
        Vec3 position = values.position();
        reposition(id, chunkKey(position.x, position.z),
                new EntityPos(position.x, position.y, position.z, values.yRot(), values.xRot()));
    }

    private static long chunkKey(double x, double z) {
        return ChunkPos.asLong(Mth.floor(x) >> 4, Mth.floor(z) >> 4);
    }

    private static double decodeAxis(double base, short delta) {
        return delta == 0 ? base : (Math.round(base * 4096.0) + delta) / 4096.0;
    }
}
