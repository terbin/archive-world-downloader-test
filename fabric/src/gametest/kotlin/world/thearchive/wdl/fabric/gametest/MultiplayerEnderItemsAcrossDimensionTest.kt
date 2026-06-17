package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.world.item.Items
import net.minecraft.world.level.Level
import world.thearchive.wdl.harness.CaptureArtifacts
import world.thearchive.wdl.harness.NbtNormalizer
import java.util.UUID

/**
 * An overworld-captured creative player's ender items survive a dimension swap and still reach both
 * on-disk player save paths. The player opens an ender chest in the overworld so the synced emerald
 * is mirrored into the capture, then teleports to the nether before the capture stops. The respawn
 * rebuilds the player with a fresh empty ender container, so the only thing that can restore the
 * overworld emerald to disk is the capture's own mirror; a single save path or a stale overworld
 * reference would not be enough.
 *
 * The diamond placed in the hotbar stays in the inventory across the swap because the server always
 * re-syncs the player's own inventory; the ender contents are not re-synced after the swap, which is
 * exactly why the live ender container is empty in the nether and the mirror has to carry the emerald.
 */
class MultiplayerEnderItemsAcrossDimensionTest : FabricClientGameTest {
    private companion object {
        const val CAPTURE_NAME = "ender-items-overworld-to-nether"

        // On the superflat surface (grass at -61), inside the spawn chunk (0, 0).
        val ENDER_CHEST_POS: BlockPos = BlockPos(2, -60, 2)

        // The player stands one block south of the ender chest (clear air gap) so its south face is
        // in interaction reach and line of sight.
        const val PLAYER_X = 2
        const val PLAYER_Y = -60
        const val PLAYER_Z = 4

        // Nether teleport target. The creative player is invulnerable, so the exact landing spot does
        // not matter; a fixed mid-air Y keeps the swap deterministic.
        const val NETHER_X = 2
        const val NETHER_Y = 100
        const val NETHER_Z = 2

        const val DIAMOND_COUNT = 17
        const val EMERALD_COUNT = 13

        const val BLOCK_SYNC_TICKS = 20
        const val SCAN_TICKS = 20
        const val RESPAWN_TICKS = 40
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
            // Opening then closing the ender chest in the overworld mirrors the synced ender slots into
            // the capture, so the emerald lives in the mirror that outlives the dimension swap.
            MultiplayerCaptureDriver.openAndCloseContainer(context, ENDER_CHEST_POS)

            // Swap dimensions mid-capture. On the server this changes the player's dimension and sends
            // the client a respawn packet, so handleRespawn rebuilds the LocalPlayer in the nether with
            // a fresh empty ender container.
            server.runCommand("execute in minecraft:the_nether run tp @a $NETHER_X $NETHER_Y $NETHER_Z")
            context.waitTicks(RESPAWN_TICKS)
            assertSwappedToNetherWithEmptyEnderContainer(context)

            MultiplayerCaptureDriver.stopCaptureAndDrain(context)

            verifyBothPaths(context, resolveClientUuid(context))
        }
    }

    // The isolation precondition: the live player has swapped to the nether and its ender container is
    // empty, so the only remaining source of the overworld emerald is the capture's mirror. The diamond
    // stayed in the inventory across the respawn (the server re-syncs the player's own inventory).
    private fun assertSwappedToNetherWithEmptyEnderContainer(context: ClientGameTestContext) {
        context.runOnClient<RuntimeException> { minecraft ->
            val player = minecraft.player ?: error("client player missing after the dimension swap")
            val level = minecraft.level ?: error("client level missing after the dimension swap")
            if (level.dimension() != Level.NETHER) {
                error("client did not swap to the nether; live dimension is ${level.dimension().location()}")
            }
            if (!player.enderChestInventory.isEmpty) {
                error(
                    "post-swap live ender container is not empty, so the mirror would not be the sole " +
                        "EnderItems source; the scenario no longer isolates the mirror",
                )
            }
            val hotbarZero = player.inventory.getItem(0)
            if (hotbarZero.item != Items.DIAMOND || hotbarZero.count != DIAMOND_COUNT) {
                error("post-swap live inventory slot 0 is not $DIAMOND_COUNT diamonds: $hotbarZero")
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
        assertPlayerContents(player, "playerdata/$uuid.dat", uuid)
        assertDimensionAbsent(player)

        val levelData =
            CaptureArtifacts.readLevelData(MultiplayerCaptureDriver.captureLevelData(context, CAPTURE_NAME))
        val data = NbtNormalizer.normalizeLevelData(levelData).getCompound("Data")
        val levelPlayer = data.getCompound("Player")
        assertPlayerContents(levelPlayer, "level.dat Player", uuid)
        assertNetherDimension(levelPlayer)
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

    // The capture stopped in the nether, so the level.dat Player block records the nether as the final
    // dimension (the field singleplayer load reads to place the player). This also confirms the nether
    // LocalPlayer was the emit source, not a stale overworld reference.
    private fun assertNetherDimension(levelPlayer: CompoundTag) {
        val dimension = levelPlayer.getString("Dimension")
        if (dimension != "minecraft:the_nether") {
            throw AssertionError("level.dat Player Dimension is \"$dimension\", expected minecraft:the_nether")
        }
    }

    // The client capture writes Dimension only into the level.dat Player block; the per-player file
    // omits it, matching a vanilla client save.
    private fun assertDimensionAbsent(player: CompoundTag) {
        if (player.contains("Dimension")) {
            throw AssertionError(
                "playerdata carried a Dimension key; the client capture writes Dimension only to the " +
                    "level.dat Player block: $player",
            )
        }
    }
}
