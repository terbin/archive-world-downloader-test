package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.world.level.ChunkPos
import world.thearchive.wdl.harness.CaptureArtifacts
import java.nio.file.Path

/**
 * Entity-side session isolation: the multiplayer-only clearContent walk in SessionCache.clear
 * reverts a container vehicle's mirrored items between captures so the prior session's items do not
 * leak into the next session's save. The leak it defends requires the live Entity to survive between
 * captures with no chunk-unload and no disconnect-reload, which is exactly two captures on one
 * connection with the player stationary.
 *
 * Capture 1 opens and closes a chest minecart that was filled on the server. Over multiplayer the
 * minecart's inventory is not synced to the client until the menu opens, so the screen-close mirror
 * (DataInjectionHandler.captureEntity -> ContainerEntity.copyFromScreenSlots) is the only thing that
 * writes the items onto the live entity; capture 1's entities region then holds the filled minecart.
 * Capture 2 only starts (CaptureController.beginSession runs SessionCache.clear, whose clearContent
 * walk empties the live minecart) and stops without reopening; capture 2's entities region must hold
 * the minecart with no items. If the walk regresses, capture 2's scan re-caches the still-polluted
 * live entity and writes capture 1's items into capture 2's save, and the no-items assertion fails.
 */
class MultiplayerEntitySessionIsolationTest : FabricClientGameTest {
    private companion object {
        const val CAPTURE_ONE = "mp-entity-isolation-1"
        const val CAPTURE_TWO = "mp-entity-isolation-2"

        // Sitting on the superflat surface (grass at -61, top face at y -60), inside spawn chunk (0,0).
        const val MINECART_X = 2.5
        const val MINECART_Y = -60.0
        const val MINECART_Z = 2.5
        const val MINECART_ID = "minecraft:chest_minecart"
        const val DIAMOND_COUNT = 17

        // The player stands a block away so the minecart is in interaction reach.
        const val PLAYER_X = 2
        const val PLAYER_Y = -60
        const val PLAYER_Z = 4

        val MINECART_CHUNK: ChunkPos = ChunkPos(0, 0)

        const val ENTITY_SYNC_TICKS = 20
        const val SCAN_TICKS = 20
    }

    override fun runTest(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.onDedicatedServer(context) { server ->
            server.runCommand("gamemode creative @a")
            server.runCommand("tp @a $PLAYER_X $PLAYER_Y $PLAYER_Z")
            server.runCommand(
                "summon $MINECART_ID $MINECART_X $MINECART_Y $MINECART_Z " +
                    "{Items:[{Slot:0b,id:\"minecraft:diamond\",count:$DIAMOND_COUNT}]}",
            )
            context.waitTicks(ENTITY_SYNC_TICKS)

            // Capture 1: open and close the minecart so the screen-close mirror fills the live entity.
            MultiplayerCaptureDriver.startCapture(context, CAPTURE_ONE)
            context.waitTicks(SCAN_TICKS)
            MultiplayerCaptureDriver.openAndCloseMinecart(context)
            MultiplayerCaptureDriver.stopCaptureAndDrain(context)

            // Capture 2: start runs SessionCache.clear (reverting the live minecart); do NOT reopen.
            MultiplayerCaptureDriver.startCapture(context, CAPTURE_TWO)
            context.waitTicks(SCAN_TICKS)
            MultiplayerCaptureDriver.stopCaptureAndDrain(context)

            val captureOneEntities =
                MultiplayerCaptureDriver.captureRegionFile(context, CAPTURE_ONE, "entities")
            val captureTwoEntities =
                MultiplayerCaptureDriver.captureRegionFile(context, CAPTURE_TWO, "entities")
            assertMinecartHasDiamonds(captureOneEntities)
            assertMinecartHasNoItems(captureTwoEntities)
        }
    }

    // Positive corroboration: the screen-close mirror fired in capture 1, so the minecart reached
    // disk with its diamonds. This is what the clearContent walk must later revert.
    private fun assertMinecartHasDiamonds(entitiesRegion: Path) {
        val minecart = readMinecart(entitiesRegion)
        val items =
            minecart.getList("Items", Tag.TAG_COMPOUND.toInt())?.filterIsInstance<CompoundTag>()
                ?: throw AssertionError("capture 1 minecart has no Items; the screen-close mirror did not fire: $minecart")
        val slotZero =
            items.firstOrNull { it.getInt("Slot") == 0 }
                ?: throw AssertionError("capture 1 minecart slot 0 is empty: $items")
        if (slotZero.getString("id") != "minecraft:diamond" || slotZero.getInt("count") != DIAMOND_COUNT) {
            throw AssertionError("capture 1 minecart slot 0 is not $DIAMOND_COUNT diamonds: $slotZero")
        }
    }

    // The session-isolation pin: capture 2's minecart must carry no items. An empty chest vehicle
    // writes no Items key at all (ContainerHelper skips empty), so any present Items entry is a leak
    // from capture 1 surviving the clearContent revert.
    private fun assertMinecartHasNoItems(entitiesRegion: Path) {
        val minecart = readMinecart(entitiesRegion)
        val items =
            minecart.getList("Items", Tag.TAG_COMPOUND.toInt())?.filterIsInstance<CompoundTag>().orEmpty()
        if (items.isNotEmpty()) {
            throw AssertionError(
                "capture 2 minecart still holds ${items.size} item stack(s) from capture 1; the MP " +
                    "clearContent session-isolation walk regressed (SessionCache.clear). items=$items",
            )
        }
    }

    private fun readMinecart(entitiesRegion: Path): CompoundTag {
        val chunk =
            CaptureArtifacts.readChunk(entitiesRegion, MINECART_CHUNK)
                ?: throw AssertionError("no captured entities chunk $MINECART_CHUNK in $entitiesRegion")
        val entities =
            chunk.getList("Entities", Tag.TAG_COMPOUND.toInt())
                ?: throw AssertionError("entities chunk has no Entities list: $chunk")
        return entities
            .filterIsInstance<CompoundTag>()
            .firstOrNull { it.getString("id") == MINECART_ID }
            ?: throw AssertionError("no $MINECART_ID in the captured entities chunk: $entities")
    }
}
