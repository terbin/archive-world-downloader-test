package world.thearchive.wdl.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import world.thearchive.wdl.event.InteractionEvents;

@Mixin(MultiPlayerGameMode.class)
public class MultiPlayerGameModeMixin {

    /**
     * Shadow of {@code MultiPlayerGameMode.minecraft} (private final
     * Minecraft on the target class) so the {@code @Inject} methods below
     * can reach {@code minecraft.level} without an extra
     * {@code Minecraft.getInstance()} call per callback. This is the
     * canonical "field shadow for callback access" pattern: no
     * {@code @Mutable} (read-only by intent), no {@code @Accessor} (we are
     * inside the mixed-in class via {@code @Mixin}, not a separate accessor
     * interface), no {@code @Redirect} (we observe the interactions, not
     * alter them). It is the only {@code @Shadow} / {@code @Accessor} /
     * {@code @Invoker} / {@code @Mutable} in the entire mixin tree; the
     * other seven mixins use pure {@code @Inject} without reaching
     * package-private state. {@code @Final} mirrors vanilla's modifier; the
     * field has been stable for years so version-volatility is low.
     */
    @Final
    @Shadow
    private Minecraft minecraft;

    /**
     * Fires InteractionEvents.onInteractBlock at HEAD of useItemOn, before MC's reach /
     * cooldown / permission checks and before the server acknowledges the
     * interaction. Downstream DataInjectionHandler optimistically writes the
     * predicted block entity state (chiseled bookshelf book swap, jukebox disc insert)
     * at this point; the optimistic-write caveat is documented in detail at
     * DataInjectionHandler.onChiseledBookshelfInteract.
     *
     * Sub-angle-C invariant: assumes MC's client-side prediction stays aligned
     * with the mod's predicted writes. A future MC version that changes
     * when/whether client-side prediction rolls back on server rejection (or
     * adds new rejection paths the mod does not mirror) would silently desync
     * the saved block entity from the synced blockstate. Reverify per MC bump.
     */
    @Inject(method = "useItemOn", at = @At("HEAD"))
    public void interactBlockHead(final LocalPlayer player, final InteractionHand hand, final BlockHitResult hitResult, final CallbackInfoReturnable<InteractionResult> cir) {
        if (minecraft.level == null) return;
        InteractionEvents.onInteractBlock(minecraft.level, hitResult, player, hand);
    }

    @Inject(method = "interact", at = @At("HEAD"))
    public void interactEntityHead(Player player, Entity entity, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        if (minecraft.level == null) return;
        InteractionEvents.onInteractEntity(entity);
    }
}
