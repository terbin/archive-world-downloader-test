package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext
import net.minecraft.core.BlockPos
import world.thearchive.wdl.harness.SessionReport

/**
 * The container tally counts each container once. Two facets, one connection:
 *
 * - Every ender chest block surfaces the one shared per-player ender inventory, so opening several
 *   ender chests in a session counts a single container, not one per block. The capture path counts
 *   the ender inventory itself on first sighting and skips the per-position container count for ender
 *   chest blocks.
 * - Reopening the same chest position does not re-count it: the per-position observation is gated so
 *   a second open of the same block adds nothing to the tally.
 *
 * Each facet runs its own capture (own save folder, own session report). The tally is read from the
 * on-disk download.jsonl, which the finalize path writes before the capture reports itself stopped,
 * so the count is a hard, light-independent pin.
 */
class MultiplayerContainerCountedOnceTest : FabricClientGameTest {
    private companion object {
        const val ENDER_CAPTURE = "ender-chest-count-once"
        const val CHEST_CAPTURE = "chest-reopen-count-once"

        // On the superflat surface (grass at -61), inside spawn chunk (0, 0).
        val ENDER_CHEST_A: BlockPos = BlockPos(2, -60, 2)
        val ENDER_CHEST_B: BlockPos = BlockPos(3, -60, 2)
        val CHEST_POS: BlockPos = BlockPos(2, -60, 2)

        // The player stands south of the blocks (clear air gap) so their south faces are in reach.
        const val PLAYER_X = 2
        const val PLAYER_Y = -60
        const val PLAYER_Z = 4

        const val BLOCK_SYNC_TICKS = 20
        const val SCAN_TICKS = 20
    }

    override fun runTest(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.onDedicatedServer(context) { server ->
            server.runCommand("gamemode creative @a")
            server.runCommand("tp @a $PLAYER_X $PLAYER_Y $PLAYER_Z")

            assertEnderChestsCountOnce(context, server)
            assertChestReopenCountsOnce(context, server)
        }
    }

    // Two ender chest blocks, each opened and closed; the shared ender inventory counts one
    // container. A regression to per-block counting records two.
    private fun assertEnderChestsCountOnce(
        context: ClientGameTestContext,
        server: TestDedicatedServerContext,
    ) {
        server.runCommand("setblock ${ENDER_CHEST_A.x} ${ENDER_CHEST_A.y} ${ENDER_CHEST_A.z} minecraft:ender_chest")
        server.runCommand("setblock ${ENDER_CHEST_B.x} ${ENDER_CHEST_B.y} ${ENDER_CHEST_B.z} minecraft:ender_chest")
        context.waitTicks(BLOCK_SYNC_TICKS)

        MultiplayerCaptureDriver.startCapture(context, ENDER_CAPTURE)
        context.waitTicks(SCAN_TICKS)
        MultiplayerCaptureDriver.openAndCloseContainer(context, ENDER_CHEST_A)
        MultiplayerCaptureDriver.openAndCloseContainer(context, ENDER_CHEST_B)
        MultiplayerCaptureDriver.stopCaptureAndDrain(context)

        val count =
            SessionReport.containerCount(MultiplayerCaptureDriver.captureSessionReport(context, ENDER_CAPTURE))
        if (count != 1) {
            throw AssertionError(
                "opened two ender chests sharing one inventory but the session counted $count " +
                    "containers; the shared ender inventory must count once, not once per block",
            )
        }
    }

    // One chest opened and closed twice; the second open of the same position adds nothing.
    private fun assertChestReopenCountsOnce(
        context: ClientGameTestContext,
        server: TestDedicatedServerContext,
    ) {
        server.runCommand("setblock ${CHEST_POS.x} ${CHEST_POS.y} ${CHEST_POS.z} minecraft:chest[facing=north]")
        context.waitTicks(BLOCK_SYNC_TICKS)

        MultiplayerCaptureDriver.startCapture(context, CHEST_CAPTURE)
        context.waitTicks(SCAN_TICKS)
        MultiplayerCaptureDriver.openAndCloseContainer(context, CHEST_POS)
        MultiplayerCaptureDriver.openAndCloseContainer(context, CHEST_POS)
        MultiplayerCaptureDriver.stopCaptureAndDrain(context)

        val count =
            SessionReport.containerCount(MultiplayerCaptureDriver.captureSessionReport(context, CHEST_CAPTURE))
        if (count != 1) {
            throw AssertionError(
                "opened the same chest twice but the session counted $count containers; a reopened " +
                    "position must not re-count",
            )
        }
    }
}
