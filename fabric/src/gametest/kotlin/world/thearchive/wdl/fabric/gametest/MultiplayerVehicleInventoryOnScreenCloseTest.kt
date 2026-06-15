package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.ContainerScreen
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.ChunkPos
import world.thearchive.wdl.harness.CaptureArtifacts
import java.nio.file.Path

/**
 * A container vehicle's inventory reaches the save only through the screen-close mirror, never from
 * merely opening the menu. Over multiplayer the chest minecart's inventory is not synced to the
 * client until the menu opens, and even then the items live in the open menu's slots, not on the
 * entity. Only the screen-close path (DataInjectionHandler.captureEntity ->
 * ContainerEntity.copyFromScreenSlots) writes them onto the live entity.
 *
 * The scenario fills a chest minecart on the server, starts a capture, opens the minecart, and stops
 * the capture while the menu is still open, so the close that would fire the mirror never happens.
 * The captured entities region must hold the minecart with no items: an empty chest vehicle writes
 * no Items key at all (ContainerHelper skips empty stacks), so any present Items entry would mean the
 * open alone leaked the contents. Closing the menu afterward only tidies the client back to a clean
 * teardown and lands after the capture has already drained.
 */
class MultiplayerVehicleInventoryOnScreenCloseTest : FabricClientGameTest {
    private companion object {
        const val CAPTURE_NAME = "vehicle-inventory-open-only"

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
        const val CONTENT_SYNC_TICKS = 10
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

            MultiplayerCaptureDriver.startCapture(context, CAPTURE_NAME)
            context.waitTicks(SCAN_TICKS)

            // Open the minecart and let the server sync its contents into the open menu, then stop the
            // capture with the menu STILL OPEN. The screen-close mirror never runs, so the live entity
            // stays empty even though the menu is fully populated.
            openMinecart(context)
            MultiplayerCaptureDriver.stopCaptureAndDrain(context)

            val capturedEntities =
                MultiplayerCaptureDriver.captureRegionFile(context, CAPTURE_NAME, "entities")
            assertMinecartHasNoItems(capturedEntities)

            // Clean teardown: close the menu so the connection ends on a normal in-game screen. This
            // fires the mirror, but the capture has already drained, so the read above is unaffected.
            context.runOnClient<RuntimeException> { minecraft ->
                minecraft.player?.closeContainer()
            }
            context.waitForScreen(null as Class<out Screen>?)
        }
    }

    private fun openMinecart(context: ClientGameTestContext) {
        // interact(player, entity, hand) is the method MultiPlayerGameModeMixin hooks; it stashes the
        // minecart as lastInteractedEntity and asks the server to open the container menu.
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
    }

    // The pin: the open-only capture recorded the minecart with no items. An empty chest vehicle
    // writes no Items key at all (ContainerHelper skips empty), so any present Items entry is the open
    // leaking contents the screen-close mirror is supposed to be the sole source of.
    private fun assertMinecartHasNoItems(entitiesRegion: Path) {
        val minecart = readMinecart(entitiesRegion)
        val items =
            minecart.getList("Items", Tag.TAG_COMPOUND.toInt())?.filterIsInstance<CompoundTag>().orEmpty()
        if (items.isNotEmpty()) {
            throw AssertionError(
                "open-only minecart holds ${items.size} item stack(s); opening the menu leaked the " +
                    "contents that should reach disk only through the screen-close mirror. items=$items",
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
