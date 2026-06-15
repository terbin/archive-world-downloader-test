package world.thearchive.wdl.update

import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.network.chat.Component
import org.apache.logging.log4j.LogManager
import world.thearchive.wdl.render.Palette
import java.net.URI

internal class UpdateBannerWidget(
    x: Int,
    y: Int,
    w: Int,
    h: Int,
    private val current: String,
    private val latest: String,
    private val closeFromParent: () -> Unit,
) : AbstractWidget(x, y, w, h, Component.translatable("wdl.update.available", current, latest)) {
    companion object {
        private val log = LogManager.getLogger("wdl.update")
        const val HEIGHT: Int = 22
        private const val FOREGROUND_AMBER: Int = 0xFF000000.toInt() or Palette.AMBER
        private const val FOREGROUND_PROSE: Int = 0xFF000000.toInt() or Palette.IVORY
        private const val FOREGROUND_PILL: Int = 0xFF000000.toInt() or Palette.TEAL
        private const val FOREGROUND_PILL_HOVER: Int = 0xFFFFFFFF.toInt()
        private const val FOREGROUND_DISMISS: Int = 0xFF000000.toInt() or Palette.GRAY
        private const val FOREGROUND_DISMISS_HOVER: Int = 0xFFFFFFFF.toInt()
        private const val BACKGROUND_FILL: Int = 0x40000000
        private const val BORDER: Int = (0x80 shl 24) or Palette.AMBER
        private const val WARN_ICON = "⚠ "
        private const val DISMISS_GLYPH = "×"
    }

    private val mainText: String = Component.translatable("wdl.update.available", current, latest).string
    private val modrinthLabel: String = Component.translatable("wdl.update.link.modrinth").string
    private val curseforgeLabel: String = Component.translatable("wdl.update.link.curseforge").string
    private val modrinthTooltip: Component = Component.literal(WDL_MODRINTH_URL)
    private val curseforgeTooltip: Component = Component.literal(WDL_CURSEFORGE_URL)

    private var modrinthX0 = 0
    private var modrinthX1 = 0
    private var curseforgeX0 = 0
    private var curseforgeX1 = 0
    private var dismissX0 = 0
    private var dismissX1 = 0
    private var modrinthShown = false
    private var curseforgeShown = false

    override fun renderWidget(
        context: GuiGraphics,
        mouseX: Int,
        mouseY: Int,
        partial: Float,
    ) {
        val font = Minecraft.getInstance().font
        context.fill(x, y, x + width, y + height, BACKGROUND_FILL)
        context.renderOutline(x, y, width, height, BORDER)
        val textY = y + (height - 9) / 2

        val iconWidth = font.width(WARN_ICON)
        context.drawString(font, WARN_ICON, x + 6, textY, FOREGROUND_AMBER)
        context.drawString(font, mainText, x + 6 + iconWidth, textY, FOREGROUND_PROSE)
        val messageWidth = iconWidth + font.width(mainText)

        // Reserve dismiss first so the pills can clamp against it.
        dismissX1 = x + width - 6
        dismissX0 = dismissX1 - font.width(DISMISS_GLYPH)
        val dismissColor = if (containsMouse(mouseX, mouseY, dismissX0, dismissX1)) FOREGROUND_DISMISS_HOVER else FOREGROUND_DISMISS
        context.drawString(font, DISMISS_GLYPH, dismissX0, textY, dismissColor)

        val gap = 6
        val pillsStart = x + 6 + messageWidth + gap * 2
        val pillsEnd = dismissX0 - gap
        val modrinthWidth = font.width(modrinthLabel)
        val curseforgeWidth = font.width(curseforgeLabel)
        modrinthShown = pillsStart + modrinthWidth <= pillsEnd
        curseforgeShown = modrinthShown &&
            pillsStart + modrinthWidth + gap + curseforgeWidth <= pillsEnd

        if (modrinthShown) {
            modrinthX0 = pillsStart
            modrinthX1 = modrinthX0 + modrinthWidth
            val hovered = containsMouse(mouseX, mouseY, modrinthX0, modrinthX1)
            val color = if (hovered) FOREGROUND_PILL_HOVER else FOREGROUND_PILL
            context.drawString(font, modrinthLabel, modrinthX0, textY, color)
            context.fill(modrinthX0, textY + 9, modrinthX1, textY + 10, color)
            if (hovered) showTooltip(modrinthTooltip)
        }
        if (curseforgeShown) {
            curseforgeX0 = modrinthX1 + gap
            curseforgeX1 = curseforgeX0 + curseforgeWidth
            val hovered = containsMouse(mouseX, mouseY, curseforgeX0, curseforgeX1)
            val color = if (hovered) FOREGROUND_PILL_HOVER else FOREGROUND_PILL
            context.drawString(font, curseforgeLabel, curseforgeX0, textY, color)
            context.fill(curseforgeX0, textY + 9, curseforgeX1, textY + 10, color)
            if (hovered) showTooltip(curseforgeTooltip)
        }
    }

    override fun onClick(
        mouseX: Double,
        mouseY: Double,
    ) {
        val mx = mouseX.toInt()
        val my = mouseY.toInt()
        when {
            modrinthShown && containsMouse(mx, my, modrinthX0, modrinthX1) -> {
                openUrl(WDL_MODRINTH_URL)
            }

            curseforgeShown && containsMouse(mx, my, curseforgeX0, curseforgeX1) -> {
                openUrl(WDL_CURSEFORGE_URL)
            }

            containsMouse(mx, my, dismissX0, dismissX1) -> {
                UpdateCheck.dismissBanner()
                closeFromParent()
            }
        }
    }

    private fun openUrl(url: String) {
        try {
            Util.getPlatform().openUri(URI.create(url))
        } catch (e: Exception) {
            log.warn("Failed to open URL {}", url, e)
        }
    }

    private fun showTooltip(tooltip: Component) {
        Minecraft.getInstance().screen?.setTooltipForNextRenderPass(tooltip)
    }

    private fun containsMouse(
        mouseX: Int,
        mouseY: Int,
        x0: Int,
        x1: Int,
    ): Boolean = mouseX in x0..x1 && mouseY in y..(y + height)

    override fun updateWidgetNarration(builder: NarrationElementOutput) {
        defaultButtonNarrationText(builder)
    }
}
