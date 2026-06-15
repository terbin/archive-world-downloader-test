package world.thearchive.wdl.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import world.thearchive.wdl.event.ChunkEvents;
import world.thearchive.wdl.event.EntityEvents;

@Mixin(ClientLevel.class)
public class ClientLevelMixin {

    @Inject(method = "removeEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;onClientRemoval()V", shift = At.Shift.AFTER))
    public void onEntityRemovedInject(final int entityId, final Entity.RemovalReason removalReason, final CallbackInfo ci,
                                      @Local Entity entity) {
        EntityEvents.onEntityRemoved(entity, removalReason);
    }

    /**
     * Records every MapId the client renderer requests so MapDataStorable can
     * filter ClientLevel.allMapData down to those the player actually observed.
     *
     * Sub-angle-C invariant: this HEAD inject relies on ItemFrameEntityRenderer
     * (and a small set of map-renderer paths) being the dominant caller of
     * ClientLevel.getMapData; MapIDCollector documents the same. A future MC
     * version that adds a non-renderer caller (e.g. an inventory screen that
     * prefetches a map preview) would inflate the filter set and persist maps
     * the player never saw. Reverify per MC bump.
     */
    @Inject(method = "getMapData", at = @At("HEAD"))
    public void getMapStateInject(MapId id, CallbackInfoReturnable<MapItemSavedData> cir) {
        ChunkEvents.onMapStateGet(id);
    }
}
