package world.thearchive.wdl.neoforge;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.CommandDispatcher;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

import world.thearchive.wdl.client.WdlKeyBinds;
import world.thearchive.wdl.platform.AbstractPlatformBridge;
import world.thearchive.wdl.platform.WdlCommands;

/**
 * NeoForge implementation of {@link PlatformBridge}, constructed by {@code WdlNeoForge} with the mod
 * event bus injected into its {@code @Mod} constructor; every NeoForge / vanilla call happens inside
 * the methods.
 *
 * <p>The four loader-specific methods (keybind/tick/disconnect/config-directory) map to NeoForge's own event
 * buses (cf. {@code FabricPlatformBridge}, which maps the same four to Fabric's APIs); {@code isInMultiplayer}
 * and {@code sendMessage} are pure-vanilla and inherited from {@link AbstractPlatformBridge}.
 *
 * <p><b>Mod vs game bus.</b> NeoForge splits a <i>mod</i> event bus (lifecycle/registration, e.g.
 * {@link RegisterKeyMappingsEvent}) from the <i>game</i> event bus ({@link NeoForge#EVENT_BUS},
 * gameplay, e.g. {@link ClientTickEvent.Post}). A {@code KeyMapping} can only be registered by
 * listening to {@link RegisterKeyMappingsEvent} on the mod bus, which is reachable only from the
 * {@code @Mod} constructor. {@code WdlNeoForge} therefore passes that injected bus straight to this
 * bridge's constructor, which holds it for {@link #registerToggleKeybind}.
 */
final class NeoForgePlatformBridge extends AbstractPlatformBridge {
    /** The mod event bus, injected into {@link WdlNeoForge}'s {@code @Mod} constructor and handed here. */
    private final IEventBus modEventBus;

    NeoForgePlatformBridge(IEventBus modEventBus) {
        this.modEventBus = Objects.requireNonNull(modEventBus, "modEventBus");
    }

    @Override
    public void registerToggleKeybind(Runnable onToggle) {
        registerKeybind("key.wdl.toggle", GLFW.GLFW_KEY_F12, onToggle);
    }

    @Override
    public void registerDownloadsKeybind(Runnable onOpen) {
        registerKeybind("key.wdl.open_downloads", GLFW.GLFW_KEY_F10, onOpen);
    }

    /** Register a key mapping on the mod bus and poll its clicks on the game bus once per client tick. */
    private void registerKeybind(String keyId, int defaultKey, Runnable onPress) {
        KeyMapping key = new KeyMapping(keyId, InputConstants.Type.KEYSYM, defaultKey, WdlKeyBinds.CATEGORY);
        modEventBus.addListener(RegisterKeyMappingsEvent.class, event -> event.register(key));
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> {
            while (key.consumeClick()) {
                onPress.run();
            }
        });
    }

    @Override
    public void addPauseMenuButtons(Supplier<String> primaryLabelKey, BooleanSupplier primaryEnabled,
            Runnable onPrimary, Runnable onConfig) {
        // ScreenEvent.Init.Post fires on the game bus for every screen init; guard to the pause screen and add
        // the buttons as listeners (a Button is a renderable GuiEventListener), the mixin-free injection path.
        NeoForge.EVENT_BUS.addListener(ScreenEvent.Init.Post.class, event -> {
            if (!(event.getScreen() instanceof PauseScreen)) {
                return;
            }
            List<AbstractWidget> widgets = new ArrayList<>();
            for (GuiEventListener listener : event.getScreen().children()) {
                if (listener instanceof AbstractWidget widget) {
                    widgets.add(widget);
                }
            }
            AbstractWidget anchor = lowest(widgets);
            if (anchor == null) {
                return;
            }
            buildPauseMenuRow(anchor, primaryLabelKey, primaryEnabled, onPrimary, onConfig)
                    .forEach(event::addListener);
        });
    }

    @Override
    public void onClientTickEnd(Runnable callback) {
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> callback.run());
    }

    @Override
    public void onDisconnect(Runnable callback) {
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, event -> callback.run());
    }

    @Override
    public void onServerJoin(Runnable callback) {
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingIn.class, event -> callback.run());
    }

    @Override
    public Path configDirectory() {
        return FMLPaths.CONFIGDIR.get();
    }

    @Override
    public String loaderName() {
        return "NeoForge";
    }

    @Override
    public String loaderVersion() {
        try {
            return ModList.get().getModContainerById("neoforge")
                    .map(container -> container.getModInfo().getVersion().toString())
                    .orElse("unknown");
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    @Override
    public String modVersion() {
        try {
            return ModList.get().getModContainerById("wdl")
                    .map(container -> container.getModInfo().getVersion().toString())
                    .orElse("unknown");
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    @Override
    public boolean isModLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }

    /**
     * {@link RegisterClientCommandsEvent} fires on the GAME bus (it extends {@code Event}), so register
     * it on {@link NeoForge#EVENT_BUS}, the same bus this bridge already uses for ticks and disconnect.
     */
    @Override
    public void registerCommands(WdlCommands commands) {
        NeoForge.EVENT_BUS.addListener(RegisterClientCommandsEvent.class, event -> {
            CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
            dispatcher.register(wdlCommandTree(commands, Commands::literal, Commands::argument));
        });
    }
}
