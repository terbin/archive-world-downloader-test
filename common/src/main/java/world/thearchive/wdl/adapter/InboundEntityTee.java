package world.thearchive.wdl.adapter;

import com.mojang.logging.LogUtils;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import org.slf4j.Logger;

/**
 * The shared inbound entity packet tee: a Netty handler inserted before the connection's {@code
 * "packet_handler"} so it observes the same decoded inbound stream the client does, feeding the active
 * {@link EntityPacketCapture} the spawn and post-spawn packets it needs to reconstruct every non-player entity
 * independent of unload. It always forwards every packet unchanged, so it has zero effect on what the client
 * receives (it observes, it never consumes).
 *
 * <p>Anchored on {@code "packet_handler"}, which is added once per connection and never renamed or removed, so a
 * single insertion survives the login to configuration to play handler swaps (the inbound {@code "decoder"} /
 * {@code "inbound_config"} and {@code "bundler"} are torn down and recreated repeatedly across those switches,
 * {@code "packet_handler"} is not). Installed unconditionally at play-join: the capture mechanism is on by
 * default, and the tee no-ops whenever no capture is publishing an accumulator.
 *
 * <p>Runs on the Netty event-loop thread (the world state is applied later, on the main thread), so it treats
 * each packet as the source of truth at tee time and reads only the immutable, fully-materialized packet value
 * objects. Two reads are non-public and reachable only through a loader-specific
 * mechanism (a Fabric access widener, a NeoForge access transformer), so each per-loader plug supplies them:
 * the connection's channel and the relative-move packet's entity id.
 */
public abstract class InboundEntityTee extends ChannelInboundHandlerAdapter {
    protected static final Logger LOGGER = LogUtils.getLogger();
    private static final String NAME = "wdl_inbound_tee";

    /** The connection's Netty channel; the per-loader plug widens or transforms the non-public field. */
    protected abstract Channel channel(Connection connection);

    /** A relative-move packet's entity id; the per-loader plug widens or transforms the non-public field. */
    protected abstract int entityId(ClientboundMoveEntityPacket move);

    /**
     * Insert this tee into {@code connection}'s pipeline before {@code "packet_handler"}, once. Fail-soft: any
     * pipeline surprise is logged, never thrown, so it never disrupts the connection.
     */
    protected final void installInto(Connection connection) {
        try {
            ChannelPipeline pipeline = channel(connection).pipeline();
            if (pipeline.get("packet_handler") == null || pipeline.get(NAME) != null) {
                return; // not a configured play pipeline, or already installed
            }
            pipeline.addBefore("packet_handler", NAME, this);
            LOGGER.info("inbound entity tee installed on the play connection");
        } catch (RuntimeException e) {
            LOGGER.warn("could not install the inbound entity tee", e);
        }
    }

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) {
        EntityPacketCapture capture = EntityPacketCapture.active();
        if (capture != null && message instanceof Packet<?> packet) {
            try {
                route(packet, capture);
            } catch (RuntimeException e) {
                LOGGER.warn("inbound entity tee inspection failed (the packet is still delivered)", e);
            }
        }
        context.fireChannelRead(message); // always forward: the tee observes, it never consumes
    }

    private void route(Packet<?> packet, EntityPacketCapture capture) {
        // The inbound bundler packs a delimited run of packets into one ClientboundBundlePacket before
        // packet_handler; the per-packet split happens later, at the listener (handleBundlePacket). Entity spawn
        // pairing data is bundled, so unwrap one level or the AddEntity and friends sit inside a wrapper (bundles
        // do not nest, so one level is enough).
        if (packet instanceof ClientboundBundlePacket bundle) {
            for (Packet<?> sub : bundle.subPackets()) {
                try {
                    route(sub, capture);
                } catch (RuntimeException e) {
                    // Per-sub-packet isolation: one throwing sub-packet must not drop the rest of the
                    // bundle. Bundles carry the spawn pairing data, so a dropped spawn would silently lose the
                    // entity and every later packet for its id; the rest of the bundle is still routed.
                    LOGGER.warn("inbound entity tee: a bundled sub-packet failed (rest of bundle still routed)", e);
                }
            }
        } else if (packet instanceof ClientboundMoveEntityPacket move) {
            // A relative move's entity id has no public getter, so the capture cannot read it; pass the loader's
            // widened or transformed field. Every other entity packet exposes its id publicly.
            capture.onMove(entityId(move), move);
        } else {
            capture.accept(packet);
        }
    }
}
