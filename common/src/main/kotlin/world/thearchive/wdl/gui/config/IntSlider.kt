package world.thearchive.wdl.gui.config

import net.minecraft.client.gui.components.AbstractSliderButton
import net.minecraft.network.chat.Component
import net.minecraft.util.Mth

// AbstractSliderButton stores its position as a double in [0, 1]. The
// parent constructor needs the initial slider position; toSliderValue
// computes it from the initial int before super() runs.
internal class IntSlider(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
    private val min: Int,
    private val max: Int,
    initial: Int,
    private val format: (Int) -> Component,
    private val onValueChanged: (Int) -> Unit,
) : AbstractSliderButton(x, y, width, height, format(initial), toSliderValue(initial, min, max)) {
    init {
        updateMessage()
    }

    private val current: Int
        get() {
            val span = (max - min).toDouble()
            return Mth.clamp(Math.round(min + value * span).toInt(), min, max)
        }

    override fun updateMessage() {
        message = format(current)
    }

    override fun applyValue() {
        onValueChanged(current)
    }

    companion object {
        private fun toSliderValue(
            value: Int,
            min: Int,
            max: Int,
        ): Double = if (max == min) 0.0 else (value - min).toDouble() / (max - min)
    }
}
