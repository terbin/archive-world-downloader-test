package world.thearchive.wdl.render

import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import world.thearchive.wdl.gui.ellipsize

internal fun drawLabelValue(
    context: GuiGraphics,
    font: Font,
    label: String,
    value: String,
    indentLeft: Int,
    contentRight: Int,
    y: Int,
    color: Int,
    withShadow: Boolean,
) {
    drawText(context, font, label, indentLeft, y, color, withShadow)
    drawRight(context, font, value, contentRight, y, color, withShadow)
}

internal fun drawRight(
    context: GuiGraphics,
    font: Font,
    text: String,
    rightEdge: Int,
    y: Int,
    color: Int,
    withShadow: Boolean,
) {
    drawText(context, font, text, rightEdge - font.width(text), y, color, withShadow)
}

internal fun drawText(
    context: GuiGraphics,
    font: Font,
    text: String,
    x: Int,
    y: Int,
    color: Int,
    withShadow: Boolean,
) {
    if (withShadow) {
        context.drawString(font, text, x, y, color)
    } else {
        context.drawString(font, text, x, y, color, false)
    }
}

internal fun drawBar(
    context: GuiGraphics,
    leftEdge: Int,
    y: Int,
    rightEdge: Int,
    percent: Float,
    background: Int,
    foreground: Int,
) {
    context.fill(leftEdge, y, rightEdge, y + HudMetrics.BAR_HEIGHT, background)
    val filled = leftEdge + ((rightEdge - leftEdge) * percent).toInt().coerceIn(0, rightEdge - leftEdge)
    if (filled > leftEdge) context.fill(leftEdge, y, filled, y + HudMetrics.BAR_HEIGHT, foreground)
}

internal fun drawBarRow(
    context: GuiGraphics,
    font: Font,
    leftEdge: Int,
    rightEdge: Int,
    y: Int,
    label: String,
    percent: Float,
    background: Int,
    foreground: Int,
    textColor: Int,
    withShadow: Boolean,
) {
    val rowHeight = HudMetrics.LINE_HEIGHT
    context.fill(leftEdge, y, rightEdge, y + rowHeight, background)
    val filled = leftEdge + ((rightEdge - leftEdge) * percent).toInt().coerceIn(0, rightEdge - leftEdge)
    if (filled > leftEdge) context.fill(leftEdge, y, filled, y + rowHeight, foreground)
    val percentText = "${(percent * 100).toInt()}%"
    val percentTextWidth = font.width(percentText)
    val labelMax = rightEdge - leftEdge - percentTextWidth - 8
    val truncatedLabel = font.ellipsize(label, labelMax)
    drawText(context, font, truncatedLabel, leftEdge + 3, y + 1, textColor, withShadow)
    drawRight(context, font, percentText, rightEdge - 3, y + 1, textColor, withShadow)
}

internal fun applyFade(
    argb: Int,
    fade: Float,
): Int {
    if (fade >= 1f) return argb
    if (fade <= 0f) return 0
    val a = ((argb ushr 24) and 0xFF).toFloat() * fade
    val ai = a.toInt().coerceIn(0, 255)
    return (ai shl 24) or (argb and 0xFFFFFF)
}

internal fun deriveBarBackground(panelArgb: Int): Int {
    val a = (panelArgb ushr 24) and 0xFF
    val r = (panelArgb ushr 16) and 0xFF
    val g = (panelArgb ushr 8) and 0xFF
    val b = panelArgb and 0xFF
    val lr = (r + ((255 - r) * 0.3f).toInt()).coerceAtMost(255)
    val lg = (g + ((255 - g) * 0.3f).toInt()).coerceAtMost(255)
    val lb = (b + ((255 - b) * 0.3f).toInt()).coerceAtMost(255)
    return (a shl 24) or (lr shl 16) or (lg shl 8) or lb
}
