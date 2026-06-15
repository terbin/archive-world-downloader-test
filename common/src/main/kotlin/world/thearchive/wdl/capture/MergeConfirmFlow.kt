package world.thearchive.wdl.capture

import net.minecraft.network.chat.Component
import net.minecraft.network.chat.TextColor
import world.thearchive.wdl.config
import world.thearchive.wdl.gui.CompactConfirmScreen
import world.thearchive.wdl.gui.DownloadScreen
import world.thearchive.wdl.render.Palette
import world.thearchive.wdl.resolveContained
import world.thearchive.wdl.storage.WorldBackup

// Three-state probe of whether a typed name resolves to a valid save
// folder path and whether that path is currently occupied. InvalidName is
// a name that fails containment (escape attempt or unsanitisable);
// Absent resolves cleanly but has no existing folder; Present has a
// folder already on disk.
private sealed interface WorldExistence {
    data object InvalidName : WorldExistence

    data object Absent : WorldExistence

    data object Present : WorldExistence
}

private fun probeWorldExistence(potentialName: String): WorldExistence {
    val resolved =
        CaptureController.gateway.levelSource.baseDir
            .resolveContained(potentialName)
            ?: return WorldExistence.InvalidName
    return if (resolved.toFile().exists()) WorldExistence.Present else WorldExistence.Absent
}

// Returns true if potentialName triggered a popup (merge confirm or
// invalid-name error); the popup's yes branch resumes capture via
// start(..., confirmed=true). Returns false when the name is free for
// direct capture.
internal fun promptMergeIfExists(
    baseName: String,
    potentialName: String,
): Boolean =
    when (probeWorldExistence(potentialName)) {
        WorldExistence.InvalidName -> {
            Notifier.sendError("wdl.log.error.invalid_world_name", potentialName)
            true
        }

        WorldExistence.Absent -> {
            false
        }

        WorldExistence.Present -> {
            showMergeConfirm(baseName, potentialName, config.download.output.autoBackupBeforeMerge)
            true
        }
    }

private fun showMergeConfirm(
    baseName: String,
    potentialName: String,
    backupBeforeMerge: Boolean,
) {
    val body = buildMergeConfirmBody(potentialName, backupBeforeMerge)
    val title =
        Component
            .translatable("wdl.gui.capture.existing_world_confirm.title")
            .withStyle { it.withColor(TextColor.fromRgb(Palette.IVORY)) }
    val continueLabel = Component.translatable("wdl.gui.capture.existing_world_confirm.button.continue")
    val cancelLabel = Component.translatable("wdl.gui.capture.existing_world_confirm.button.cancel")
    CaptureController.gateway.setScreen(
        CompactConfirmScreen(
            callback = { yes ->
                when {
                    yes && backupBeforeMerge -> onConfirmYesWithBackup(potentialName)
                    yes -> onConfirmYesWithoutBackup(potentialName)
                    else -> onConfirmNo(baseName)
                }
            },
            title = title,
            body = body,
            yesLabel = continueLabel,
            noLabel = cancelLabel,
        ),
    )
}

// Return to the game and zip the existing world in the background; start()
// runs from the deferred onDone once the snapshot is on disk. isBackingUp
// blocks any capture entry point from racing the backup in the meantime.
private fun onConfirmYesWithBackup(potentialName: String) {
    CaptureController.gateway.setScreen(null)
    CaptureController.isBackingUp = true
    WorldBackup.run(
        worldFolderName = potentialName,
        onDone = {
            // The backup widens the click-to-capture window to seconds, so
            // a disconnect mid-backup is realistic. Recheck mc.player
            // before start() so a vanished player reports cleanly instead
            // of running start()'s partial session setup and bailing at
            // its own player guard.
            if (CaptureController.gateway.player == null) {
                Notifier.sendInfo("wdl.log.info.disconnected_after_backup", potentialName)
            } else {
                Notifier.sendBackupSaved(
                    potentialName,
                    CaptureController.gateway.levelSource.baseDir
                        .toFile(),
                )
                CaptureController.start(potentialName, verbatim = true, confirmed = true)
            }
        },
        onError = { e ->
            // Fail-safe: never merge into a world we could not back up.
            Notifier.sendError(
                "wdl.log.error.backup_failed",
                potentialName,
                e.localizedMessage ?: e.javaClass.simpleName,
            )
        },
    )
}

private fun onConfirmYesWithoutBackup(potentialName: String) {
    CaptureController.start(potentialName, verbatim = true, confirmed = true)
    CaptureController.gateway.setScreen(null)
}

// Refill the field with the base name the user typed, not the dated
// potentialName: the base is always within the MAX_LEVEL_NAME_LENGTH field
// cap (so it is not truncated on display, as a long base + date suffix
// would be) and is the unit the user edits, since the date is appended
// automatically.
private fun onConfirmNo(baseName: String) {
    DownloadScreen.pendingName = baseName
    CaptureController.gateway.setScreen(DownloadScreen)
}

// Three paragraphs joined by blank lines: ivory intro carrying the amber
// world name, an amber consequence callout, and an optional gray safety
// line about the pre-merge backup zip. Each paragraph is its own styled
// sub-component so the visual hierarchy maps onto distinct language keys
// rather than mid-sentence color splits.
private fun buildMergeConfirmBody(
    potentialName: String,
    backupBeforeMerge: Boolean,
): Component {
    val nameArg =
        Component
            .literal("\"$potentialName\"")
            .withStyle { it.withColor(TextColor.fromRgb(Palette.AMBER)) }
    val intro =
        Component
            .translatable("wdl.gui.capture.existing_world_confirm.message.intro", nameArg)
            .withStyle { it.withColor(TextColor.fromRgb(Palette.IVORY)) }
    val consequence =
        Component
            .translatable("wdl.gui.capture.existing_world_confirm.message.consequence")
            .withStyle { it.withColor(TextColor.fromRgb(Palette.IVORY)) }
    val body =
        Component
            .empty()
            .append(intro)
            .append(Component.literal("\n\n"))
            .append(consequence)
    if (backupBeforeMerge) {
        val zipArg =
            Component
                .literal("\"$potentialName-backup.zip\"")
                .withStyle { it.withColor(TextColor.fromRgb(Palette.AMBER)) }
        val safety =
            Component
                .translatable("wdl.gui.capture.existing_world_confirm.message.safety", zipArg)
                .withStyle { it.withColor(TextColor.fromRgb(Palette.GRAY)) }
        body.append(Component.literal("\n\n")).append(safety)
    }
    return body
}
