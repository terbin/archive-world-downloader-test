package world.thearchive.wdl.compat.xaeroplus

import world.thearchive.wdl.config

// internal works: @JvmStatic on an internal object exposes the JVM-static
// methods to same-module Java callers without name mangling. Do NOT narrow
// to private, since XaeroPlusBinding.java holds a method reference to
// highlightColor.
internal object XaeroPlusConfig {
    // Alpha 100/255 (~39%) drives the translucency of the chunk-highlight tint
    // drawn over XaeroPlus's minimap and worldmap. Constant: the user picks the
    // hue from the MarkerColor palette, opacity is not exposed.
    private const val HIGHLIGHT_ALPHA = 0x64

    @JvmStatic
    fun highlightColor(): Int = (HIGHLIGHT_ALPHA shl 24) or config.display.overlays.xaeroPlusHighlightColor.rgb
}
