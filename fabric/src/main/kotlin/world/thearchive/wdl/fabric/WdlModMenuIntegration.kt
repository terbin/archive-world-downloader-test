package world.thearchive.wdl.fabric

import com.terraformersmc.modmenu.api.ConfigScreenFactory
import com.terraformersmc.modmenu.api.ModMenuApi
import net.fabricmc.api.EnvType
import net.fabricmc.api.Environment
import net.minecraft.client.gui.screens.Screen
import world.thearchive.wdl.gui.config.ConfigScreen

@Environment(EnvType.CLIENT)
class WdlModMenuIntegration : ModMenuApi {
    override fun getModConfigScreenFactory() =
        ConfigScreenFactory { parent: Screen? ->
            ConfigScreen(parent)
        }
}
