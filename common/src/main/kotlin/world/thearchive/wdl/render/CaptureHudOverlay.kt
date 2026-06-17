package world.thearchive.wdl.render

import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.locale.Language
import net.minecraft.network.chat.Component
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.capture.countPhrase
import world.thearchive.wdl.config
import world.thearchive.wdl.formatElapsedTime
import world.thearchive.wdl.gui.ellipsize
import world.thearchive.wdl.mc
import world.thearchive.wdl.peekKey
import world.thearchive.wdl.storage.StoragePipeline
import kotlin.time.Clock
import kotlin.time.Duration

object CaptureHudOverlay {
    private const val TEXT_COLOR_ARGB = 0xFF000000.toInt() or Palette.IVORY
    private const val BAR_FOREGROUND_ARGB = 0xFF000000.toInt() or Palette.AMBER
    private const val SIGIL_RED_ARGB = 0xFFFF5555.toInt()
    private const val SIGIL_GRAY_ARGB = 0xFF666666.toInt()
    private const val SIGIL_DONE_ARGB = 0xFF000000.toInt() or Palette.TEAL
    private const val SIGIL_ACTIVE = "●"
    private const val SIGIL_DONE = "✔"

    // Per-frame allocation caches. The HUD render path runs at 60+ Hz but its
    // inputs (translation keys, counter values, elapsed seconds, stage label)
    // change at most a few times per second. Each cache holds the last input
    // alongside the resolved string and re-runs the formatter / translatable
    // resolve only on change. The Language singleton is compared by reference
    // identity so a /reload-driven language swap (Language.inject) busts the
    // language-coupled labels next frame without an explicit listener.
    private var cachedLanguage: Language? = null
    private var labelChunks: String = ""
    private var labelEntities: String = ""
    private var labelContainers: String = ""
    private var labelTime: String = ""
    private var labelStage: String = ""

    private val chunksFormatCache = NumberFormatCache()
    private val entitiesFormatCache = NumberFormatCache()
    private val containersFormatCache = NumberFormatCache()

    private var lastTimerSeconds: Long = Long.MIN_VALUE
    private var cachedTimer: String = ""

    private var lastCategoryKey: String? = null
    private var cachedCategoryLanguage: Language? = null
    private var cachedCategory: String = ""

    private var lastChunkPhraseCount: Int = Int.MIN_VALUE
    private var cachedChunkPhraseLanguage: Language? = null
    private var cachedChunkPhrase: String = ""

    private class NumberFormatCache {
        private var lastCount: Int = Int.MIN_VALUE
        private var lastFormat: String = ""

        fun get(count: Int): String {
            if (count == lastCount) return lastFormat
            lastCount = count
            lastFormat = "%,d".format(count)
            return lastFormat
        }
    }

    fun render(context: GuiGraphics) {
        if (mc.options.hideGui) return

        val now = Clock.System.now()
        val phase = resolvePhase(now) ?: return
        val mode = if (config.display.hudStyle.detailedHud || peekKey.isDown) Mode.DETAILED else Mode.COMPACT

        val font = mc.font
        val width = if (mode == Mode.DETAILED) HudMetrics.DETAILED_WIDTH else HudMetrics.COMPACT_WIDTH
        val height = computeHeight(phase, mode)
        val (px, py) = resolvePosition(mc, context, width, height)

        val fade = computeFade(phase, now)
        val panelArgb = applyFade(config.display.hudStyle.captureBarColor, fade)
        val barBackgroundArgb = applyFade(deriveBarBackground(config.display.hudStyle.captureBarColor), fade)
        val barForegroundArgb = applyFade(BAR_FOREGROUND_ARGB, fade)
        val textArgb = applyFade(TEXT_COLOR_ARGB, fade)
        val sigilArgb =
            applyFade(
                when (phase) {
                    Phase.QUIET, Phase.ACTIVE -> SIGIL_RED_ARGB
                    Phase.SAVE -> SIGIL_GRAY_ARGB
                    Phase.DONE -> SIGIL_DONE_ARGB
                },
                fade,
            )

        val showPanel = config.display.hudStyle.hudBackground
        if (showPanel) {
            context.fill(px, py, px + width, py + height, panelArgb)
        }
        renderShape(
            context,
            font,
            px,
            py,
            width,
            phase,
            mode,
            textArgb,
            barBackgroundArgb,
            barForegroundArgb,
            sigilArgb,
            withShadow = !showPanel,
        )
    }

    private fun renderShape(
        context: GuiGraphics,
        font: Font,
        x: Int,
        y: Int,
        width: Int,
        phase: Phase,
        mode: Mode,
        textColor: Int,
        barBackground: Int,
        barForeground: Int,
        accent: Int,
        withShadow: Boolean,
    ) {
        ensureLanguageCache()
        val sigil = if (phase == Phase.DONE) SIGIL_DONE else SIGIL_ACTIVE
        val snapshot = SessionStatistics.stopSnapshot
        val chunks = snapshot?.chunks ?: SessionStatistics.chunks.values.sumOf { it.size }
        val entities = snapshot?.entities ?: SessionStatistics.entities.size
        val containers = snapshot?.containers ?: SessionStatistics.containers.get()
        val timer = formatElapsedTimeMemoized(computeElapsed(phase))
        val percent = computePercent()
        val category = categoryLabel()

        val contentLeft = x + HudMetrics.PADDING_X
        val contentRight = x + width - HudMetrics.PADDING_X
        val rowY = y + HudMetrics.PADDING_Y

        when (mode) {
            Mode.COMPACT -> {
                renderShapeCompact(
                    context,
                    font,
                    sigil,
                    contentLeft,
                    contentRight,
                    rowY,
                    phase,
                    chunks,
                    timer,
                    percent,
                    category,
                    textColor,
                    accent,
                    barBackground,
                    barForeground,
                    withShadow,
                )
            }

            Mode.DETAILED -> {
                renderShapeDetailed(
                    context,
                    font,
                    sigil,
                    contentLeft,
                    contentRight,
                    rowY,
                    phase,
                    chunks,
                    entities,
                    containers,
                    timer,
                    percent,
                    category,
                    textColor,
                    accent,
                    barBackground,
                    barForeground,
                    withShadow,
                )
            }
        }
    }

    private fun renderShapeCompact(
        context: GuiGraphics,
        font: Font,
        sigil: String,
        contentLeft: Int,
        contentRight: Int,
        rowY: Int,
        phase: Phase,
        chunks: Int,
        timer: String,
        percent: Float,
        category: String,
        textColor: Int,
        accent: Int,
        barBackground: Int,
        barForeground: Int,
        withShadow: Boolean,
    ) {
        drawText(context, font, sigil, contentLeft, rowY, accent, withShadow)
        val sigilWidth = font.width(sigil)
        val chunkLabel = formatChunkPhrase(chunks)
        val chunksStart = contentLeft + sigilWidth + 4
        val timerWidth = font.width(timer)
        val chunkMax = contentRight - chunksStart - timerWidth - 4
        drawText(context, font, font.ellipsize(chunkLabel, chunkMax), chunksStart, rowY, textColor, withShadow)
        drawRight(context, font, timer, contentRight, rowY, textColor, withShadow)

        if (phase == Phase.ACTIVE || phase == Phase.SAVE) {
            drawBarRow(
                context,
                font,
                contentLeft,
                contentRight,
                rowY + HudMetrics.LINE_HEIGHT,
                category,
                percent,
                barBackground,
                barForeground,
                textColor,
                withShadow,
            )
        }
    }

    private fun renderShapeDetailed(
        context: GuiGraphics,
        font: Font,
        sigil: String,
        contentLeft: Int,
        contentRight: Int,
        rowY: Int,
        phase: Phase,
        chunks: Int,
        entities: Int,
        containers: Int,
        timer: String,
        percent: Float,
        category: String,
        textColor: Int,
        accent: Int,
        barBackground: Int,
        barForeground: Int,
        withShadow: Boolean,
    ) {
        val indent = contentLeft + 12
        var y = rowY
        drawText(context, font, sigil, contentLeft, y, accent, withShadow)
        drawLabelValue(context, font, labelChunks, chunksFormatCache.get(chunks), indent, contentRight, y, textColor, withShadow)
        y += HudMetrics.LINE_HEIGHT
        drawLabelValue(context, font, labelEntities, entitiesFormatCache.get(entities), indent, contentRight, y, textColor, withShadow)
        y += HudMetrics.LINE_HEIGHT
        drawLabelValue(
            context,
            font,
            labelContainers,
            containersFormatCache.get(containers),
            indent,
            contentRight,
            y,
            textColor,
            withShadow,
        )
        y += HudMetrics.LINE_HEIGHT
        drawLabelValue(context, font, labelTime, timer, indent, contentRight, y, textColor, withShadow)
        y += HudMetrics.LINE_HEIGHT

        if (phase == Phase.ACTIVE || phase == Phase.SAVE) {
            val percentText = "${(percent * 100).toInt()}%"
            drawText(context, font, labelStage, indent, y, textColor, withShadow)
            val labelWidth = font.width(labelStage)
            val categoryLeft = indent + labelWidth + 6
            val categoryMax = contentRight - categoryLeft - font.width(percentText) - 4
            drawText(context, font, font.ellipsize(category, categoryMax), categoryLeft, y, textColor, withShadow)
            drawRight(context, font, percentText, contentRight, y, textColor, withShadow)
            y += HudMetrics.LINE_HEIGHT + HudMetrics.BAR_GAP - 2
            drawBar(context, contentLeft, y, contentRight, percent, barBackground, barForeground)
        }
    }

    private fun ensureLanguageCache() {
        val current = Language.getInstance()
        if (cachedLanguage === current) return
        cachedLanguage = current
        labelChunks = Component.translatable("wdl.hud.label.chunks").string
        labelEntities = Component.translatable("wdl.hud.label.entities").string
        labelContainers = Component.translatable("wdl.hud.label.containers").string
        labelTime = Component.translatable("wdl.hud.label.time").string
        labelStage = Component.translatable("wdl.hud.label.stage").string
    }

    private fun formatElapsedTimeMemoized(elapsed: Duration): String {
        val seconds = elapsed.inWholeSeconds
        if (seconds == lastTimerSeconds) return cachedTimer
        lastTimerSeconds = seconds
        cachedTimer = formatElapsedTime(elapsed)
        return cachedTimer
    }

    private fun categoryLabel(): String {
        val key = StoragePipeline.lastStored?.category
        if (key == null) {
            lastCategoryKey = null
            cachedCategoryLanguage = null
            cachedCategory = ""
            return ""
        }
        val current = Language.getInstance()
        if (key == lastCategoryKey && current === cachedCategoryLanguage) return cachedCategory
        lastCategoryKey = key
        cachedCategoryLanguage = current
        cachedCategory = Component.translatable(key).string
        return cachedCategory
    }

    private fun formatChunkPhrase(count: Int): String {
        val current = Language.getInstance()
        if (count == lastChunkPhraseCount && current === cachedChunkPhraseLanguage) return cachedChunkPhrase
        lastChunkPhraseCount = count
        cachedChunkPhraseLanguage = current
        cachedChunkPhrase = countPhrase(count, "wdl.capture.chunk", "wdl.capture.chunks").string
        return cachedChunkPhrase
    }
}
