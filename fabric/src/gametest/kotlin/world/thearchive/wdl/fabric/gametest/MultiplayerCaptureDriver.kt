package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.client.gui.screens.inventory.ContainerScreen
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EntityType
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.harness.NbtDiff
import world.thearchive.wdl.harness.Snbt
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText

/**
 * Shared driver for the multiplayer client-gametest scenarios. Boots an in-process vanilla
 * dedicated server (WDL is a client-env mod, so it does not load there), connects the WDL client
 * over a real connection so the multiplayer code paths fire, and exposes the capture lifecycle and
 * on-disk artifact resolution every multiplayer scenario shares. Layer 1 (the `common` test-fixtures
 * diff engine) is consumed unchanged.
 */
internal object MultiplayerCaptureDriver {
    const val DEFAULT_DRAIN_TIMEOUT_TICKS = 600

    // Tick budgets for the open/close screen helpers. CONTENT_SYNC_TICKS lets the server sync the
    // container contents into the open menu; OBSERVE_TICKS lets the screen-close mirror observe and
    // record them before the scenario moves on.
    const val CONTENT_SYNC_TICKS = 10
    const val OBSERVE_TICKS = 10

    private const val REGENERATE_PROPERTY = "wdl.harness.regenerateGolden"
    private const val GOLDEN_SOURCE_DIR_PROPERTY = "wdl.harness.goldenSourceDir"

    // Boots the dedicated server, connects the client, waits for the spawn chunks, runs the scenario
    // with the server handle, then ends on the title screen (the framework fails a run that does not
    // finish there).
    fun onDedicatedServer(
        context: ClientGameTestContext,
        scenario: (server: TestDedicatedServerContext) -> Unit,
    ) {
        CaptureErrorGuard.reset()
        context.worldBuilder().createServer().use { server ->
            server.connect().use { connection ->
                connection.clientWorld.waitForChunksDownload()
                scenario(server)
            }
        }
        context.waitForScreen(TitleScreen::class.java)
        CaptureErrorGuard.assertClean()
    }

    // Boots the dedicated server, runs the first session over one connection, disconnects, then runs the
    // second session over a fresh reconnection to the SAME server, ending on the title screen. The
    // reconnect rebuilds the client with an empty live ender container (ender contents sync server-side
    // only on chest open), which the resume scenarios depend on: it makes the prior session's on-disk
    // recovery the sole source of any restored ender items. Each session lambda receives the same server
    // handle for console commands.
    fun onDedicatedServerAcrossReconnect(
        context: ClientGameTestContext,
        firstSession: (server: TestDedicatedServerContext) -> Unit,
        secondSession: (server: TestDedicatedServerContext) -> Unit,
    ) {
        CaptureErrorGuard.reset()
        context.worldBuilder().createServer().use { server ->
            server.connect().use { connection ->
                connection.clientWorld.waitForChunksDownload()
                firstSession(server)
            }
            server.connect().use { connection ->
                connection.clientWorld.waitForChunksDownload()
                secondSession(server)
            }
        }
        context.waitForScreen(TitleScreen::class.java)
        CaptureErrorGuard.assertClean()
    }

    fun startCapture(
        context: ClientGameTestContext,
        captureName: String,
    ) {
        context.runOnClient<RuntimeException> {
            CaptureController.start(captureName, verbatim = true, confirmed = true)
        }
        context.waitFor { CaptureController.isCapturing }
    }

    fun stopCaptureAndDrain(
        context: ClientGameTestContext,
        drainTimeoutTicks: Int = DEFAULT_DRAIN_TIMEOUT_TICKS,
    ) {
        context.runOnClient<RuntimeException> { CaptureController.stop() }
        context.waitFor({ !CaptureController.isCapturing }, drainTimeoutTicks)
    }

    // Opens the block at pos by hitting its south face (toward the player) so the server accepts the
    // interaction: useItemOn's HEAD mixin stashes the block entity as lastInteractedBlockEntity and the
    // use-block packet asks the server to open the menu. Waits for the synced menu, then closes the
    // screen so the screen-close mirror (the Fabric remove event WDL hooks) writes the synced slots into
    // the capture; opening alone is not enough, because the mirror runs on close. Every scenario shares
    // the south-face approach, so the face is fixed here rather than passed in.
    fun openAndCloseContainer(
        context: ClientGameTestContext,
        pos: BlockPos,
    ) {
        context.runOnClient<RuntimeException> { minecraft ->
            val player = minecraft.player ?: error("client player missing")
            val gameMode = minecraft.gameMode ?: error("client game mode missing")
            val southFace = Vec3(pos.x + 0.5, pos.y + 0.5, pos.z + 1.0)
            val hit = BlockHitResult(southFace, Direction.SOUTH, pos, false)
            gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit)
        }
        context.waitForScreen(ContainerScreen::class.java)
        context.waitTicks(CONTENT_SYNC_TICKS)

        context.runOnClient<RuntimeException> { minecraft ->
            minecraft.player?.closeContainer()
        }
        context.waitForScreen(null as Class<out Screen>?)
        context.waitTicks(OBSERVE_TICKS)
    }

    // Opens the chest minecart on the client by interacting with it. interact(player, entity, hand) is
    // the method MultiPlayerGameModeMixin hooks; it asks the server to open the container menu so the
    // vehicle inventory, which is not synced to the client until a menu opens, reaches the client. Waits
    // for the synced menu, then closes the screen so the screen-close mirror writes the synced slots onto
    // the live entity.
    fun openAndCloseMinecart(context: ClientGameTestContext) {
        context.runOnClient<RuntimeException> { minecraft ->
            val player = minecraft.player ?: error("client player missing")
            val gameMode = minecraft.gameMode ?: error("client game mode missing")
            val minecart =
                minecraft.level
                    ?.entitiesForRendering()
                    ?.firstOrNull { it.type == EntityType.CHEST_MINECART }
                    ?: error("chest minecart not present on the client")
            gameMode.interact(player, minecart, InteractionHand.MAIN_HAND)
        }
        context.waitForScreen(ContainerScreen::class.java)
        context.waitTicks(CONTENT_SYNC_TICKS)

        context.runOnClient<RuntimeException> { minecraft ->
            minecraft.player?.closeContainer()
        }
        context.waitForScreen(null as Class<out Screen>?)
        context.waitTicks(OBSERVE_TICKS)
    }

    // Resolves <save>/<captureName>/<regionDirectory>/r.0.0.mca. The block region is "region"; the
    // entities region (a separate RegionFileWriter target) is "entities".
    fun captureRegionFile(
        context: ClientGameTestContext,
        captureName: String,
        regionDirectory: String = "region",
    ): Path {
        val savesDir = context.computeOnClient<Path, RuntimeException> { it.levelSource.baseDir }
        return savesDir.resolve(captureName).resolve(regionDirectory).resolve("r.0.0.mca")
    }

    // Resolves <save>/<captureName>/wdl/download.jsonl, the session report the finalize path writes
    // before isCapturing flips false. By the time stopCaptureAndDrain returns the row is already on
    // disk (onDrainComplete writes the report ahead of clearing isCapturing).
    fun captureSessionReport(
        context: ClientGameTestContext,
        captureName: String,
    ): Path {
        val savesDir = context.computeOnClient<Path, RuntimeException> { it.levelSource.baseDir }
        return savesDir.resolve(captureName).resolve("wdl").resolve("download.jsonl")
    }

    // Resolves <save>/<captureName>/level.dat, the world data file the stop drain writes. Its root
    // is { Data: { ..., Player: {...} } }; the captured player lives at Data -> Player. Written
    // before isCapturing flips false, same as the region and session report.
    fun captureLevelData(
        context: ClientGameTestContext,
        captureName: String,
    ): Path {
        val savesDir = context.computeOnClient<Path, RuntimeException> { it.levelSource.baseDir }
        return savesDir.resolve(captureName).resolve("level.dat")
    }

    // Resolves <save>/<captureName>/playerdata/<uuid>.dat, the per-player save the stop drain writes
    // for the connected client. PlayerStorable names the file <uuid>.dat; pass the live mc.player.uuid
    // (the offline-mode Player0 uuid on the dedicated driver) rather than hardcoding it.
    fun capturePlayerData(
        context: ClientGameTestContext,
        captureName: String,
        uuid: UUID,
    ): Path {
        val savesDir = context.computeOnClient<Path, RuntimeException> { it.levelSource.baseDir }
        return savesDir.resolve(captureName).resolve("playerdata").resolve("$uuid.dat")
    }

    // Round-trip golden scaffold. In regen mode (-Pwdl.harness.regenerateGolden) writes the normalized
    // capture to the golden source path; otherwise diffs against the checked-in golden and throws on
    // the first divergence. The layout is wdl/harness/golden/<captureName>/region.0.0.snbt.
    fun verifyAgainstGolden(
        normalized: CompoundTag,
        captureName: String,
    ) {
        val goldenSourceDir = System.getProperty(GOLDEN_SOURCE_DIR_PROPERTY)
        if (System.getProperty(REGENERATE_PROPERTY) == "true" && goldenSourceDir != null) {
            val goldenPath = Path.of(goldenSourceDir, captureName, "region.0.0.snbt")
            goldenPath.createParentDirectories()
            goldenPath.writeText(Snbt.write(normalized))
            return
        }

        val goldenResource = "/wdl/harness/golden/$captureName/region.0.0.snbt"
        val goldenText =
            MultiplayerCaptureDriver::class.java
                .getResourceAsStream(goldenResource)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: throw AssertionError("golden $goldenResource missing; run with -P$REGENERATE_PROPERTY")
        val difference = NbtDiff.diff(Snbt.read(goldenText), normalized)
        if (difference != null) {
            throw AssertionError("captured chunk diverged from golden: $difference")
        }
    }
}
