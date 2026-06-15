package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import world.thearchive.wdl.harness.CaptureArtifacts
import world.thearchive.wdl.harness.NbtNormalizer
import java.util.UUID

/**
 * A creative multiplayer player's inventory and ender items reach BOTH on-disk player save paths:
 * the per-player playerdata/<uuid>.dat file and the Player block inside level.dat. The historic
 * ender-items loss lived in the gap between these two writers, so checking a single path is not
 * enough; this drives one real capture and reads both files off disk.
 *
 * Over a real connection the player's own inventory is always synced, so a diamond placed from the
 * server console is captured without any interaction. Ender items are not synced until the player
 * opens an ender chest, so the scenario sets an emerald in the server-side ender slot, places an
 * ender chest, and opens then closes it during the capture; the close mirrors the synced ender slots
 * into the capture (the same screen-close path the container scenarios exercise). The stop drain then
 * writes both files.
 *
 * Inventory, ender items, and the player UUID are asserted present and equal in both files. Dimension
 * is asserted only in the level.dat Player block: it is a server-only save key, so the client capture
 * writes it into level.dat (where singleplayer load reads it to place the player) and the playerdata
 * file faithfully omits it, exactly as a vanilla client save would. The focused assertion is the pin;
 * a normalized golden over the player NBT is the natural next add.
 */
class MultiplayerPlayerDataBothPathsTest : FabricClientGameTest {
    private companion object {
        const val CAPTURE_NAME = "player-inventory-and-ender-items"

        // On the superflat surface (grass at -61), inside the spawn chunk (0, 0).
        val ENDER_CHEST_POS: BlockPos = BlockPos(2, -60, 2)

        // The player stands one block south of the ender chest (clear air gap) so its south face is
        // in interaction reach and line of sight.
        const val PLAYER_X = 2
        const val PLAYER_Y = -60
        const val PLAYER_Z = 4

        const val DIAMOND_COUNT = 17
        const val EMERALD_COUNT = 13

        const val BLOCK_SYNC_TICKS = 20
        const val SCAN_TICKS = 20
    }

    override fun runTest(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.onDedicatedServer(context) { server ->
            server.runCommand("gamemode creative @a")
            server.runCommand("tp @a $PLAYER_X $PLAYER_Y $PLAYER_Z")
            // Inventory syncs to the client on its own; the ender slot is authoritative on the server
            // but reaches the client only once the ender chest menu opens.
            server.runCommand("item replace entity @a hotbar.0 with minecraft:diamond $DIAMOND_COUNT")
            server.runCommand("item replace entity @a enderchest.0 with minecraft:emerald $EMERALD_COUNT")
            server.runCommand(
                "setblock ${ENDER_CHEST_POS.x} ${ENDER_CHEST_POS.y} ${ENDER_CHEST_POS.z} minecraft:ender_chest",
            )
            context.waitTicks(BLOCK_SYNC_TICKS)

            MultiplayerCaptureDriver.startCapture(context, CAPTURE_NAME)
            context.waitTicks(SCAN_TICKS)
            // Opening then closing the ender chest mirrors the synced ender slots into the capture, so
            // the injected EnderItems reaches both save paths at stop.
            MultiplayerCaptureDriver.openAndCloseContainer(context, ENDER_CHEST_POS)
            MultiplayerCaptureDriver.stopCaptureAndDrain(context)

            verifyBothPaths(context, resolveClientUuid(context))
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
        assertPlayerContents(player, "playerdata/$uuid.dat", uuid)
        assertDimensionAbsent(player)

        val levelData =
            CaptureArtifacts.readLevelData(MultiplayerCaptureDriver.captureLevelData(context, CAPTURE_NAME))
        val data = NbtNormalizer.normalizeLevelData(levelData).getCompound("Data")
        val levelPlayer = data.getCompound("Player")
        assertPlayerContents(levelPlayer, "level.dat Player", uuid)
        assertLevelDimension(levelPlayer)
    }

    // The both-paths pin: inventory + ender items + identity must be present and correct in whichever
    // player save this is. If either writer regresses, the missing field fails with a precise message.
    private fun assertPlayerContents(
        player: CompoundTag,
        label: String,
        expectedUuid: UUID,
    ) {
        assertSlotZeroItem(player, "Inventory", "minecraft:diamond", DIAMOND_COUNT, label)
        assertSlotZeroItem(player, "EnderItems", "minecraft:emerald", EMERALD_COUNT, label)
        if (!player.hasUUID("UUID")) {
            throw AssertionError("$label has no UUID key: $player")
        }
        val actualUuid = player.getUUID("UUID")
        if (actualUuid != expectedUuid) {
            throw AssertionError("$label UUID $actualUuid does not match the captured player $expectedUuid")
        }
    }

    private fun assertSlotZeroItem(
        player: CompoundTag,
        listKey: String,
        expectedId: String,
        expectedCount: Int,
        label: String,
    ) {
        val items = player.getList(listKey, Tag.TAG_COMPOUND.toInt())
        val slotZero =
            items.filterIsInstance<CompoundTag>().firstOrNull { it.getInt("Slot") == 0 }
                ?: throw AssertionError("$label $listKey slot 0 is empty (nothing synced into the capture?): $items")
        if (slotZero.getString("id") != expectedId || slotZero.getInt("count") != expectedCount) {
            throw AssertionError("$label $listKey slot 0 is not $expectedCount $expectedId: $slotZero")
        }
    }

    private fun assertLevelDimension(levelPlayer: CompoundTag) {
        val dimension = levelPlayer.getString("Dimension")
        if (dimension != "minecraft:overworld") {
            throw AssertionError("level.dat Player Dimension is \"$dimension\", expected minecraft:overworld")
        }
    }

    // The client capture writes Dimension only into the level.dat Player block (the field singleplayer
    // load reads to place the player); the per-player file omits it, matching a vanilla client save.
    private fun assertDimensionAbsent(player: CompoundTag) {
        if (player.contains("Dimension")) {
            throw AssertionError(
                "playerdata carried a Dimension key; the client capture writes Dimension only to the " +
                    "level.dat Player block: $player",
            )
        }
    }
}
