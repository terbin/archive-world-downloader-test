package world.thearchive.wdl.gui

import world.thearchive.wdl.mc
import kotlin.time.TimeSource
import kotlin.time.TimeSource.Monotonic.ValueTimeMark

// Drives the slow yaw spin while DownloadScreen is open. Wall-clock based so
// SP-paused worlds still rotate. Pitch stays at the player's last value; the
// mixin reads it from the live Camera each frame, so this object only owns
// yaw state.
object DownloadCameraPan {
    // Per-second yaw delta at panoramaSpeed = 1.0 (MC's default).
    // Effective rate scales linearly with the Accessibility slider.
    private const val DEG_PER_SECOND_AT_FULL: Float = 0.5f

    // Null when the screen is closed; non-null while it is open. The mixin
    // uses the null check as its gate (screen instanceof check would also
    // work but this avoids a class load on every Camera.setup call).
    private var baselineYaw: Float? = null
    private var startedAt: ValueTimeMark = TimeSource.Monotonic.markNow()

    internal fun onOpen(playerYaw: Float) {
        baselineYaw = playerYaw
        startedAt = TimeSource.Monotonic.markNow()
    }

    internal fun onClose() {
        baselineYaw = null
    }

    fun isActive(): Boolean = baselineYaw != null

    fun currentYaw(): Float {
        val base = baselineYaw ?: return 0f
        val scale =
            mc.options
                .panoramaSpeed()
                .get()
                .toFloat()
        val elapsedSeconds = startedAt.elapsedNow().inWholeNanoseconds.toFloat() / 1_000_000_000f
        // MC stores yaw unwrapped in many call sites; Camera.setRotation
        // tolerates any float and Mth.wrapDegrees is only needed for compares.
        return base + elapsedSeconds * DEG_PER_SECOND_AT_FULL * scale
    }
}
