package world.thearchive.wdl

import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.time.Duration

// Kotlin stdlib has no Boolean.toByte() extension. Used at every config-Boolean
// NBT encode site (CachedEntity, LevelDataStorable) so the extension earns
// its keep across the family despite being a one-liner.
internal fun Boolean.toByte(): Byte = if (this) 1 else 0

// Renders a duration as h:mm:ss once it reaches an hour, otherwise m:ss.
internal fun formatElapsedTime(d: Duration): String {
    val totalSeconds = d.inWholeSeconds
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

internal fun Long.toReadableByteCount(si: Boolean = true): String {
    val unit = if (si) 1000 else 1024
    if (this < unit) return "$this B"
    val exponent = (ln(toDouble()) / ln(unit.toDouble())).toInt()
    val prefix = (if (si) "kMGTPE" else "KMGTPE")[exponent - 1].toString() + if (si) "" else "i"
    // Locale.US so the decimal separator stays stable in the log lines this feeds.
    return String.format(Locale.US, "%.1f %sB", this / unit.toDouble().pow(exponent.toDouble()), prefix)
}
