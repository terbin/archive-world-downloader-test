package world.thearchive.wdl.gui

import net.minecraft.client.gui.Font

private const val ELLIPSIS = "…"

internal fun Font.ellipsize(
    text: String,
    maxPx: Int,
): String {
    if (maxPx <= 0) return ""
    if (width(text) <= maxPx) return text
    val ellipsisWidth = width(ELLIPSIS)
    var result = text
    while (result.isNotEmpty() && width(result) + ellipsisWidth > maxPx) {
        result = result.dropLast(1)
    }
    return result + ELLIPSIS
}
