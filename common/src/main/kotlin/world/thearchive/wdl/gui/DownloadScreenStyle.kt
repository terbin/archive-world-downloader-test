package world.thearchive.wdl.gui

import world.thearchive.wdl.render.Palette

internal const val TEXT_COLOR_ARGB = 0xFF000000.toInt() or Palette.IVORY // primary label text
internal const val HOVER_COLOR_ARGB = 0xFF000000.toInt() or Palette.AMBER_HOVER // hovered row + link
internal const val SUBTITLE_COLOR_ARGB = 0xFF000000.toInt() or Palette.GRAY // secondary subtitle text
internal const val ICON_ADVANCE = 20 // 16-px favicon + 4-px gap before the label
internal const val AMBER_COLOR_ARGB = 0xFF000000.toInt() or Palette.AMBER // interrupted chip + Recover base
internal const val AMBER_HOVER_ARGB = 0xFF000000.toInt() or Palette.AMBER_HOVER // brightened amber on Recover hover
internal const val CORRUPT_COLOR_ARGB = 0xFF000000.toInt() or Palette.RUST
internal const val TITLE_COLOR_ARGB = 0xFF000000.toInt() or Palette.AMBER // row heading color

// Right-column action glyph that replaces the white "open folder" text
// link. Dim gray at rest, brightens to HOVER_COLOR_ARGB on hover. Click
// opens the on-disk folder; tooltip surfaces the folder name + hidden
// metadata.
internal const val ARROW_GLYPH = "⬈"
