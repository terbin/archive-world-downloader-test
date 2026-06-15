package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.ChestBlockEntity
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.harness.CaptureArtifacts
import world.thearchive.wdl.harness.NbtDiff
import world.thearchive.wdl.harness.NbtNormalizer
import world.thearchive.wdl.harness.Snbt
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText

/**
 * A block entity arriving mid-capture through
 * `LevelChunk.setBlockEntity` must reach `BlockEntityObservations` so its contents reach the
 * on-disk save. This is the general form of the founding ender-chest-block-entity-not-reaching-save
 * bug.
 *
 * The driver opens a deterministic superflat world (consistent settings pin the FLAT preset, seed
 * "1", no structures, no time or weather advance, no mob spawning), starts a WDL capture, then sets
 * a chest holding 17 diamonds directly onto the client `LevelChunk`. That `setBlockEntity` is the
 * exact intake the harness pins: it routes through `LevelChunkMixin` to a PACKET_CHUNK observation
 * carrying the item payload. Stopping the capture drains the cached chunk to `region/r.0.0.mca`,
 * which Layer 1 parses, normalizes, and checks: the chest's `Items` must hold the known stack on
 * disk. If the intake regresses, the observation never lands and the on-disk `Items` is empty.
 */
class BlockEntityMidCaptureTest : FabricClientGameTest {
    private companion object {
        const val CAPTURE_NAME = "block-entity-mid-capture"

        // Air just above the superflat surface (bedrock -64, dirt -63/-62, grass -61), inside the
        // spawn chunk (0, 0) so the capture-start scan caches it before the chest is placed.
        val CHEST_POS: BlockPos = BlockPos(2, -60, 2)
        val CHEST_CHUNK: ChunkPos = ChunkPos(CHEST_POS)
        const val DIAMOND_COUNT = 17

        // Ticks for the capture-start world scan to cache the spawn chunk, and for the placed
        // block entity to settle into the observation stream before stop.
        const val SCAN_TICKS = 20
        const val OBSERVE_TICKS = 10

        // The drain runs off the client thread; bound the wait so a hung drain fails loudly.
        const val DRAIN_TIMEOUT_TICKS = 600

        const val GOLDEN_RESOURCE = "/wdl/harness/golden/$CAPTURE_NAME/region.0.0.snbt"
        const val REGENERATE_PROPERTY = "wdl.harness.regenerateGolden"
        const val GOLDEN_SOURCE_DIR_PROPERTY = "wdl.harness.goldenSourceDir"
    }

    override fun runTest(context: ClientGameTestContext) {
        context
            .worldBuilder()
            .adjustSettings { it.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE) }
            .create()
            .use { singleplayer ->
                singleplayer.clientWorld.waitForChunksRender()
                // The lone single-player scenario; it drives CaptureController directly rather than
                // through MultiplayerCaptureDriver, so it arms the capture-error guard itself.
                CaptureErrorGuard.reset()

                context.runOnClient<RuntimeException> {
                    CaptureController.start(CAPTURE_NAME, verbatim = true, confirmed = true)
                }
                context.waitFor { CaptureController.isCapturing }
                context.waitTicks(SCAN_TICKS)

                context.runOnClient<RuntimeException> { minecraft ->
                    val level = minecraft.level ?: error("client level missing")
                    val chestState = Blocks.CHEST.defaultBlockState()
                    level.setBlock(CHEST_POS, chestState, Block.UPDATE_ALL)
                    // A fresh block-entity instance (not the empty one setBlock just created) so the
                    // chunk map put returns a different value and LevelChunkMixin re-observes it,
                    // this time carrying the diamonds.
                    val chest = ChestBlockEntity(CHEST_POS, chestState)
                    chest.setItem(0, ItemStack(Items.DIAMOND, DIAMOND_COUNT))
                    level.setBlockEntity(chest)
                }
                context.waitTicks(OBSERVE_TICKS)

                context.runOnClient<RuntimeException> { CaptureController.stop() }
                context.waitFor({ !CaptureController.isCapturing }, DRAIN_TIMEOUT_TICKS)

                val savesDir = context.computeOnClient<Path, RuntimeException> { it.levelSource.baseDir }
                val regionFile = savesDir.resolve(CAPTURE_NAME).resolve("region").resolve("r.0.0.mca")
                verifyCapture(regionFile)
            }
        CaptureErrorGuard.assertClean()
    }

    private fun verifyCapture(regionFile: Path) {
        val chunk =
            CaptureArtifacts.readChunk(regionFile, CHEST_CHUNK)
                ?: throw AssertionError("no captured chunk $CHEST_CHUNK in $regionFile")
        val normalized = NbtNormalizer.normalizeChunk(chunk)

        assertChestItems(normalized)

        val goldenSourceDir = System.getProperty(GOLDEN_SOURCE_DIR_PROPERTY)
        if (System.getProperty(REGENERATE_PROPERTY) == "true" && goldenSourceDir != null) {
            val goldenPath = Path.of(goldenSourceDir, CAPTURE_NAME, "region.0.0.snbt")
            goldenPath.createParentDirectories()
            goldenPath.writeText(Snbt.write(normalized))
            return
        }

        val goldenText =
            javaClass.getResourceAsStream(GOLDEN_RESOURCE)?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: throw AssertionError("golden $GOLDEN_RESOURCE missing; run with -P$REGENERATE_PROPERTY")
        val difference = NbtDiff.diff(Snbt.read(goldenText), normalized)
        if (difference != null) {
            throw AssertionError("captured chunk diverged from golden: $difference")
        }
    }

    // The focused pin: the chest block entity reached the save at the placed position with
    // its diamonds intact. Independent of the golden so it fails with a precise message if the
    // intake regresses to the empty-stub shape.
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
                ?: throw AssertionError("captured chest has no Items; the setBlockEntity intake regressed: $chest")
        val slotZero =
            items.filterIsInstance<CompoundTag>().firstOrNull { it.getInt("Slot") == 0 }
                ?: throw AssertionError("captured chest slot 0 is empty; the setBlockEntity intake regressed: $items")
        if (slotZero.getString("id") != "minecraft:diamond" || slotZero.getInt("count") != DIAMOND_COUNT) {
            throw AssertionError("captured chest slot 0 is not $DIAMOND_COUNT diamonds: $slotZero")
        }
    }
}
