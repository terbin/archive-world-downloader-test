package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import world.thearchive.wdl.harness.CaptureArtifacts
import world.thearchive.wdl.harness.NbtNormalizer
import java.util.UUID

/**
 * Resuming a multiplayer capture into a folder that already holds a prior session's save keeps that
 * session's captured ender items, even when the resumed client never reopens the chest. The first
 * capture fills the player's ender slot on the server, opens and closes an ender chest so the synced
 * emerald is mirrored into the save, and stops, writing the emerald into the folder's level.dat and
 * playerdata. The client then reconnects, which rebuilds it with an empty live ender container (ender
 * contents sync server-side only on a chest open). The second capture resumes into the same folder and
 * stops without ever reopening the chest.
 *
 * The empty live container is the point: with nothing in the live ender chest, the only thing that can
 * restore the emerald to disk is the drain-start recovery that re-seeds the captured ender items from
 * the prior level.dat. If that recovery regresses, the second capture's stop snapshots the empty live
 * container and overwrites both player save paths with an empty ender list, and the assertion fails. The
 * emerald is asserted present in BOTH playerdata/<uuid>.dat and the level.dat Player block, the two
 * writers the recovered mirror feeds at stop.
 */
class MultiplayerEnderItemsSurviveResumeTest : FabricClientGameTest {
    private companion object {
        const val CAPTURE_NAME = "ender-items-resumed"

        // On the superflat surface (grass at -61), inside the spawn chunk (0, 0).
        val ENDER_CHEST_POS: BlockPos = BlockPos(2, -60, 2)

        // The player stands one block south of the ender chest (clear air gap) so its south face is
        // in interaction reach and line of sight.
        const val PLAYER_X = 2
        const val PLAYER_Y = -60
        const val PLAYER_Z = 4

        const val EMERALD_COUNT = 13

        const val BLOCK_SYNC_TICKS = 20
        const val SCAN_TICKS = 20
    }

    override fun runTest(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.onDedicatedServerAcrossReconnect(
            context,
            firstSession = { server ->
                server.runCommand("gamemode creative @a")
                server.runCommand("tp @a $PLAYER_X $PLAYER_Y $PLAYER_Z")
                // The ender slot is authoritative on the server but reaches the client only once the
                // ender chest menu opens.
                server.runCommand("item replace entity @a enderchest.0 with minecraft:emerald $EMERALD_COUNT")
                server.runCommand(
                    "setblock ${ENDER_CHEST_POS.x} ${ENDER_CHEST_POS.y} ${ENDER_CHEST_POS.z} minecraft:ender_chest",
                )
                context.waitTicks(BLOCK_SYNC_TICKS)

                // Capture 1 writes the emerald into the folder's level.dat and playerdata: open and close
                // the chest so the synced ender slots mirror into the capture, then stop.
                MultiplayerCaptureDriver.startCapture(context, CAPTURE_NAME)
                context.waitTicks(SCAN_TICKS)
                MultiplayerCaptureDriver.openAndCloseContainer(context, ENDER_CHEST_POS)
                MultiplayerCaptureDriver.stopCaptureAndDrain(context)
            },
            secondSession = { _ ->
                // The reconnected client's live ender container is empty (ender contents are not synced
                // until a chest opens), so the resume must rebuild the ender items from the prior level.dat.
                MultiplayerCaptureDriver.startCapture(context, CAPTURE_NAME)
                context.waitTicks(SCAN_TICKS)
                assertLiveEnderContainerEmpty(context)
                // Stop without reopening the chest: only the drain-start recovery can carry the emerald to
                // disk now.
                MultiplayerCaptureDriver.stopCaptureAndDrain(context)

                verifyBothPaths(context, resolveClientUuid(context))
            },
        )
    }

    // The isolation precondition: the reconnected live player has an empty ender container, so the only
    // remaining source of the prior session's emerald is the resume recovery. Without this the test would
    // be vacuous; a non-empty live container would write the emerald regardless of recovery.
    private fun assertLiveEnderContainerEmpty(context: ClientGameTestContext) {
        context.runOnClient<RuntimeException> { minecraft ->
            val player = minecraft.player ?: error("client player missing after the reconnect")
            if (!player.enderChestInventory.isEmpty) {
                error(
                    "reconnected live ender container is not empty, so the recovery would not be the sole " +
                        "EnderItems source; the scenario no longer isolates the resume recovery",
                )
            }
        }
    }

    private fun resolveClientUuid(context: ClientGameTestContext): UUID =
        context.computeOnClient<UUID, RuntimeException> { minecraft ->
            minecraft.player?.uuid ?: error("client player missing")
        }

    private fun verifyBothPaths(
        context: ClientGameTestContext,
        uuid: UUID,
    ) {
        val playerData =
            CaptureArtifacts.readPlayer(MultiplayerCaptureDriver.capturePlayerData(context, CAPTURE_NAME, uuid))
        val player = NbtNormalizer.normalizePlayer(playerData)
        assertEnderEmerald(player, "playerdata/$uuid.dat")

        val levelData =
            CaptureArtifacts.readLevelData(MultiplayerCaptureDriver.captureLevelData(context, CAPTURE_NAME))
        val levelPlayer = NbtNormalizer.normalizeLevelData(levelData).getCompound("Data").getCompound("Player")
        assertEnderEmerald(levelPlayer, "level.dat Player")
    }

    // The resume-recovery pin: the prior session's emerald survives in whichever player save this is. If
    // the recovery regressed, the resumed stop wrote an empty ender list here and slot 0 is missing.
    private fun assertEnderEmerald(
        player: CompoundTag,
        label: String,
    ) {
        val items = player.getList("EnderItems", Tag.TAG_COMPOUND.toInt())
        val slotZero =
            items.filterIsInstance<CompoundTag>().firstOrNull { it.getInt("Slot") == 0 }
                ?: throw AssertionError(
                    "$label EnderItems slot 0 is empty; the resume overwrote the prior session's ender " +
                        "items with an empty list (PlayerEnderItemsRecovery regressed): $items",
                )
        if (slotZero.getString("id") != "minecraft:emerald" || slotZero.getInt("count") != EMERALD_COUNT) {
            throw AssertionError("$label EnderItems slot 0 is not $EMERALD_COUNT emeralds: $slotZero")
        }
    }
}
