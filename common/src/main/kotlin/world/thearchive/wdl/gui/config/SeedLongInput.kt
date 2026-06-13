package world.thearchive.wdl.gui.config

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.EditBox
import net.minecraft.network.chat.Component
import net.minecraft.world.level.levelgen.WorldOptions

// OptionInstance.IntRange is int-only; world seeds use the full long range.
// This EditBox subclass routes each keystroke through WorldOptions.parseSeed
// (the same function vanilla CreateWorldScreen uses) and stages the result
// on every parseable input. A numeric string parses as a long, any other
// non-empty string is hashed to a long via String.hashCode, and an empty
// string returns OptionalLong.empty and stages nothing, leaving the prior
// staged value in place.
//
// Per-keystroke staging avoids the focus-loss flush that previously bridged
// focus-on-parent and disk-write: focus lives at the OptionsList, never on
// the EditBox, so clicking Save and Done or pressing ESC never fires
// setFocused(false). Staging on the responder means the typed value reaches
// the dirty-check confirm screen and the save path without a separate flush.
internal class SeedLongInput(
    initial: Long,
    width: Int = DEFAULT_WIDTH,
    onChange: (Long) -> Unit,
) : EditBox(
        Minecraft.getInstance().font,
        0,
        0,
        width,
        EDIT_BOX_HEIGHT,
        SEED_LABEL,
    ) {
    init {
        setMaxLength(SEED_MAX_LEN)
        setResponder { text -> WorldOptions.parseSeed(text).ifPresent { onChange(it) } }
        value = initial.toString()
    }

    companion object {
        private const val DEFAULT_WIDTH = 150
        private const val EDIT_BOX_HEIGHT = 20

        // Long.MIN_VALUE = -9223372036854775808 is 20 chars.
        private const val SEED_MAX_LEN = 20

        private val SEED_LABEL: Component = Component.translatable("wdl.config.world.generation.seed")
    }
}
