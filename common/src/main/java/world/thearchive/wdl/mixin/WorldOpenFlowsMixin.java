package world.thearchive.wdl.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import world.thearchive.wdl.Wdl;

@Mixin(WorldOpenFlows.class)
public class WorldOpenFlowsMixin {

    @WrapOperation(method = "openWorldCheckWorldStemCompatibility",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/worldselection/WorldOpenFlows;askForBackup(Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;ZLjava/lang/Runnable;Ljava/lang/Runnable;)V"
            ))
    public void skipExperimentalWorldWarning(WorldOpenFlows instance, LevelStorageSource.LevelStorageAccess session, boolean customized, Runnable callback, Runnable onCancel, Operation<Void> original) {
        if (Wdl.getConfig().getWorld().getGeneration().getSkipExperimentalWorldWarning()) {
            callback.run();
        } else {
            original.call(instance, session, customized, callback, onCancel);
        }
    }
}
