package world.thearchive.wdl.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import world.thearchive.wdl.event.ChunkEvents;

@Mixin(LevelChunk.class)
public class LevelChunkMixin {

    // Fires for every block entity added to the chunk's blockEntities map - chunk packet receipt,
    // player placement via setBlockState, anything else routing through setBlockEntity.
    // Lets ChunkEvents.onBlockEntityLoad refresh the wrapper's snapshot live, so placements
    // after chunk load reach the save even on dimension-swap (which never fires
    // CHUNK_UNLOAD for the leaving dimension's chunks).
    @ModifyExpressionValue(
        method = "setBlockEntity",
        at = @At(value = "INVOKE", target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")
    )
    private Object wdl$onLoadBlockEntity(Object removedBlockEntity, BlockEntity blockEntity) {
        LevelChunk self = (LevelChunk)(Object)this;
        if (blockEntity != null && blockEntity != removedBlockEntity && self.getLevel() instanceof ClientLevel level) {
            ChunkEvents.onBlockEntityLoad(blockEntity, level);
        }
        return removedBlockEntity;
    }

    // Single chokepoint for every BE-drop path: block-break, blockstate replaced with a
    // non-BE kind, and setBlockEntity called with a different-kind BE all route through
    // removeBlockEntity before vanilla touches the chunk map. Without eviction the stream
    // would keep the now-orphan observation alive and the save would write BE NBT for a
    // position whose blockstate no longer hosts a block entity.
    @Inject(method = "removeBlockEntity", at = @At("HEAD"))
    private void wdl$onRemoveBlockEntity(BlockPos blockPos, CallbackInfo ci) {
        LevelChunk self = (LevelChunk)(Object)this;
        if (self.getLevel() instanceof ClientLevel level) {
            ChunkEvents.onBlockEntityRemove(level, blockPos);
        }
    }
}
