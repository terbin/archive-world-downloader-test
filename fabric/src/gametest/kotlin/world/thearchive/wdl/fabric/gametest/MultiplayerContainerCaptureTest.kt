package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.world.level.ChunkPos
import world.thearchive.wdl.harness.CaptureArtifacts
import world.thearchive.wdl.harness.NbtNormalizer
import java.nio.file.Path

/**
 * A chest filled on a vanilla dedicated server reaches the on-disk capture ONLY through WDL's
 * screen-close mirror, because the server never puts chest Items in the chunk packet. This is the
 * founding ender-chest-block-entity-not-reaching-save bug class expressed over a real connection,
 * with the client not its own local server so the multiplayer container path is the one under test.
 *
 * The driver connects to the dedicated server, fills a chest from the server console, opens it on
 * the client (the server syncs contents into the open menu), closes the screen (the close fires
 * Fabric's screen-remove event, which routes through DataInjectionHandler to copyFromScreenSlots and
 * observeOpenedGui), then captures. Layer 1 parses `region/r.0.0.mca`, normalizes, and checks the
 * chest's Items on disk against both a focused assertion and the checked-in golden. If the mirror
 * regresses, the on-disk chest is empty and the focused assertion fails with a precise message.
 */
class MultiplayerContainerCaptureTest : FabricClientGameTest {
    private companion object {
        const val CAPTURE_NAME = "mp-container-chest"

        // Air just above the superflat surface (grass at -61), inside the spawn chunk (0, 0).
        val CHEST_POS: BlockPos = BlockPos(2, -60, 2)
        val CHEST_CHUNK: ChunkPos = ChunkPos(CHEST_POS)
        const val DIAMOND_COUNT = 17

        // The player stands one block south of the chest (clear air gap) so the chest's south face is
        // in interaction reach and line of sight.
        const val PLAYER_X = 2
        const val PLAYER_Y = -60
        const val PLAYER_Z = 4

        const val BLOCK_SYNC_TICKS = 20
        const val SCAN_TICKS = 20
    }

    override fun runTest(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.onDedicatedServer(context) { server ->
            // Put the player in creative within reach of the chest, then fill the chest from the
            // server console so its Items exist authoritatively but are not in the chunk packet.
            server.runCommand("gamemode creative @a")
            server.runCommand("tp @a $PLAYER_X $PLAYER_Y $PLAYER_Z")
            server.runCommand(
                "setblock ${CHEST_POS.x} ${CHEST_POS.y} ${CHEST_POS.z} " +
                    "minecraft:chest[facing=north]{Items:[{Slot:0b,id:\"minecraft:diamond\",count:$DIAMOND_COUNT}]}",
            )
            context.waitTicks(BLOCK_SYNC_TICKS)

            MultiplayerCaptureDriver.startCapture(context, CAPTURE_NAME)
            context.waitTicks(SCAN_TICKS)

            // Open then close the chest. The screen-close mirror, not the open, is what captures the
            // contents over the real connection, so the close is the operative step this scenario pins.
            MultiplayerCaptureDriver.openAndCloseContainer(context, CHEST_POS)

            MultiplayerCaptureDriver.stopCaptureAndDrain(context)

            verifyCapture(MultiplayerCaptureDriver.captureRegionFile(context, CAPTURE_NAME))
        }
    }

    private fun verifyCapture(regionFile: Path) {
        val chunk =
            CaptureArtifacts.readChunk(regionFile, CHEST_CHUNK)
                ?: throw AssertionError("no captured chunk $CHEST_CHUNK in $regionFile")
        val normalized = NbtNormalizer.normalizeChunk(chunk)

        assertChestItems(normalized)
        MultiplayerCaptureDriver.verifyAgainstGolden(normalized, CAPTURE_NAME)
    }

    // The focused multiplayer-container pin: the chest reached the save at the placed position with
    // its diamonds intact, which can only happen through the screen-close mirror over the real
    // connection. Independent of the golden so it fails with a precise message if the mirror regresses
    // to the empty-stub shape.
    private fun assertChestItems(chunk: CompoundTag) {
        val blockEntities =
            chunk.getList("block_entities", Tag.TAG_COMPOUND.toInt())
                ?: throw AssertionError("chunk has no block_entities list")
        val chest =
            blockEntities
                .filterIsInstance<CompoundTag>()
                .firstOrNull { it.getInt("x") == CHEST_POS.x && it.getInt("y") == CHEST_POS.y && it.getInt("z") == CHEST_POS.z }
                ?: throw AssertionError("no block entity at $CHEST_POS; block_entities=$blockEntities")
        if (chest.getString("id") != "minecraft:chest") {
            throw AssertionError("block entity at $CHEST_POS is not a chest: ${chest.getString("id")}")
        }
        val items =
            chest.getList("Items", Tag.TAG_COMPOUND.toInt())
                ?: throw AssertionError("captured chest has no Items; the screen-close mirror regressed: $chest")
        val slotZero =
            items.filterIsInstance<CompoundTag>().firstOrNull { it.getInt("Slot") == 0 }
                ?: throw AssertionError("captured chest slot 0 is empty; the screen-close mirror regressed: $items")
        if (slotZero.getString("id") != "minecraft:diamond" || slotZero.getInt("count") != DIAMOND_COUNT) {
            throw AssertionError("captured chest slot 0 is not $DIAMOND_COUNT diamonds: $slotZero")
        }
    }
}
