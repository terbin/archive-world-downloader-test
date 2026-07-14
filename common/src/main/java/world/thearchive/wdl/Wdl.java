package world.thearchive.wdl;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.concurrent.Executor;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import world.thearchive.wdl.adapter.LiveCaptureSession;
import world.thearchive.wdl.adapter.OutlineDrawSet;
import world.thearchive.wdl.adapter.OutlineTracker;
import world.thearchive.wdl.adapter.VersionAdapter;
import world.thearchive.wdl.client.ResumeConfirm;
import world.thearchive.wdl.client.WdlDownloadsScreen;
import world.thearchive.wdl.client.WdlSettingsScreen;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.compat.xaeroplus.XaeroPlusIntegration;
import world.thearchive.wdl.core.AtomicFileWrite;
import world.thearchive.wdl.core.CaptureController;
import world.thearchive.wdl.core.CaptureCounts;
import world.thearchive.wdl.core.CaptureState;
import world.thearchive.wdl.core.CaptureToggleGuard;
import world.thearchive.wdl.core.ChatCopy;
import world.thearchive.wdl.core.ConfigSchema;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.MapManifest;
import world.thearchive.wdl.core.SaveFailureComposer;
import world.thearchive.wdl.core.SaveFailureReason;
import world.thearchive.wdl.core.SaveStage;
import world.thearchive.wdl.core.ToastCopy;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.core.browse.DownloadCatalog;
import world.thearchive.wdl.core.browse.DownloadEntry;
import world.thearchive.wdl.core.browse.DownloadFolders;
import world.thearchive.wdl.core.browse.SinglePlayerTaint;
import world.thearchive.wdl.core.browse.TargetClassification;
import world.thearchive.wdl.core.browse.TargetResolver;
import world.thearchive.wdl.core.update.SemVer;
import world.thearchive.wdl.platform.PlatformBridge;
import world.thearchive.wdl.platform.WdlCommands;
import world.thearchive.wdl.update.HttpTransport;
import world.thearchive.wdl.update.RuntimeInfo;
import world.thearchive.wdl.update.UpdateAvailable;
import world.thearchive.wdl.update.UpdateCheck;

/**
 * Entry point. Resolves the per-band {@link VersionAdapter} via {@link ServiceLoader} and takes the
 * per-loader {@link PlatformBridge} from the loader entrypoint, then drives the {@link CaptureController}:
 * the toggle keybind starts/stops a {@link LiveCaptureSession}, the client tick advances capture, and
 * disconnect auto-saves.
 */
public final class Wdl {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final long[] NO_OVERLAY_CHUNKS = new long[0];

    // Set once by init() from the loader entrypoint before any hook can fire; never null in operation,
    // a lifecycle NullAway cannot model, so its uninitialized-field check is suppressed on these two.
    @SuppressWarnings("NullAway.Init")
    private static VersionAdapter adapter;

    @SuppressWarnings("NullAway.Init")
    private static PlatformBridge bridge;

    private static final CaptureController controller = new CaptureController();

    // The launch-scoped newer-release check: dispatched once at init, its held result flushed to
    // chat by the second join hook and shown as the downloads-screen banner.
    private static final UpdateCheck updateCheck = new UpdateCheck();

    // One-shot daemon for the pre-download worldgen warm, so the reconstruction decode never blocks the client
    // tick or JVM exit. Idempotent through the reconstruction memo; a repeat trigger just spawns a thread that
    // finds the registries already built and exits.
    private static final Executor warmWorker = daemonWorker("wdl-worldgen-warm");

    // The in-world unsaved-container outline: the tick maintains its draw-set, the per-loader render
    // registrar reads it. The recovered coverage it classifies against is the session's, published by the
    // off-thread resume scan and read through the controller.
    private static final OutlineTracker outlineTracker = new OutlineTracker();

    private static BobbyChunkFilter bobbyFilter = BobbyChunkFilter.INACTIVE;

    // The most recently loaded config, cached so the per-frame HUD overlay reads it without disk IO. Refreshed
    // at init and on each download start (the existing "applies on the next download" model).
    private static WdlConfig currentConfig = WdlConfig.DEFAULTS;

    // The display name of the download currently running, set when a capture begins; meaningful only while the
    // controller is non-idle (it is left stale once the capture finishes and overwritten by the next start).
    private static @Nullable String activeDownloadName;

    // A screen opened synchronously from a chat command is clobbered on Fabric by ChatScreen's post-dispatch
    // setScreen(null) (NeoForge patches that close to guard it). Open it on the next client tick instead, after
    // that close has run. One-shot, last-write-wins; consumed by onClientTick on the client main thread.
    private static @Nullable Runnable pendingScreenOpen;

    private Wdl() {}

    /** The current Minecraft version via its Mojmap name. */
    public static String mcVersion() {
        return SharedConstants.getCurrentVersion().name();
    }

    /**
     * Wire the capture controller to the loader hooks. Called once from the loader entrypoint, which
     * supplies its own {@link PlatformBridge} (the loader is known at that point); the per-band
     * {@link VersionAdapter} is the one service genuinely discovered at runtime, so it stays on
     * {@link ServiceLoader}.
     */
    public static void init(PlatformBridge platformBridge) {
        // Route core's java.util.logging into latest.log first, so a fail-soft warning from config load or any
        // later core step is visible (the Minecraft runtime does not forward JUL to the log on its own).
        CoreLogHandler.install();
        bridge = platformBridge;
        bobbyFilter = BobbyChunkFilter.resolve(bridge);
        outlineTracker.useBobbyFilter(bobbyFilter);
        adapter = ServiceLoader.load(VersionAdapter.class, Wdl.class.getClassLoader())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No VersionAdapter service is registered"));

        LOGGER.info("Loaded on Minecraft {}: adapter={}, bridge={}",
                mcVersion(), adapter.getClass().getSimpleName(), bridge.getClass().getSimpleName());

        currentConfig = WdlConfig.load(configPath()); // materialize the default config file on first run
        LOGGER.info("Config file: {}", configPath());
        dispatchUpdateCheck(currentConfig);

        bridge.registerToggleKeybind(Wdl::onToggle);
        bridge.registerDownloadsKeybind(Wdl::openDownloadsScreen);
        bridge.addPauseMenuButtons(Wdl::pausePrimaryLabelKey, Wdl::isPausePrimaryEnabled, Wdl::onPausePrimary,
                Wdl::openSettingsScreen);
        bridge.onClientTickEnd(Wdl::onClientTick);
        bridge.onDisconnect(controller::onDisconnect);
        bridge.onServerJoin(Wdl::onServerJoin);
        bridge.onServerJoin(Wdl::onUpdateAvailableJoin);
        bridge.registerCommands(new WdlCommands(Wdl::onStart, Wdl::onStartNamed, Wdl::onStop, Wdl::onStatus,
                Wdl::onConfig, Wdl::onResume, Wdl::openDownloadsFromCommand));
        XaeroPlusIntegration.init(bridge);
    }

    /** Keybind handler (client main thread): start a download, or stop and save the running one. */
    private static void onToggle() {
        if (controller.state() != CaptureState.IDLE) {
            if (currentConfig.showChatMessages()) {
                bridge.sendChat(ChatCopy.saving());
            }
            controller.stop();
            return;
        }
        beginDownload("", defaultBaseName());
    }

    /**
     * Server-join hook: when {@code autoDownload} is enabled, begin a download on joining a multiplayer server,
     * only while idle, through the same smart flow as the keybind. A folder that already exists (a same-day
     * rejoin, or any rejoin with the date suffix off) resumes it via the merge confirm, so Cancel on join aborts
     * the auto-download; with confirmResume off it continues silently. The config is re-read so a hand-edit
     * applies, and the multiplayer/idle gate is checked here so a singleplayer join is a silent no-op.
     */
    private static void onServerJoin() {
        if (!WdlConfig.load(configPath()).worldOutput().autoDownload()) {
            return;
        }
        if (controller.state() != CaptureState.IDLE || !bridge.isInMultiplayer()) {
            return;
        }
        beginDownload("", defaultBaseName());
    }

    /**
     * Dispatch the once-per-launch newer-release check off-thread, on a named daemon worker so it
     * can never block startup or JVM exit. The boundary declines quietly when the running version does
     * not parse or no project id was baked in (development shapes with nothing comparable to check);
     * degrading to silence is the feature's contract.
     */
    private static void dispatchUpdateCheck(WdlConfig config) {
        String runningRaw = bridge.modVersion();
        Optional<SemVer> running = SemVer.parse(runningRaw);
        String modrinthId = modrinthId();
        if (running.isEmpty() || modrinthId.isEmpty()) {
            return;
        }
        RuntimeInfo info = new RuntimeInfo(bridge.loaderName().toLowerCase(Locale.ROOT), mcVersion(),
                running.get(), runningRaw, modrinthId);
        updateCheck.dispatch(info, config, new HttpTransport(), daemonWorker("wdl-update-check"));
    }

    private static Executor daemonWorker(String name) {
        return task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            thread.start();
        };
    }

    /** The Modrinth project id expanded into the jar from gradle.properties at build, or empty if unread. */
    private static String modrinthId() {
        try (InputStream stream = Wdl.class.getResourceAsStream("/wdl-publishing.properties")) {
            if (stream == null) {
                return "";
            }
            Properties properties = new Properties();
            properties.load(stream);
            return properties.getProperty("modrinthId", "").trim();
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * Second join hook, deliberately separate from {@link #onServerJoin()} (which early-returns when
     * {@code autoDownload} is off): the held update result is flushed to chat on the first join after it
     * arrives, at most once per launch. The chat line respects {@code showChatMessages}; the banner on
     * the downloads screen ignores that toggle. The config is re-read so a hand-edit applies.
     */
    private static void onUpdateAvailableJoin() {
        Optional<UpdateAvailable> available = updateCheck.available();
        if (available.isEmpty()) {
            return;
        }
        if (!updateCheck.consumeChatPending(WdlConfig.load(configPath()).showChatMessages())) {
            return;
        }
        UpdateAvailable update = available.get();
        bridge.sendChat(ChatCopy.updateAvailable(update.runningDisplay(), update.latestDisplay(),
                UpdateCheck.MODRINTH_PAGE_URL, UpdateCheck.CURSEFORGE_PAGE_URL));
    }

    /**
     * Begin a download for {@code target}, the single entry point: a {@link DownloadMode#NEW} target
     * writes to its (already-disambiguated) folder, a {@link DownloadMode#RESUME} re-runs into an existing
     * wdl-managed folder verbatim and adds to it. Guards a double-start and a non-multiplayer world, re-loads the
     * config so hand-edits apply on the next download, then begins a session for the target.
     */
    private static void startDownload(DownloadTarget target) {
        if (controller.state() != CaptureState.IDLE) {
            bridge.sendMessage(ChatCopy.alreadyDownloading());
            return;
        }
        if (!bridge.isInMultiplayer()) {
            bridge.sendMessage(ChatCopy.joinMultiplayer());
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            bridge.sendMessage(ChatCopy.worldNotLoaded());
            return;
        }
        WdlConfig config = WdlConfig.load(configPath());
        currentConfig = config;
        if (target.mode() == DownloadMode.RESUME) {
            Path saveFolder = Minecraft.getInstance().getLevelSource().getBaseDir().resolve(target.folderName());
            if (SinglePlayerTaint.isTainted(saveFolder) && config.blockTaintedResume()) {
                bridge.sendChat(ChatCopy.refuseTainted());
                return;
            }
        }
        activeDownloadName = target.worldName() != null ? target.worldName() : target.folderName();
        controller.start(() -> new LiveCaptureSession(adapter, bridge, config, level, target,
                controller.savedChunks(), bridge.isModLoaded("xaeroplus"), bobbyFilter));
        if (config.showChatMessages()) {
            bridge.sendChat(target.mode() == DownloadMode.RESUME
                    ? ChatCopy.resuming(target.folderName())
                    : ChatCopy.downloading(target.folderName()));
            if (CaptureToggleGuard.isCapturePartiallyDisabled(config)) {
                bridge.sendChat(ChatCopy.capturePartiallyDisabled()); // passive indicator at the start action
            }
        }
    }

    /**
     * Open the download screen from the keybind or the pause-menu button, with the existing-worlds list
     * collapsed. Deferred to the next client tick, the same deferral the command path needs to survive
     * Fabric's post-dispatch chat close; the parent screen is captured at tick time.
     */
    private static void openDownloadsScreen() {
        deferScreen(() -> showDownloadsScreen(false));
    }

    /** Open the download screen from {@code /wdl downloads}, with the existing-worlds list expanded. */
    private static void openDownloadsFromCommand() {
        deferScreen(() -> showDownloadsScreen(true));
    }

    /** Build the MC-free browse model and show the screen; run from the deferral on the client main thread. */
    private static void showDownloadsScreen(boolean expandExistingList) {
        Minecraft minecraft = Minecraft.getInstance();
        Path savesDirectory = minecraft.getLevelSource().getBaseDir();
        Path loadedWorld = loadedWorldPath(minecraft);
        List<DownloadEntry> entries;
        try {
            entries = DownloadCatalog.list(savesDirectory, loadedWorld);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("failed to list the downloads for the screen", e);
            entries = List.of();
        }
        WdlConfig config = WdlConfig.load(configPath());
        // Manual path: opening the download screen is the player's download intent and precedes the first flush
        // by seconds, so warm the worldgen reconstruction now when the chosen generator needs it.
        WorldgenWarm.dispatchForScreenOpen(config.worldOutput().worldType(),
                adapter.levelDataWriter()::warmWorldgen, warmWorker);
        minecraft.setScreen(new WdlDownloadsScreen(minecraft.screen, savesDirectory, loadedWorld, entries,
                expandExistingList, defaultDownloadName(minecraft), config.appendDateSuffix(), config.confirmResume(),
                config.blockTaintedResume(), config.zipOnResume(), config.remapMapIds(),
                CaptureToggleGuard.isCapturePartiallyDisabled(config), bridge.modVersion(), mcVersion(),
                Wdl::startDownload, Wdl::state, controller::stop,
                () -> bridge.sendToast(ToastCopy.refuseTainted()), activeDownloadName));
    }

    /**
     * Advance the controller each tick, then consume any pending screen open. The slot is cleared before
     * the open runs, so a re-entrant defer during the open is preserved rather than dropped.
     */
    private static void onClientTick() {
        controller.tick();
        outlineTick();
        Runnable open = pendingScreenOpen;
        if (open != null) {
            pendingScreenOpen = null;
            open.run();
        }
    }

    /**
     * Maintain the unsaved-container outline draw-set after the capture tick, so it reads this tick's fresh
     * captured-set. Rebuilds it around the player while recording, and empties it otherwise so no rim lingers
     * once the capture ends. The recovered-coverage set is the latest the off-thread scan has published.
     */
    private static void outlineTick() {
        if (controller.state() != CaptureState.RECORDING) {
            outlineTracker.clear();
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        LocalPlayer player = minecraft.player;
        if (level == null || player == null) {
            outlineTracker.clear();
            return;
        }
        outlineTracker.tick(level, minecraft.gameRenderer.getMainCamera().position(), currentConfig.outline(),
                currentConfig.captureContainers(), currentConfig.captureEntities(),
                currentConfig.recaptureChunks().refreshesHotChunks(),
                controller.capturedContainers(), controller.recoveredCoverage());
    }

    /** Stash a screen open to run on the next client tick; see {@link #onClientTick} for why. */
    private static void deferScreen(Runnable open) {
        pendingScreenOpen = open;
    }

    /** Open the in-mod settings screen from the pause-menu config button; edits commit on close. */
    private static void openSettingsScreen() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(createSettingsScreen(minecraft.screen));
    }

    /**
     * Build the in-mod settings screen with {@code parent} as its back target, so a loader mod-config entry
     * point (the Fabric mod-list hook, the NeoForge config button) opens the same screen as the pause-menu
     * button. Safe before a world loads: the curated game-rule set reads the band's default rules, not a
     * live level.
     */
    public static Screen createSettingsScreen(@Nullable Screen parent) {
        return new WdlSettingsScreen(parent, WdlConfig.load(configPath()), Wdl::saveConfig,
                adapter.levelDataWriter().curatedGameRules(), bridge::isModLoaded);
    }

    /**
     * Persist an edited config from the settings menu and refresh the in-memory snapshot the per-frame consumers
     * (the HUD, the outline, the XaeroPlus overlay) read, so an edit takes effect without waiting for the next
     * download start. Writes the documented file atomically, then reloads from disk so the
     * snapshot is the parsed, self-healed result. A write failure is surfaced to the player on the same chat and
     * toast channel a failed download uses, and logged; the reload still runs, so the snapshot stays consistent
     * with what is actually on disk (the prior file, since the write did not land).
     */
    private static void saveConfig(WdlConfig config) {
        Path file = configPath();
        try {
            AtomicFileWrite.write(file, ConfigSchema.renderConfigFile(config).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            LOGGER.warn("failed to write wdl.properties from the settings menu", e);
            SaveFailureReason reason = SaveFailureComposer.describe(e);
            bridge.sendChat(ChatCopy.saveFailed(reason)); // an error is never suppressed by showChatMessages
            ToastCopy toast = ToastCopy.error(config.showToasts(), reason);
            if (toast != null) {
                bridge.sendToast(toast);
            }
        }
        currentConfig = WdlConfig.load(file);
    }

    // The pause-menu primary button's label and enabled-state are resolved once when the pause menu opens, since
    // PauseScreen is vanilla and we do not own its per-frame tick to refresh them; they can go one open stale
    // during a drain. onPausePrimary re-reads the state at click, so the action stays correct even when the label
    // does not.

    /** The pause-menu primary button's label key for the current state (idle open / recording stop / saving). */
    private static String pausePrimaryLabelKey() {
        return switch (controller.state()) {
            case IDLE -> "wdl.screen.downloads.open";
            case RECORDING -> "wdl.screen.downloads.stop_download";
            case SAVING -> "wdl.screen.downloads.saving";
        };
    }

    /** The primary button is inert only while a save drains; recording offers Stop and idle offers open. */
    private static boolean isPausePrimaryEnabled() {
        return controller.state() != CaptureState.SAVING;
    }

    /** Pause-menu primary press: idle opens the screen, recording stops and returns to the world, saving no-ops. */
    private static void onPausePrimary() {
        switch (controller.state()) {
            case RECORDING -> {
                if (currentConfig.showChatMessages()) {
                    bridge.sendChat(ChatCopy.saving());
                }
                controller.stop();
                Minecraft.getInstance().setScreen(null);
            }
            case SAVING -> {} // active == false makes this unreachable by click; the branch is defense in depth
            default -> openDownloadsScreen();
        }
    }

    /** The currently-loaded single-player world folder (refused as a target), or null in multiplayer. */
    private static @Nullable Path loadedWorldPath(Minecraft minecraft) {
        IntegratedServer server = minecraft.getSingleplayerServer();
        return server != null ? server.getWorldPath(LevelResource.ROOT) : null;
    }

    /** The default name a new download falls back to: the current server's name, else a generic default. */
    private static String defaultDownloadName(Minecraft minecraft) {
        ServerData server = minecraft.getCurrentServer();
        return server != null && server.name != null && !server.name.isBlank() ? server.name : "download";
    }

    /** The default base name: the current server's name, before any date or timestamp suffix. */
    private static String defaultBaseName() {
        ServerData server = Minecraft.getInstance().getCurrentServer();
        return server != null && server.name != null && !server.name.isBlank() ? server.name : "world";
    }

    private static Path configPath() {
        return bridge.configDirectory().resolve("wdl.properties");
    }

    /** {@code /wdl start}: begin a download into the default-named folder, like the screen with no name typed. */
    private static void onStart() {
        beginDownload("", defaultBaseName());
    }

    /**
     * {@code /wdl start <name>}: start a NEW download of that name. Keeps the {@code start}/{@code resume} verbs
     * domain-specific: a name that is already a download is refused here, pointing the player at
     * {@code /wdl resume}, rather than silently continuing it.
     */
    private static void onStartNamed(String name) {
        NewStart start = classifyNewStart(name, defaultDownloadName(Minecraft.getInstance()));
        if (start == null) {
            return;
        }
        if (start.classification() == TargetClassification.RESUME_EXISTING) {
            bridge.sendChat(ChatCopy.downloadExists(start.target().folderName()));
        } else {
            startDownload(start.target());
        }
    }

    /**
     * The smart quick-start flow behind the download screen's primary action, the keybind, {@code /wdl start} with
     * no name, and auto-download: an existing folder routes through the merge confirm and resumes it (a RESUME-mode
     * target, so the existing level.dat name is kept), or continues silently when {@code confirmResume} is off;
     * a fresh name starts a NEW folder, dated per {@code appendDateSuffix}.
     */
    private static void beginDownload(String typedName, String defaultName) {
        NewStart start = classifyNewStart(typedName, defaultName);
        if (start == null) {
            return;
        }
        if (start.classification() == TargetClassification.RESUME_EXISTING) {
            confirmThenResume(TargetResolver.resolveResume(start.target().folderName()), start.target().folderName());
        } else {
            startDownload(start.target());
        }
    }

    /**
     * Guard (already-running, multiplayer) then resolve the name into a NEW target and classify it against the
     * saves directory, or null when a guard rejected it (the chat notice is already sent). The guards run up front
     * so a resume that will be refused never flashes the backup warning first. Multiplayer-only, so
     * loadedWorld is null and {@link TargetClassification#REFUSE_LOADED} cannot occur.
     */
    private static @Nullable NewStart classifyNewStart(String typedName, String defaultName) {
        if (controller.state() != CaptureState.IDLE) {
            bridge.sendChat(ChatCopy.alreadyDownloading());
            return null;
        }
        if (!bridge.isInMultiplayer()) {
            bridge.sendChat(ChatCopy.joinMultiplayer());
            return null;
        }
        Path savesDirectory = Minecraft.getInstance().getLevelSource().getBaseDir();
        DownloadTarget target = TargetResolver.resolveNew(typedName, defaultName, LocalDate.now(),
                WdlConfig.load(configPath()).appendDateSuffix());
        return new NewStart(target, TargetResolver.classifyTarget(target.folderName(), savesDirectory, null));
    }

    /** A resolved NEW target paired with its on-disk classification, the shared result of {@link #classifyNewStart}. */
    private record NewStart(DownloadTarget target, TargetClassification classification) {}

    /**
     * The command, keybind, and auto-download resume junction: the tainted decision (fresh disk read) is the
     * outermost gate, so a hard refusal comes before any advisory warn. A REFUSE stops with the refusal chat and
     * shows nothing; a CONFIRM shows the tainted confirm whose Continue runs the map-id mismatch gate then a
     * direct start (the tainted confirm stands in for the merge confirm, one prompt not two); an ALLOW runs the
     * map-id mismatch gate then the normal merge confirm. The tainted-and-blocked case never flashes the mismatch
     * confirm.
     */
    private static void confirmThenResume(DownloadTarget target, String folderName) {
        WdlConfig config = WdlConfig.load(configPath());
        Path saveFolder = Minecraft.getInstance().getLevelSource().getBaseDir().resolve(folderName);
        SinglePlayerTaint.Decision decision = SinglePlayerTaint.decide(SinglePlayerTaint.classify(saveFolder),
                config.blockTaintedResume());
        if (decision == SinglePlayerTaint.Decision.REFUSE) {
            bridge.sendChat(ChatCopy.refuseTainted());
            return;
        }
        if (decision == SinglePlayerTaint.Decision.CONFIRM) {
            deferScreen(() -> {
                Minecraft minecraft = Minecraft.getInstance();
                minecraft.setScreen(ResumeConfirm.create("wdl.screen.downloads.confirm_tainted",
                        folderName, config.zipOnResume(),
                        () -> gateMapIdMismatch(folderName, config, saveFolder, () -> {
                            startDownload(target);
                            Minecraft.getInstance().setScreen(null);
                        }),
                        () -> {
                            minecraft.setScreen(null);
                            bridge.sendChat(ChatCopy.resumeCancelled());
                        }));
            });
            return;
        }
        gateMapIdMismatch(folderName, config, saveFolder, () -> mergeConfirmThenResume(target, folderName, config));
    }

    /**
     * The map-id mismatch pre-flight for a command-driven resume: if {@code saveFolder}'s map-id scheme mismatches
     * the current toggle, show the mismatch confirm (deferred to the next client tick) whose Continue runs
     * {@code proceed} and whose Cancel returns to the game with a chat note; otherwise run {@code proceed} now.
     * The reusable middle layer between the tainted gate and the resume tail.
     */
    private static void gateMapIdMismatch(String folderName, WdlConfig config, Path saveFolder, Runnable proceed) {
        if (!MapManifest.schemeMismatch(saveFolder, config.remapMapIds())) {
            proceed.run();
            return;
        }
        deferScreen(() -> {
            Minecraft minecraft = Minecraft.getInstance();
            minecraft.setScreen(ResumeConfirm.create("wdl.screen.downloads.confirm_map_id_mismatch",
                    folderName, config.zipOnResume(),
                    () -> {
                        minecraft.setScreen(null);
                        proceed.run();
                    },
                    () -> {
                        minecraft.setScreen(null);
                        bridge.sendChat(ChatCopy.resumeCancelled());
                    }));
        });
    }

    /**
     * Show the shared merge confirm for a command-driven resume, deferred to the next client tick: the target
     * is always a RESUME, so the existing level.dat name is kept. Continue starts the download and returns to
     * the game; Cancel returns to the game with a chat note. When {@code confirmResume} is off the prompt is
     * skipped and the resume starts directly; the pre-merge backup is independent, governed by {@code zipOnResume}.
     */
    private static void mergeConfirmThenResume(DownloadTarget target, String folderName, WdlConfig config) {
        if (!config.confirmResume()) {
            deferScreen(() -> startDownload(target));
            return;
        }
        deferScreen(() -> {
            Minecraft minecraft = Minecraft.getInstance();
            minecraft.setScreen(ResumeConfirm.create("wdl.screen.downloads.merge",
                    folderName, config.zipOnResume(),
                    () -> {
                        startDownload(target);
                        minecraft.setScreen(null);
                    },
                    () -> {
                        minecraft.setScreen(null);
                        bridge.sendChat(ChatCopy.resumeCancelled());
                    }));
        });
    }

    /** {@code /wdl stop}: stop and save the running download, replying in chat if none is running. */
    private static void onStop() {
        if (controller.state() == CaptureState.IDLE) {
            bridge.sendChat(ChatCopy.notDownloading());
            return;
        }
        if (currentConfig.showChatMessages()) {
            bridge.sendChat(ChatCopy.saving());
        }
        controller.stop();
    }

    /**
     * {@code /wdl resume <name>}: validate the name is an existing wdl-managed download, then route through the
     * shared merge confirm before resuming. The guards (already-running, multiplayer) run before the confirm,
     * so a resume that will be refused never flashes the backup warning first; a name that is not a wdl-managed
     * folder, or that is empty after containment, is rejected in chat and starts nothing.
     */
    private static void onResume(String name) {
        if (controller.state() != CaptureState.IDLE) {
            bridge.sendChat(ChatCopy.alreadyDownloading());
            return;
        }
        if (!bridge.isInMultiplayer()) {
            bridge.sendChat(ChatCopy.joinMultiplayer());
            return;
        }
        Path savesDirectory = Minecraft.getInstance().getLevelSource().getBaseDir();
        DownloadTarget target = DownloadFolders.resolveManagedResume(name, savesDirectory);
        if (target == null) {
            bridge.sendChat(ChatCopy.noSuchDownload(name));
            return;
        }
        confirmThenResume(target, target.folderName());
    }

    /** {@code /wdl status} (and bare {@code /wdl}): the live state and counts, in chat. */
    private static void onStatus() {
        bridge.sendChat(ChatCopy.status(controller.state(), controller.counts()));
    }

    /** {@code /wdl config}: the config file path and current values, in chat. */
    private static void onConfig() {
        WdlConfig config = WdlConfig.load(configPath());
        bridge.sendChat(ChatCopy.configFile(configPath().toString()));
        bridge.sendChat(ChatCopy.data("captureEntities=" + config.captureEntities()
                + ", captureContainers=" + config.captureContainers()
                + ", openInCreative=" + config.worldOutput().openInCreative()));
        bridge.sendChat(ChatCopy.data("savePlayerInventory=" + config.savePlayerInventory()
                + ", savePlayerEnderChest=" + config.savePlayerEnderChest()
                + ", savePlayerLodestone=" + config.savePlayerLodestone()));
    }

    /** The current capture state. */
    public static CaptureState state() {
        return controller.state();
    }

    /** Live counts while recording, the stop-time frozen snapshot through saving and the done linger. */
    public static CaptureCounts counts() {
        return controller.counts();
    }

    /** The capture's elapsed wall-clock time, frozen at stop through saving and the done linger. */
    public static long elapsedMillis() {
        return controller.elapsedMillis();
    }

    /** The finalization phase while saving, {@link SaveStage#NONE} otherwise. */
    public static SaveStage saveStage() {
        return controller.saveStage();
    }

    /** The finalization phase's fraction while saving, 0 otherwise. */
    public static float saveProgress() {
        return controller.saveProgress();
    }

    /** Milliseconds since the last save completed while within the done-linger hold, else empty. */
    public static OptionalLong doneElapsedMillis() {
        return controller.doneElapsedMillis();
    }

    /** The most recently loaded config (no disk IO on the render path). */
    public static WdlConfig config() {
        return currentConfig;
    }

    /**
     * The saved chunk-position longs for a dimension, snapshotted thread-safely for the XaeroPlus overlay, which
     * reads off the render thread. Empty whenever no capture is recording (the index is cleared on stop), and
     * empty while {@code renderXaeroPlusOverlay} is off: the toggle is read live here, on the overlay's own read
     * path, so turning it off hides the highlight without a restart and turning it back on shows the recorded
     * index at once (the index keeps filling regardless). The id is the live client key, e.g.
     * {@code level.dimension().identifier().toString()}.
     */
    public static long[] overlaySavedChunks(String dimensionId) {
        if (!currentConfig.renderXaeroPlusOverlay()) {
            return NO_OVERLAY_CHUNKS;
        }
        return controller.savedChunks().snapshot(dimensionId);
    }

    /** The unsaved-container outline draw-set, read by the per-loader render registrar each frame. */
    public static OutlineDrawSet outlineDrawSet() {
        return outlineTracker.drawSet();
    }

    /** The launch-scoped update check, read by the downloads screen for its update banner. */
    public static UpdateCheck updateCheck() {
        return updateCheck;
    }
}
