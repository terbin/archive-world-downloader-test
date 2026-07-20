package world.thearchive.wdl.neoforge;

import io.netty.channel.Channel;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;

import world.thearchive.wdl.adapter.InboundEntityTee;

/**
 * The NeoForge inbound entity tee: {@link InboundEntityTee}'s shared Netty plumbing plus the two non-public
 * reads it needs, made reachable by the NeoForge access transformer (the connection's channel and the
 * relative-move packet's entity id).
 */
final class NeoForgeInboundEntityTee extends InboundEntityTee {
    private NeoForgeInboundEntityTee() {}

    /** Insert the tee into the play connection, once. Called from the play-join hook. */
    static void install(Connection connection) {
        new NeoForgeInboundEntityTee().installInto(connection);
    }

    @Override
    protected Channel channel(Connection connection) {
        return connection.channel; // access-transformed: net.minecraft.network.Connection channel
    }

    @Override
    protected int entityId(ClientboundMoveEntityPacket move) {
        return move.entityId; // access-transformed
    }
}
