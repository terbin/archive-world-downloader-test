package world.thearchive.wdl.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.layouts.GridLayout;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import world.thearchive.wdl.event.ScreenEvents;

@Mixin(PauseScreen.class)
public class PauseScreenMixin {

    /**
     * Targets the single invokevirtual to Minecraft.isLocalServer inside
     * PauseScreen.createPauseMenu so the @Local GridLayout.RowHelper is already
     * allocated by the time onGameMenuScreenInitWidgets runs.
     *
     * Sub-angle-C invariant: javap-verified at MC 1.21.4 mapping hash 814163857
     * that createPauseMenu contains exactly one invokevirtual to
     * Minecraft.isLocalServer (bytecode offset 252). Mixin's default-ordinal
     * matches every call site and wdl.mixins.common.json sets defaultRequire=1,
     * so a future MC version that inserts an earlier isLocalServer call would
     * shift the injection upstream of the RowHelper allocation without failing
     * the build. On the next MC bump that breaks this assumption, pin an
     * explicit ordinal or switch to a more stable anchor (e.g. INVOKE
     * addRenderableWidget on a known button).
     */
    @Inject(method = "createPauseMenu", at = @At(
        value = "INVOKE",
        target = "Lnet/minecraft/client/Minecraft;isLocalServer()Z"
    ))
    public void onInitWidgets(final CallbackInfo ci,
                              @Local GridLayout.RowHelper adder) {
        ScreenEvents.onGameMenuScreenInitWidgets(adder);
    }
}
