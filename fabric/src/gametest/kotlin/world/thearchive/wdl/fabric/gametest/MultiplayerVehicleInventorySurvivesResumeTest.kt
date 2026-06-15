package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.Minecraft
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.vehicle.ContainerEntity
import net.minecraft.world.level.ChunkPos
import world.thearchive.wdl.harness.CaptureArtifacts
import java.nio.file.Path

/**
 * Resuming a multiplayer capture into a folder that already holds a prior session's save keeps that
 * session's captured chest-minecart inventory, even when the resumed client never reopens the
 * minecart. The first capture fills a chest minecart on the server, opens and closes it so the
 * screen-close mirror writes the diamonds onto the live entity, and stops, writing the filled
 * minecart into the folder's entities region. The client then reconnects, which rebuilds it with an
 * empty live minecart (a container vehicle's inventory syncs server-side only on a menu open). The
 * second capture resumes into the same folder and stops without ever reopening the minecart.
 *
 * The empty live minecart is the point: with nothing in it, the only thing that can restore the
 * diamonds to disk is the drain-start recovery that stages the prior entities NBT and re-hydrates the
 * live entity from it. If that recovery regresses, the second capture's scan caches the empty live
 * minecart and the stop overwrites the disk's captured items with empty entity NBT, and the
 * assertion fails.
 *
 * Timing differs from the ender-items resume sibling. The ender-items recovery seeds a mirror and
 * leaves the live ender container empty until injection at stop, so emptiness can be asserted right
 * before stop. The entity recovery re-hydrates the live minecart directly during the capture 2 start
 * scan, so the anti-vacuity emptiness assertion runs after the reconnect but before capture 2 starts;
 * a complementary non-empty assertion after the start scan corroborates that the live re-hydration
 * fired.
 */
class MultiplayerVehicleInventorySurvivesResumeTest : FabricClientGameTest {
    private companion object {
        const val CAPTURE_NAME = "vehicle-inventory-resumed"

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
        MultiplayerCaptureDriver.onDedicatedServerAcrossReconnect(
            context,
            firstSession = { server ->
                server.runCommand("gamemode creative @a")
                server.runCommand("tp @a $PLAYER_X $PLAYER_Y $PLAYER_Z")
                server.runCommand(
                    "summon $MINECART_ID $MINECART_X $MINECART_Y $MINECART_Z " +
                        "{Items:[{Slot:0b,id:\"minecraft:diamond\",count:$DIAMOND_COUNT}]}",
                )
                context.waitTicks(ENTITY_SYNC_TICKS)

                // Capture 1 writes the filled minecart into the folder's entities region: open and
                // close it so the screen-close mirror fills the live entity, then stop.
                MultiplayerCaptureDriver.startCapture(context, CAPTURE_NAME)
                context.waitTicks(SCAN_TICKS)
                MultiplayerCaptureDriver.openAndCloseMinecart(context)
                MultiplayerCaptureDriver.stopCaptureAndDrain(context)
            },
            secondSession = { server ->
                // The reconnected client's minecart is empty (its inventory is not synced until a menu
                // opens), so the resume must rebuild the items from the prior entities region.
                server.runCommand("tp @a $PLAYER_X $PLAYER_Y $PLAYER_Z")
                context.waitTicks(ENTITY_SYNC_TICKS)
                assertLiveMinecartEmpty(context)

                // Start fires EntityRecoveryScanner.run (staging the prior entities NBT) and the start
                // scan's CachedEntity.cache re-hydrates the live empty minecart from it.
                MultiplayerCaptureDriver.startCapture(context, CAPTURE_NAME)
                context.waitTicks(SCAN_TICKS)
                assertLiveMinecartRecovered(context)

                // Stop without reopening the minecart: only the drain-start recovery can carry the
                // diamonds to disk now.
                MultiplayerCaptureDriver.stopCaptureAndDrain(context)

                val resumedEntities =
                    MultiplayerCaptureDriver.captureRegionFile(context, CAPTURE_NAME, "entities")
                assertResumedMinecartHasDiamonds(resumedEntities)
            },
        )
    }

    // The anti-vacuity precondition: the reconnected live minecart is empty, so the resume recovery is
    // the sole source of the on-disk items. Runs before capture 2 starts because the start scan
    // re-hydrates the live entity directly; asserting emptiness after the scan would prove nothing.
    private fun assertLiveMinecartEmpty(context: ClientGameTestContext) {
        context.runOnClient<RuntimeException> { minecraft ->
            if (!liveMinecart(minecraft).isChestVehicleEmpty) {
                error(
                    "reconnected live chest minecart is not empty before capture 2 starts, so the " +
                        "resume recovery would not be the sole source of the on-disk items; the " +
                        "scenario no longer isolates the entity resume recovery",
                )
            }
        }
    }

    // Positive corroboration: the drain-start recovery re-hydrated the live minecart during the
    // capture 2 start scan (EntityRecoveryScanner staged the prior NBT and CachedEntity.cache took the
    // cross-session branch). If this is still empty, the recovery never fired.
    private fun assertLiveMinecartRecovered(context: ClientGameTestContext) {
        context.runOnClient<RuntimeException> { minecraft ->
            if (liveMinecart(minecraft).isChestVehicleEmpty) {
                error(
                    "live chest minecart is still empty after the capture 2 start scan; the drain-start " +
                        "recovery did not re-hydrate it (EntityRecoveryScanner staged nothing or " +
                        "CachedEntity.cache skipped the cross-session branch)",
                )
            }
        }
    }

    private fun liveMinecart(minecraft: Minecraft): ContainerEntity {
        val entity =
            minecraft.level
                ?.entitiesForRendering()
                ?.firstOrNull { it.type == EntityType.CHEST_MINECART }
                ?: error("chest minecart not present on the client after the reconnect")
        return entity as? ContainerEntity
            ?: error("the chest minecart entity is not a ContainerEntity: $entity")
    }

    // The resume-recovery pin: capture 2 stopped without ever reopening the minecart, so the only thing
    // that can put the diamonds back into the resumed entities region is the drain-start recovery
    // re-hydrating the empty live minecart from capture 1's on-disk inventory. If the recovery
    // regressed, the resumed stop wrote the empty live minecart and the Items list is gone.
    private fun assertResumedMinecartHasDiamonds(entitiesRegion: Path) {
        val minecart = readMinecart(entitiesRegion)
        val items =
            minecart.getList("Items", Tag.TAG_COMPOUND.toInt())?.filterIsInstance<CompoundTag>()
                ?: throw AssertionError(
                    "resumed minecart has no Items; the entity resume recovery overwrote capture 1's " +
                        "inventory with empty NBT (EntityRecoveryScanner / CachedEntity.cache regressed): $minecart",
                )
        val slotZero =
            items.firstOrNull { it.getInt("Slot") == 0 }
                ?: throw AssertionError("resumed minecart slot 0 is empty: $items")
        if (slotZero.getString("id") != "minecraft:diamond" || slotZero.getInt("count") != DIAMOND_COUNT) {
            throw AssertionError("resumed minecart slot 0 is not $DIAMOND_COUNT diamonds: $slotZero")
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
