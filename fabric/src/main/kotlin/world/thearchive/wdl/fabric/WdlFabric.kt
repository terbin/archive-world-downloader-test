package world.thearchive.wdl.fabric

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.arguments.StringArgumentType.string
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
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
import world.thearchive.wdl.initialize
import world.thearchive.wdl.log
import world.thearchive.wdl.peekKey

// All Fabric event registrations in onInitializeClient (ClientCommand,
// ClientEntityEvents.LOAD/UNLOAD, ClientPlayConnectionEvents.JOIN/DISCONNECT,
// ClientTickEvents.START_CLIENT_TICK, ScreenEvents.AFTER_INIT,
// ClientChunkEvents.LOAD/UNLOAD) live for the lifetime of the JVM by design:
// Fabric's Event API exposes no public unregister method, so registration is
// structurally one-way. Each lambda is intentionally bounded to one capture
// per event slot.
object WdlFabric : ClientModInitializer {
    override fun onInitializeClient() {
        initialize()
        registerKeyBindings()
        registerFabricEvents()
        log.info("Archive World Downloader Fabric initialized")
        XaeroPlusIntegration.init()
    }

    private fun registerKeyBindings() {
        KeyBindingHelper.registerKeyBinding(captureKey)
        KeyBindingHelper.registerKeyBinding(downloadScreenKey)
        KeyBindingHelper.registerKeyBinding(peekKey)
    }

    private fun registerFabricEvents() {
        ClientCommandRegistrationCallback.EVENT.register(
            ClientCommandRegistrationCallback { dispatcher, _ ->
                dispatcher.register()
            },
        )
        ClientEntityEvents.ENTITY_LOAD.register(
            ClientEntityEvents.Load { entity, _ ->
                onEntityLoad(entity)
            },
        )
        ClientEntityEvents.ENTITY_UNLOAD.register(
            ClientEntityEvents.Unload { entity, _ ->
                onEntityUnload(entity)
            },
        )
        ClientPlayConnectionEvents.JOIN.register(
            ClientPlayConnectionEvents.Join { _, _, _ ->
                onClientJoin()
            },
        )
        ClientPlayConnectionEvents.DISCONNECT.register(
            ClientPlayConnectionEvents.Disconnect { _, _ ->
                onClientDisconnect()
            },
        )
        ClientTickEvents.START_CLIENT_TICK.register(
            ClientTickEvents.StartTick {
                onClientTickStart()
            },
        )
        ScreenEvents.AFTER_INIT.register(
            ScreenEvents.AfterInit { _, screen, _, _ ->
                ScreenEvents.remove(screen).register(
                    ScreenEvents.Remove { screen ->
                        onScreenRemoved(screen)
                    },
                )
            },
        )
        ClientChunkEvents.CHUNK_LOAD.register(
            ClientChunkEvents.Load { world, chunk ->
                onChunkLoad(chunk)
            },
        )
        ClientChunkEvents.CHUNK_UNLOAD.register(
            ClientChunkEvents.Unload { world, chunk ->
                if (chunk == null) return@Unload
                onChunkUnload(chunk)
            },
        )
    }

    private fun CommandDispatcher<FabricClientCommandSource>.register() {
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
                                    argument("name", string())
                                        .executes {
                                            CaptureController.start(it.getArgument("name", String::class.java))
                                            0
                                        },
                                ),
                        ).then(
                            literal("stop")
                                .executes {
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
