package world.thearchive.wdl.capture

import net.minecraft.client.gui.components.toasts.SystemToast
import net.minecraft.client.gui.components.toasts.Toast
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.TextColor
import world.thearchive.wdl.capture.countPhrase
import world.thearchive.wdl.capture.translateHighlight
import world.thearchive.wdl.config
import world.thearchive.wdl.formatElapsedTime
import world.thearchive.wdl.log
import world.thearchive.wdl.mc
import world.thearchive.wdl.render.Palette
import java.io.File
import kotlin.time.Duration

internal object Notifier {
    private const val ERROR_COLOR = Palette.RUST

    internal fun sendInfo(
        translateKey: String,
        vararg arguments: Any,
    ) = translateHighlight(translateKey, *arguments).sendInfo()

    internal fun sendError(
        translateKey: String,
        vararg arguments: Any,
    ) = Component.translatable(translateKey, *arguments).sendError()

    private fun Component.sendInfoToast() {
        SystemToast
            .multiline(
                mc,
                SystemToast.SystemToastId.WORLD_BACKUP,
                Component.translatable("wdl.toast.title_complete"),
                this,
            ).addToast()
    }

    private fun Component.sendErrorToast() {
        SystemToast
            .multiline(
                mc,
                SystemToast.SystemToastId.WORLD_ACCESS_FAILURE,
                Component.translatable("wdl.toast.title_error"),
                this,
            ).addToast()
    }

    internal fun Component.sendInfo() {
        val tinted =
            (this as? MutableComponent)
                ?.takeIf { it.style.color == null }
                ?.withStyle { it.withColor(TextColor.fromRgb(Palette.IVORY)) }
                ?: this
        tinted.addMessage()
    }

    private fun Component.sendError() {
        log.error(string)
        val errorText =
            copy().withStyle {
                it.withColor(ERROR_COLOR)
            }

        errorText.addMessage()
        errorText.sendErrorToast()
    }

    private fun Component.addMessage() {
        if (!config.display.notifications.showChatMessages) return

        mc.execute {
            mc.gui.chat.addMessage(this)
        }
    }

    private fun Toast.addToast() {
        if (!config.display.notifications.showToasts) return

        mc.execute {
            mc.toastManager.addToast(this)
        }
    }

    internal fun sendDownloadStarted(name: String) {
        translateHighlight("wdl.chat.downloading", name).sendInfo()
    }

    internal fun sendDownloadDone(
        name: String,
        chunks: Int,
        entities: Int,
        containers: Int,
        dimensions: Set<String>,
        elapsed: Duration,
    ) {
        val chunksPhrase = countPhrase(chunks, "wdl.capture.chunk", "wdl.capture.chunks")
        val entitiesPhrase = countPhrase(entities, "wdl.capture.entity", "wdl.capture.entities")
        val containersPhrase = countPhrase(containers, "wdl.capture.container", "wdl.capture.containers")
        val elapsedText = formatElapsedTime(elapsed)
        val message =
            if (dimensions.size > 1) {
                translateHighlight(
                    "wdl.chat.downloaded_multi",
                    name,
                    dimensions.joinToString(", "),
                    chunksPhrase,
                    entitiesPhrase,
                    containersPhrase,
                    elapsedText,
                )
            } else {
                translateHighlight(
                    "wdl.chat.downloaded_single",
                    name,
                    chunksPhrase,
                    entitiesPhrase,
                    containersPhrase,
                    elapsedText,
                )
            }
        message.sendInfo()
    }

    internal fun sendSavedFolder(
        name: String,
        sessionRoot: File,
    ) {
        val link = clickPrompt("wdl.chat.click_to_open_save_folder", sessionRoot)
        translateHighlight("wdl.chat.saved_folder", name, link).sendInfo()
    }

    internal fun sendSavedZip(
        filename: String,
        savesDirectory: File,
    ) {
        val link = clickPrompt("wdl.chat.click_to_open_saves_folder", savesDirectory)
        translateHighlight("wdl.chat.saved_zip", filename, link).sendInfo()
    }

    internal fun sendBackupSaved(
        worldName: String,
        savesDirectory: File,
    ) {
        val link = clickPrompt("wdl.chat.click_to_open_saves_folder", savesDirectory)
        translateHighlight("wdl.chat.backup_saved", worldName, link).sendInfo()
    }

    // Click event scoped to the parenthetical so hovering the world name no
    // longer lights up the whole sentence as clickable, matching vanilla MC
    // chat-click convention.
    private fun clickPrompt(
        translateKey: String,
        target: File,
    ): MutableComponent =
        Component.translatable(translateKey).withStyle {
            it
                .withColor(TextColor.fromRgb(Palette.TEAL))
                .withUnderlined(true)
                .withClickEvent(ClickEvent(ClickEvent.Action.OPEN_FILE, target.path))
        }

    internal fun sendCompressedToast(
        chunks: Int,
        elapsed: Duration,
        zipName: String,
    ) {
        translateHighlight(
            "wdl.toast.body_compressed",
            countPhrase(chunks, "wdl.capture.chunk", "wdl.capture.chunks"),
            formatElapsedTime(elapsed),
            zipName,
        ).sendInfoToast()
    }

    internal fun sendUncompressedToast(
        name: String,
        chunks: Int,
        elapsed: Duration,
    ) {
        translateHighlight(
            "wdl.toast.body_uncompressed",
            countPhrase(chunks, "wdl.capture.chunk", "wdl.capture.chunks"),
            formatElapsedTime(elapsed),
            name,
        ).sendInfoToast()
    }
}
