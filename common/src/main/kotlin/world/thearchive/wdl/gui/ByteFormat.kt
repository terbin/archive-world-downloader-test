package world.thearchive.wdl.gui

import java.util.Locale

internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kib = bytes / 1024.0
    if (kib < 1024) return trimUnit(kib, 0, "KiB")
    val mib = kib / 1024.0
    if (mib < 1024) return trimUnit(mib, 1, "MiB")
    return trimUnit(mib / 1024.0, 2, "GiB")
}

private fun trimUnit(
    value: Double,
    decimals: Int,
    unit: String,
): String {
    val s = String.format(Locale.ROOT, "%.${decimals}f", value)
    // drop a trailing .0 / .00 so "2.00 GB" reads "2 GB" and "1.50 MB" reads "1.5 MB"
    val trimmed = if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
    return "$trimmed $unit"
}
