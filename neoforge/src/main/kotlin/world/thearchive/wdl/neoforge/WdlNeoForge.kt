package world.thearchive.wdl.neoforge

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.argument
import net.minecraft.commands.Commands.literal
import net.minecraft.world.level.chunk.LevelChunk
import net.neoforged.api.distmarker.Dist
import net.neoforged.fml.ModContainer
import net.neoforged.fml.common.Mod
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent
import net.neoforged.neoforge.client.event.ScreenEvent
import net.neoforged.neoforge.client.gui.IConfigScreenFactory
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent
import net.neoforged.neoforge.event.level.ChunkEvent
import thedarkcolour.kotlinforforge.neoforge.forge.FORGE_BUS
import thedarkcolour.kotlinforforge.neoforge.forge.MOD_BUS
import world.thearchive.wdl.MOD_ID
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.captureKey
import world.thearchive.wdl.compat.xaeroplus.XaeroPlusIntegration
import world.thearchive.wdl.downloadScreenKey
import world.thearchive.wdl.event.onChunkLoad
import world.thearchive.wdl.event.onChunkUnload
import world.thearchive.wdl.event.onClientDisconnect
import world.thearchive.wdl.event.onClientJoin
import world.thearchive.wdl.event.onClientTickStart
import world.thearchive.wdl.event.onEntityLoad
import world.thearchive.wdl.event.onEntityUnload
import world.thearchive.wdl.event.onScreenRemoved
import world.thearchive.wdl.gui.config.ConfigScreen
import world.thearchive.wdl.initialize
import world.thearchive.wdl.log
import world.thearchive.wdl.peekKey

// All NeoForge listener registrations below (MOD_BUS for
// RegisterKeyMappingsEvent; FORGE_BUS for RegisterClientCommandsEvent,
// ClientPlayerNetworkEvent.LoggingIn/LoggingOut, EntityJoinLevelEvent,
// EntityLeaveLevelEvent, ClientTickEvent.Pre, ChunkEvent.Load/Unload,
// ScreenEvent.Closing) live for the lifetime of the JVM by design. NeoForge
// exposes IEventBus.unregister, but the mod container's lifecycle is tied to
// the JVM and there is no scope where deregistration would be observable;
// each lambda is bounded to one capture per event slot.
//
// WDL has no server-side behavior, so the entrypoint is constructed only on the
// physical client. This mirrors the client-only dependencies in neoforge.mods.toml
// and the Fabric client environment, and it keeps a dedicated server from
// constructing an entrypoint that registers client-only objects like key mappings.
@Mod(value = MOD_ID, dist = [Dist.CLIENT])
class WdlNeoForge(
    container: ModContainer,
) {
    init {
        initialize()
        container.registerExtensionPoint(
            IConfigScreenFactory::class.java,
            IConfigScreenFactory { _, parent -> ConfigScreen(parent) },
        )
        registerEvents()
        log.info("Archive World Downloader NeoForge initialized")
        XaeroPlusIntegration.init()
    }

    private fun registerEvents() {
        MOD_BUS.addListener<RegisterKeyMappingsEvent> {
            it.register(captureKey)
            it.register(downloadScreenKey)
            it.register(peekKey)
        }
        FORGE_BUS.addListener<RegisterClientCommandsEvent> {
            it.dispatcher.register()
        }
        FORGE_BUS.addListener<ClientPlayerNetworkEvent.LoggingIn> {
            onClientJoin()
        }
        FORGE_BUS.addListener<ClientPlayerNetworkEvent.LoggingOut> {
            onClientDisconnect()
        }
        FORGE_BUS.addListener<EntityJoinLevelEvent> {
            if (it.entity.level().isClientSide) onEntityLoad(it.entity)
        }
        FORGE_BUS.addListener<EntityLeaveLevelEvent> {
            if (it.entity.level().isClientSide) onEntityUnload(it.entity)
        }
        FORGE_BUS.addListener<ClientTickEvent.Pre> {
            onClientTickStart()
        }
        FORGE_BUS.addListener<ChunkEvent.Load> {
            val chunk = it.chunk
            if (it.level.isClientSide && chunk is LevelChunk) onChunkLoad(chunk)
        }
        FORGE_BUS.addListener<ChunkEvent.Unload> {
            val chunk = it.chunk
            if (it.level.isClientSide && chunk is LevelChunk) onChunkUnload(chunk)
        }
        FORGE_BUS.addListener<ScreenEvent.Closing> {
            onScreenRemoved(it.screen)
        }
    }

    private fun CommandDispatcher<CommandSourceStack>.register() {
        register(
            literal("wdl")
                .then(
                    literal("download")
                        .then(
                            literal("start")
                                .executes {
                                    CaptureController.start()
                                    0
                                }.then(
                                    argument("name", StringArgumentType.string())
                                        .executes {
                                            CaptureController.start(it.getArgument("name", String::class.java))
                                            0
                                        },
                                ),
                        ).then(
                            literal("stop").executes {
                                CaptureController.stop()
                                0
                            },
                        ).executes {
                            CaptureController.toggleCapture()
                            0
                        },
                ),
        )
    }
}
