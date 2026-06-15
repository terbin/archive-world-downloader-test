package world.thearchive.wdl.update

import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.TextColor
import world.thearchive.wdl.capture.Notifier
import world.thearchive.wdl.config
import world.thearchive.wdl.render.Palette

internal const val WDL_MODRINTH_URL = "https://modrinth.com/mod/wdl"
internal const val WDL_CURSEFORGE_URL =
    "https://www.curseforge.com/minecraft/mc-mods/archive-world-downloader"

// UpdateBannerWidget deliberately does NOT respect showChatMessages: silencing
// chat must not hide affordances inside WDL's own screens.
internal object UpdateNotifier {
    fun maybeSendChat() {
        if (!config.display.notifications.checkForUpdates) return
        if (!config.display.notifications.showChatMessages) return
        if (UpdateCheck.chatShownThisLaunch) return
        val availability = UpdateCheck.available() ?: return
        UpdateCheck.markChatShown()
        with(Notifier) {
            buildChatMessage(availability.current, availability.latest).sendInfo()
        }
    }

    private fun buildChatMessage(
        current: String,
        latest: String,
    ): MutableComponent {
        val main =
            Component.translatable(
                "wdl.update.available",
                Semver.forDisplay(current),
                Semver.forDisplay(latest),
            )
        return Component
            .empty()
            .append(main)
            .append(Component.literal("  "))
            .append(linkComponent("wdl.update.link.modrinth", WDL_MODRINTH_URL))
            .append(Component.literal(" "))
            .append(linkComponent("wdl.update.link.curseforge", WDL_CURSEFORGE_URL))
    }

    private fun linkComponent(
        textKey: String,
        url: String,
    ): MutableComponent =
        Component.translatable(textKey).copy().withStyle { style ->
            style
                .withColor(TextColor.fromRgb(Palette.TEAL))
                .withUnderlined(true)
                .withClickEvent(ClickEvent(ClickEvent.Action.OPEN_URL, url))
                .withHoverEvent(HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(url)))
        }
}
