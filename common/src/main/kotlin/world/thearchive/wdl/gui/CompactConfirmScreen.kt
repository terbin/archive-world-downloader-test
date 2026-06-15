package world.thearchive.wdl.gui

import it.unimi.dsi.fastutil.booleans.BooleanConsumer
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.MultiLineLabel
import net.minecraft.client.gui.screens.ConfirmScreen
import net.minecraft.network.chat.Component

// Defeats vanilla ConfirmScreen's clamp of button y to height/6 + 96, which
// strands the buttons near the bottom of tall windows while title and body
// stay pinned near the top. The override re-anchors buttons directly under
// the wrapped message at every scale.
internal class CompactConfirmScreen(
    callback: BooleanConsumer,
    title: Component,
    private val body: Component,
    yesLabel: Component,
    noLabel: Component,
) : ConfirmScreen(callback, title, body, yesLabel, noLabel) {
    override fun init() {
        super.init()
        val lineCount = MultiLineLabel.create(font, body, width - 50).lineCount
        // Mirrors private ConfirmScreen.titleTop(): ((height - messageHeight)/2 - 29).coerceIn(10, 80).
        val titleTop = ((height - lineCount * 9) / 2 - 29).coerceIn(10, 80)
        val buttonY = titleTop + 20 + lineCount * 9 + 20
        children().filterIsInstance<Button>().forEach { it.y = buttonY }
    }
}
