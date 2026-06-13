package world.thearchive.wdl.gui

import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.layouts.GridLayout
import net.minecraft.client.gui.layouts.LinearLayout
import net.minecraft.client.gui.screens.PauseScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.TextColor
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.gui.config.ConfigScreen
import world.thearchive.wdl.mc
import world.thearchive.wdl.render.Palette

// Built once per GameMenuScreen init and refreshed from the tick because
// isCapturing can flip while the menu stays open. Cleared on screen removal
// so the per-tick refresh can short-circuit when no menu is showing.
private var menuButton: Button? = null

// Pre-built menu button labels keyed by the three isCapturing/isStopping
// states. Pause-menu tick fires refreshMenuButton at 20 Hz; the label
// only changes on state transitions, so a precomputed Component per
// state drops the per-tick translatable + style-lambda allocation to
// zero in steady state.
private val LABEL_SAVING: Component = styleAmber("wdl.gui.escape.button.saving")
private val LABEL_FINISH: Component = styleAmber("wdl.gui.escape.button.finish_download")
private val LABEL_DOWNLOAD: Component = styleAmber("wdl.gui.escape.button.download_this_world")

private fun styleAmber(key: String): Component = Component.translatable(key).withStyle { it.withColor(TextColor.fromRgb(Palette.AMBER)) }

private fun menuButtonLabel(): Component =
    if (!CaptureController.isCapturing) {
        LABEL_DOWNLOAD
    } else if (CaptureController.isStopping) {
        LABEL_SAVING
    } else {
        LABEL_FINISH
    }

internal fun onPauseScreenInit(adder: GridLayout.RowHelper) {
    // Route at click time, not build time: 'isCapturing' can flip while the
    // menu stays open, so the wrong handler would fire on a stale label.
    val mainButton =
        Button
            .builder(menuButtonLabel()) {
                if (CaptureController.isCapturing) {
                    CaptureController.stop()
                    mc.setScreen(null)
                } else {
                    mc.setScreen(DownloadScreen)
                }
            }.width(178)
            .build()
    mainButton.active = !(CaptureController.isCapturing && CaptureController.isStopping)

    val configShortcut =
        Button
            .builder(Component.literal("...")) {
                mc.setScreen(ConfigScreen(mc.screen))
            }.tooltip(Tooltip.create(Component.translatable("wdl.gui.escape.button.config_shortcut.tooltip")))
            .width(20)
            .build()

    val row = LinearLayout.horizontal().spacing(4)
    row.addChild(mainButton)
    row.addChild(configShortcut)
    row.arrangeElements()

    menuButton = mainButton
    adder.addChild(row, 2)
}

internal fun refreshMenuButton() {
    val button = menuButton ?: return
    button.message = menuButtonLabel()
    button.active = !(CaptureController.isCapturing && CaptureController.isStopping)
}

// The menu reset must fire regardless of capture state: the PauseScreen
// can close while isCapturing is false (the config-shortcut path on the
// pause menu), and the next pause then needs a freshly-built button.
internal fun onPauseScreenRemoved(screen: Screen) {
    if (screen is PauseScreen) menuButton = null
}
