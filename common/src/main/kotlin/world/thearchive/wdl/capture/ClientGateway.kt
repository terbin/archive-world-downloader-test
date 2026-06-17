package world.thearchive.wdl.capture

import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.server.IntegratedServer
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.mc
import java.nio.file.Path

// Narrow facade over the MC client singleton state CaptureController reads. Each
// member maps 1:1 onto a Minecraft field or method already touched in
// CaptureController.kt: deliberately the smallest spanning set, not a general
// MinecraftClient wrapper. Routing CaptureController through gateway instead of
// the package-global mc makes every state-transition path mockable without
// a live MC bootstrap. When CaptureController grows a new mc.* read, add a
// matching member here rather than reintroducing a direct mc import.
internal interface ClientGateway {
    val isLocalServer: Boolean
    val player: LocalPlayer?
    val level: ClientLevel?
    val connection: ClientPacketListener?
    val singleplayerServer: IntegratedServer?
    val levelSource: LevelStorageSource

    // Directory of the world the integrated server is running, the one holding
    // the live session.lock. Null on multiplayer. The source for the SP source-
    // world name and for the guard that refuses a download into the open world.
    val loadedWorldDirectory: Path?

    fun setScreen(screen: Screen?)

    fun execute(runnable: Runnable)
}

// Production implementation: thin getter-only delegation to the package-global
// mc. Object-typed so referencing it from CaptureController's default-field
// initializer does not eagerly trigger any MC read; the first `Minecraft.*`
// touch happens only when a gateway member is actually called.
internal object MinecraftClientGateway : ClientGateway {
    override val isLocalServer: Boolean get() = mc.isLocalServer
    override val player: LocalPlayer? get() = mc.player
    override val level: ClientLevel? get() = mc.level
    override val connection: ClientPacketListener? get() = mc.connection
    override val singleplayerServer: IntegratedServer? get() = mc.singleplayerServer
    override val levelSource: LevelStorageSource get() = mc.levelSource
    override val loadedWorldDirectory: Path? get() = mc.singleplayerServer?.getWorldPath(LevelResource.ROOT)

    override fun setScreen(screen: Screen?) = mc.setScreen(screen)

    override fun execute(runnable: Runnable) = mc.execute(runnable)
}
