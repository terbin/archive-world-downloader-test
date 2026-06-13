package world.thearchive.wdl.mixin;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundAwardStatsPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.stats.Stat;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import world.thearchive.wdl.event.ChunkEvents;
import world.thearchive.wdl.event.SessionEvents;
import world.thearchive.wdl.capture.CaptureController;
import world.thearchive.wdl.storage.StatisticsStorable;
import world.thearchive.wdl.storage.StoragePipeline;

import java.util.HashMap;
import java.util.Map;

@Mixin(ClientPacketListener.class)
public class ClientPacketListenerMixin {
    @Inject(method = "handleAwardStats", at = @At("RETURN"))
    private void onStatistics(ClientboundAwardStatsPacket packet, CallbackInfo ci) {
        if (!CaptureController.INSTANCE.isCapturing()) return;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        // Copy stats on the network thread (under the packet handler) so the
        // IO-thread reader operates on an owned snapshot, not the live
        // Object2IntOpenHashMap. Avoids a CME during long drains.
        Object2IntMap<Stat<?>> live = player.getStats().stats;
        Map<Stat<?>, Integer> snapshot = new HashMap<>(live);
        StoragePipeline.INSTANCE.emit(new StatisticsStorable(player, snapshot));
    }

    // RETURN inject so vanilla has applied the packet's tag to the live BE
    // before we re-extract NBT. BlockEntity exposes no client-side callback
    // for in-place mutations - getUpdatePacket / getUpdateTag are both
    // server-side payload builders - so the packet handler is the only
    // chokepoint covering sign edits and other server-pushed BE updates.
    // Delegates to ChunkEvents.onBlockEntityLoad to reuse the SessionCache
    // coverage gate and the beehive promote-to-OPENED_GUI guard.
    @Inject(method = "handleBlockEntityData", at = @At("RETURN"))
    private void onBlockEntityData(ClientboundBlockEntityDataPacket packet, CallbackInfo ci) {
        if (!CaptureController.INSTANCE.isCapturing()) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        BlockEntity blockEntity = level.getBlockEntity(packet.getPos());
        if (blockEntity == null) return;
        ChunkEvents.onBlockEntityLoad(blockEntity, level);
    }

    // HEAD inject so Minecraft.getInstance().level still references the leaving
    // dimension's ClientLevel; handleRespawn replaces it with the new dimension's
    // level before returning. SessionEvents.onPreRespawn drains the leaving dimension's
    // SessionCache wrappers so the capture does not depend on the loaders skipping
    // per-chunk CHUNK_UNLOAD on dimension swap.
    @Inject(method = "handleRespawn", at = @At("HEAD"))
    private void onPreRespawn(ClientboundRespawnPacket packet, CallbackInfo ci) {
        SessionEvents.onPreRespawn();
    }

    // RETURN inject so Minecraft.getInstance().level has finished swapping
    // to the new dimension's ClientLevel (javap-verified on 1.21.4: handleRespawn
    // constructs the new ClientLevel and calls setLevel before the bytecode
    // RETURN). SessionEvents.onPostRespawn reads world.dimension() off it to pick
    // the right bucket and the right disk folder, then dispatches the seed
    // body to StoragePipeline's scope so the client thread doesn't block on
    // directory walks. Paired with the HEAD-side onPreRespawn drain above
    // so the leaving dimension flushes before the new dimension starts seeding.
    @Inject(method = "handleRespawn", at = @At("RETURN"))
    private void onPostRespawn(ClientboundRespawnPacket packet, CallbackInfo ci) {
        SessionEvents.onPostRespawn();
    }
}
