package world.thearchive.wdl.capture

import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.TextColor
import world.thearchive.wdl.render.Palette

private val secondaryColor = TextColor.fromRgb(Palette.AMBER)

// The spread into Component.translatable is the standard interop bridge for
// MC's `vararg arguments: Object` API; chat is not a hot path, so the array copy
// is acceptable.
@Suppress("SpreadOperator")
internal fun translateHighlight(
    key: String,
    vararg arguments: Any,
): MutableComponent {
    val styled =
        arguments
            .map { element ->
                if (element is Component) {
                    if (element.style.color != null) {
                        element
                    } else {
                        element.copy().withStyle { style ->
                            style.withColor(secondaryColor)
                        }
                    }
                } else {
                    Component.literal(element.toString()).withStyle { style ->
                        style.withColor(secondaryColor)
                    }
                }
            }.toTypedArray()
    return Component.translatable(key, *styled)
}

internal fun countPhrase(
    count: Int,
    singularKey: String,
    pluralKey: String,
): MutableComponent {
    val singular = count == 1
    val argument = if (singular) count.toString() else "%,d".format(count)
    return Component.translatable(if (singular) singularKey else pluralKey, argument)
}
