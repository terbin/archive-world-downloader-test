package world.thearchive.wdl.fabric;

import io.netty.channel.Channel;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;

import world.thearchive.wdl.adapter.InboundEntityTee;

/**
 * The Fabric inbound entity tee: {@link InboundEntityTee}'s shared Netty plumbing plus the two non-public
 * reads it needs, made reachable by the Fabric access widener (the connection's channel and the relative-move
 * packet's entity id).
 */
final class FabricInboundEntityTee extends InboundEntityTee {
    private FabricInboundEntityTee() {}

    /** Insert the tee into the play connection, once. Called from the play-join hook. */
    static void install(Connection connection) {
        new FabricInboundEntityTee().installInto(connection);
    }

    @Override
    protected Channel channel(Connection connection) {
        return connection.channel; // widened in the access widener
    }

    @Override
    protected int entityId(ClientboundMoveEntityPacket move) {
        return move.entityId; // widened in the access widener
    }
}
