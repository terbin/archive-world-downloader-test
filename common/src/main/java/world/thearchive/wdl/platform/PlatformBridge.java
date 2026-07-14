package world.thearchive.wdl.platform;

import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import world.thearchive.wdl.core.ChatCopy;
import world.thearchive.wdl.core.ToastCopy;

/**
 * Loader-services SPI: the thin seam between the loader-agnostic mod and a concrete mod loader.
 * One impl per loader (Fabric, NeoForge), constructed by that loader's entrypoint and handed to
 * {@code Wdl.init} (the loader is known there, so unlike the per-band {@code VersionAdapter} the bridge
 * needs no {@link java.util.ServiceLoader} lookup).
 *
 * <p>Deliberately free of {@code net.minecraft.*} in its signatures so the core can depend on it.
 */
public interface PlatformBridge {
    /** Register the capture-toggle keybind; {@code onToggle} runs on each press (client main thread). */
    void registerToggleKeybind(Runnable onToggle);

    /** Register the open-downloads-screen keybind (default unbound); {@code onOpen} runs on each press. */
    void registerDownloadsKeybind(Runnable onOpen);

    /**
     * Add the wdl row to the vanilla pause menu, wired mixin-free through the loader's public screen-init event:
     * a primary button that reflects capture state, plus a small "…" button that runs {@code onConfig}. The
     * loader reads {@code primaryLabelKey} and {@code primaryEnabled} once when the pause menu opens (the label is
     * a {@code wdl} translation key it resolves to a {@code Component}, so the seam stays free of
     * {@code net.minecraft.*}), and binds a press to {@code onPrimary}, a state-reading dispatch read again at
     * click so a stale label cannot fire the wrong action. The "…" button and {@code onConfig} are unchanged.
     */
    void addPauseMenuButtons(Supplier<String> primaryLabelKey, BooleanSupplier primaryEnabled,
            Runnable onPrimary, Runnable onConfig);

    /** Run {@code callback} at the end of every client tick (client main thread). */
    void onClientTickEnd(Runnable callback);

    /** Run {@code callback} when the client disconnects from a world/server. */
    void onDisconnect(Runnable callback);

    /** Run {@code callback} when the client finishes joining a world/server (the mirror of onDisconnect). */
    void onServerJoin(Runnable callback);

    /** The loader's config directory. */
    Path configDirectory();

    /** Whether the client is currently connected to a remote (multiplayer) server. */
    boolean isInMultiplayer();

    /** The mod loader's name (for example "Fabric" or "NeoForge"), so a download records which loader ran it. */
    String loaderName();

    /** The mod loader's version, or "unknown" if it cannot be determined. */
    String loaderVersion();

    /** The running mod's own version (modid {@code "wdl"}), for the download report's Software section. */
    String modVersion();

    /** Whether a mod with the given id is loaded, gating the optional XaeroPlus overlay integration. */
    boolean isModLoaded(String modId);

    /**
     * Surface a composed transient status line on the action bar (and the log): the keyed counterpart of the
     * keybind and lifecycle notices, rendered like {@link #sendChat(ChatCopy)} without the click affordances a
     * status line never carries.
     */
    void sendMessage(ChatCopy line);

    /**
     * Surface a composed persistent chat line: each segment renders its tint or the vanilla default, and a
     * clickable segment opens its target (URL in the OS browser, file or folder in the OS file browser) with
     * the raw target as its hover.
     */
    void sendChat(ChatCopy line);

    /** Enqueue a job-done toast on the vanilla system-toast tray (client main thread). */
    void sendToast(ToastCopy toast);

    /**
     * Register the {@code /wdl} client command; the loader builds the Brigadier tree and dispatches to
     * {@code commands}' actions on the client main thread.
     */
    void registerCommands(WdlCommands commands);
}
