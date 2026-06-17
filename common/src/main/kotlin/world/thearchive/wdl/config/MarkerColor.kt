package world.thearchive.wdl.config

// The marker-color palette backing the overlay CycleButton<MarkerColor> rows.
// Red, Violet, and Teal are our brand defaults; the rest is a curated subset of
// the Okabe-Ito colorblind-safe palette (Okabe & Ito 2008,
// jfly.uni-koeln.de/color/) kept as distinct alternatives. The full eight-hue
// Okabe-Ito set is overkill here: only three overlay roles take a color and
// never eight at once, so its near-duplicates of the brand colors (vermilion,
// orange, and the two blue-greens) are dropped. WHITE stands in for Okabe-Ito's
// neutral Black slot, which would vanish against dark minimap and overlay
// surfaces. Do not re-expand to the full set without a reason.
//
// Overlay config fields store a MarkerColor directly, so the CycleButton binds
// the enum with no RGB round-trip; consumers read rgb at use time (the outline
// renderer verbatim, the XaeroPlus highlight packed with a constant alpha byte).
internal enum class MarkerColor(
    val rgb: Int,
) {
    // Brand defaults.
    RED(0xDE0000),
    VIOLET(0x8A5CFF),
    TEAL(0x5BC0BE),

    // Curated Okabe-Ito alternatives.
    YELLOW(0xF0E442),
    BLUE(0x0072B2),
    REDDISH_PURPLE(0xCC79A7),
    WHITE(0xFFFFFF),
    ;

    companion object {
        // Each overlay row offers its own brand default followed by these four.
        // The other two roles' brand colors are intentionally left off, so
        // cycling a row never lands on another role's signature color.
        val ALTERNATIVES = listOf(YELLOW, BLUE, REDDISH_PURPLE, WHITE)
    }
}
