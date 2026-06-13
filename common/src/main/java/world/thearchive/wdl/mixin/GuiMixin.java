package world.thearchive.wdl.mixin;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import world.thearchive.wdl.render.CaptureHudOverlay;

@Mixin(Gui.class)
public class GuiMixin {

    @Inject(method = "render", at = @At("TAIL"))
    public void wdl$renderCaptureOverlay(GuiGraphics context, DeltaTracker tickCounter, CallbackInfo ci) {
        CaptureHudOverlay.INSTANCE.render(context);
    }
}
