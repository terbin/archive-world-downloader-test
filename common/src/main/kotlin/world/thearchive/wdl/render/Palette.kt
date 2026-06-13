package world.thearchive.wdl.render

// Role contract; pick a role before adding a color.
// AMBER + AMBER_HOVER: brand and hot-action accent. Fixed across HUD progress
//   fill, chat highlights, screen chrome, and toast messages for cross-surface
//   cohesion.
// IVORY: primary text on a dark surface. Fixed for contrast safety against
//   user-chosen panel tints (HudStyle.captureBarColor).
// GRAY:  secondary text, subtitle, inactive chrome. Fixed.
// RUST:  destructive or error semantic signal. Fixed.
// TEAL:  info, link, or completion semantic signal. Fixed.
// Rule: theme roles (panel surface) on the game viewport get knobs in
// WdlConfig; brand accent, semantic state, text-on-surface, and screen chrome
// stay fixed.
//
// RGB-only tokens; consumers force 0xFF alpha at the draw site, matching the
// alpha contract on WdlConfig color knobs.
internal object Palette {
    const val AMBER: Int = 0xFFB84C
    const val TEAL: Int = 0x5BC0BE
    const val IVORY: Int = 0xF0EAD6
    const val GRAY: Int = 0xAAAAAA
    const val RUST: Int = 0xD04040
    const val AMBER_HOVER: Int = 0xFFD680
}
