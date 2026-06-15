package world.thearchive.wdl.mixin;

import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import world.thearchive.wdl.gui.DownloadCameraPan;

/**
 * Slowly rotates the rendering camera while DownloadScreen is open. Injects
 * at the tail of Camera.setup so the entity-derived yaw/pitch are already
 * applied, then overwrites yaw via the protected setRotation reached through
 * an @Invoker. Pitch is read back from the camera so the player's last
 * look-up/look-down survives the pan.
 *
 * F5 caveat: detached-camera position is computed inside setup() from the
 * original yaw, so third-person renders look mispositioned. Pause-menu route
 * cannot toggle camera mode, so the player is locked in whatever they had
 * before opening the screen; rare in F5 in practice.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {

    @Invoker("setRotation")
    abstract void wdl$invokeSetRotation(float yaw, float pitch);

    @Inject(method = "setup", at = @At("RETURN"))
    private void wdl$applyDownloadPan(BlockGetter level, Entity entity,
                                     boolean detached, boolean mirrored,
                                     float partialTick, CallbackInfo ci) {
        if (!DownloadCameraPan.INSTANCE.isActive()) return;
        Camera self = (Camera) (Object) this;
        wdl$invokeSetRotation(DownloadCameraPan.INSTANCE.currentYaw(), self.getXRot());
    }
}
