@file:JvmName("Wdl")

package world.thearchive.wdl

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.SharedConstants
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import org.lwjgl.glfw.GLFW
import world.thearchive.wdl.config.WdlConfig
import world.thearchive.wdl.config.loadAndMigrate
import world.thearchive.wdl.storage.StoragePipeline
import world.thearchive.wdl.storage.WorldBackup
import world.thearchive.wdl.storage.WorldSizeScanner
import world.thearchive.wdl.update.UpdateCheck

internal val CURRENT_VERSION: Int = SharedConstants.getCurrentVersion().dataVersion.version
private val VERSION: String = LoaderInfo.version()
val captureKey: KeyMapping =
    KeyMapping(
        "$MOD_ID.key.toggle_capture",
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_F12,
        "$MOD_ID.key.categories",
    )
val downloadScreenKey: KeyMapping =
    KeyMapping(
        "$MOD_ID.key.open_download",
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_F10,
        "$MOD_ID.key.categories",
    )
val peekKey: KeyMapping =
    KeyMapping(
        "$MOD_ID.key.peek_detailed",
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_LEFT_ALT,
        "$MOD_ID.key.categories",
    )

internal val mc: Minecraft = Minecraft.getInstance()
internal lateinit var config: WdlConfig
    private set

fun initialize() {
    log.info("Initializing $MOD_NAME $VERSION")
    config = loadAndMigrate()
    UpdateCheck.start()
    Runtime.getRuntime().addShutdownHook(Thread(::onJvmShutdown, "wdl-shutdown"))
}

// JVM shutdown hook entry. Cancels every wdl-owned CoroutineScope so a drain
// or backup mid-write finalizes deterministically before JVM exit, rather
// than dying with the daemon-thread Dispatchers.IO pool. Each module's
// requestShutdown is idempotent and bounded by its own grace timeout, so a
// hung one cannot stall the hook indefinitely.
private fun onJvmShutdown() {
    StoragePipeline.requestShutdown()
    WorldBackup.requestShutdown()
    WorldSizeScanner.requestShutdown()
}
