package world.thearchive.wdl.mixin;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Read and write access to {@link AbstractHorse}'s backing inventory. The saddle and a
 * chested horse's contents live only in this field, and on the client it is
 * never populated: the horse screen menu binds a detached SimpleContainer
 * (ClientPacketListener.handleHorseScreenOpen), so the entity's own inventory
 * stays empty and addAdditionalSaveData serializes no SaddleItem and an empty
 * Items list. The field is replaced on screen close with a container mirrored
 * from the open menu's horse-side slots. A setter rather than in-place writes
 * because the client sizes a chested horse's inventory at the chestless size,
 * too small to index the chest slots.
 */
@Mixin(AbstractHorse.class)
public interface WdlAbstractHorseAccessor {
    @Accessor("inventory")
    SimpleContainer getInventory();

    @Accessor("inventory")
    void setInventory(SimpleContainer inventory);
}
