package world.thearchive.wdl.render

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.config
import world.thearchive.wdl.config.WdlConfig.Display.HudPosition.Anchor
import world.thearchive.wdl.storage.StoragePipeline
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val FADE_TAIL: Duration = 500.milliseconds

internal enum class Phase { QUIET, ACTIVE, SAVE, DONE }

internal enum class Mode { COMPACT, DETAILED }

internal data class ScreenPos(
    val x: Int,
    val y: Int,
)

internal fun resolvePhase(now: Instant): Phase? {
    if (CaptureController.isCapturing) {
        if (CaptureController.isStopping) return Phase.SAVE
        return if (StoragePipeline.withinFraction > 0f) Phase.ACTIVE else Phase.QUIET
    }
    val doneStart = StoragePipeline.doneLingerStartedAt ?: return null
    val linger = now - doneStart
    val window = config.display.hudStyle.doneLingerSeconds.seconds
    if (linger <= window + FADE_TAIL) return Phase.DONE
    return null
}

internal fun computeFade(
    phase: Phase,
    now: Instant,
): Float {
    if (phase != Phase.DONE) return 1f
    val doneStart = StoragePipeline.doneLingerStartedAt ?: return 1f
    val linger = now - doneStart
    val window = config.display.hudStyle.doneLingerSeconds.seconds
    return when {
        linger <= window -> {
            1f
        }

        linger <= window + FADE_TAIL -> {
            val fadeFraction = (linger - window).inWholeMilliseconds.toFloat() / FADE_TAIL.inWholeMilliseconds.toFloat()
            (1f - fadeFraction).coerceIn(0f, 1f)
        }

        else -> {
            0f
        }
    }
}

internal fun computeHeight(
    phase: Phase,
    mode: Mode,
): Int =
    with(HudMetrics) {
        when (mode) {
            Mode.COMPACT -> {
                when (phase) {
                    Phase.QUIET, Phase.DONE -> PADDING_Y + GLYPH_HEIGHT + PADDING_Y
                    Phase.ACTIVE, Phase.SAVE -> PADDING_Y + LINE_HEIGHT + LINE_HEIGHT + PADDING_Y
                }
            }

            Mode.DETAILED -> {
                when (phase) {
                    Phase.QUIET, Phase.DONE -> PADDING_Y + 3 * LINE_HEIGHT + GLYPH_HEIGHT + PADDING_Y
                    Phase.ACTIVE, Phase.SAVE -> PADDING_Y + 4 * LINE_HEIGHT + GLYPH_HEIGHT + BAR_GAP + BAR_HEIGHT + PADDING_Y
                }
            }
        }
    }

internal fun resolvePosition(
    mc: Minecraft,
    context: GuiGraphics,
    width: Int,
    height: Int,
): ScreenPos {
    val pos = config.display.hudPosition
    val screenWidth = context.guiWidth()
    val screenHeight = context.guiHeight()
    val anchorX =
        when (pos.anchor) {
            Anchor.TOP_LEFT, Anchor.MID_LEFT, Anchor.BOTTOM_LEFT -> 0
            Anchor.TOP_CENTER, Anchor.MID_CENTER -> (screenWidth - width) / 2
            Anchor.TOP_RIGHT, Anchor.MID_RIGHT, Anchor.BOTTOM_RIGHT -> screenWidth - width
        }
    val anchorY =
        when (pos.anchor) {
            Anchor.TOP_LEFT, Anchor.TOP_CENTER, Anchor.TOP_RIGHT -> 0
            Anchor.MID_LEFT, Anchor.MID_CENTER, Anchor.MID_RIGHT -> (screenHeight - height) / 2
            Anchor.BOTTOM_LEFT, Anchor.BOTTOM_RIGHT -> screenHeight - height
        }
    val maxX = (screenWidth - width).coerceAtLeast(0)
    val maxY = (screenHeight - height).coerceAtLeast(0)
    val finalX = (anchorX + pos.offsetX).coerceIn(0, maxX)
    val finalY = (anchorY + pos.offsetY).coerceIn(0, maxY)
    return ScreenPos(finalX, avoidBossBar(mc, finalX, finalY, width, screenWidth, screenHeight, maxY))
}

// Vanilla boss bars stack at top center (182px wide, from y=12, +19 per bar, capped
// near screenHeight/3). When an active bar would sit under the HUD, drop the HUD below the
// stack so the chunk/timer line stops colliding with the boss name (e.g. a wither bar).
private fun avoidBossBar(
    mc: Minecraft,
    x: Int,
    y: Int,
    width: Int,
    screenWidth: Int,
    screenHeight: Int,
    maxY: Int,
): Int {
    val barCount = mc.gui.bossOverlay.events.size
    if (barCount == 0) return y
    val barLeft = screenWidth / 2 - 91
    val barRight = screenWidth / 2 + 91
    val overlapsX = x < barRight && x + width > barLeft
    if (!overlapsX) return y
    val barBottom = (12 + barCount * 19).coerceAtMost(screenHeight / 3 + 19)
    if (y >= barBottom) return y
    return (barBottom + HudMetrics.BOSSBAR_GAP).coerceAtMost(maxY)
}

internal fun computePercent(): Float {
    val withinFraction = StoragePipeline.withinFraction
    if (withinFraction > 0f) return withinFraction
    if (CaptureController.isStopping) {
        val emitted = StoragePipeline.emittedAtStop
        if (emitted > 0) return (StoragePipeline.consumedCount.toFloat() / emitted).coerceAtMost(1f)
    }
    return 0f
}

internal fun computeElapsed(phase: Phase): Duration {
    val start = SessionStatistics.startedAt ?: return Duration.ZERO
    val now = Clock.System.now()
    return when (phase) {
        Phase.DONE -> {
            val doneStart = StoragePipeline.doneLingerStartedAt
            if (doneStart != null) (doneStart - start).coerceAtLeast(Duration.ZERO) else Duration.ZERO
        }

        Phase.SAVE -> {
            val stopStart = StoragePipeline.stoppingStartedAt
            if (stopStart != null) {
                (stopStart - start).coerceAtLeast(Duration.ZERO)
            } else {
                (now - start).coerceAtLeast(Duration.ZERO)
            }
        }

        else -> {
            (now - start).coerceAtLeast(Duration.ZERO)
        }
    }
}
