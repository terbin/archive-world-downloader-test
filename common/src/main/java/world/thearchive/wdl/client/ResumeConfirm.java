package world.thearchive.wdl.client;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import world.thearchive.wdl.core.BrandColors;

/**
 * The shared factory for a resume-confirm screen: a vanilla {@link ConfirmScreen} that warns before a resume
 * writes into an existing folder, its keyed copy selected by {@code keyPrefix}. Every resume confirm has the
 * same shape, an amber folder name, an amber {@code <folder>-backup.zip} sibling shown only when the pre-resume
 * backup will be written, and a title/message pair under one key prefix, so the merge confirm, the
 * singleplayer-tainted confirm, and the map-id-mismatch confirm are one body differing only by prefix.
 *
 * <p>{@code keyPrefix} names the copy: {@code <keyPrefix>.title}, {@code <keyPrefix>.message} (folder and backup
 * args), and {@code <keyPrefix>.message_no_backup} (folder arg). Continue runs {@code onContinue}, Cancel runs
 * {@code onCancel}; the caller decides where each lands. Loader-agnostic client view code: vanilla widgets only.
 */
public final class ResumeConfirm {
    private ResumeConfirm() {}

    /**
     * Build a resume-confirm screen for {@code folderName} keyed under {@code keyPrefix}; the caller shows it and
     * supplies both actions. The backup reassurance is shown only when {@code zipOnResume} is on, since that is
     * what writes the backup zip.
     */
    public static Screen create(String keyPrefix, String folderName, boolean zipOnResume, Runnable onContinue,
            Runnable onCancel) {
        BooleanConsumer onChoice = confirmed -> {
            if (confirmed) {
                onContinue.run();
            } else {
                onCancel.run();
            }
        };
        Component saveName = Component.literal(folderName).withColor(BrandColors.AMBER);
        Component message;
        if (zipOnResume) {
            Component backupName = Component.literal(folderName + "-backup.zip").withColor(BrandColors.AMBER);
            message = Component.translatable(keyPrefix + ".message", saveName, backupName);
        } else {
            message = Component.translatable(keyPrefix + ".message_no_backup", saveName);
        }
        return new ConfirmScreen(onChoice,
                Component.translatable(keyPrefix + ".title"), message,
                CommonComponents.GUI_CONTINUE, CommonComponents.GUI_CANCEL);
    }
}
