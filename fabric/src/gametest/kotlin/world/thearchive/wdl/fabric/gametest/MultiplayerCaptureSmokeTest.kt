package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.world.level.ChunkPos
import world.thearchive.wdl.harness.CaptureArtifacts
import world.thearchive.wdl.harness.NbtNormalizer
import java.nio.file.Path

/**
 * Driver proof for the multiplayer capture mode: the lowest-integration end-to-end MP capture, with
 * no screens or interaction. A block placed on the vanilla dedicated server travels over the real
 * connection into the WDL client's chunk; the capture-start world scan caches it; the drain flushes
 * it to `region/r.0.0.mca`; Layer 1 reads it back. If this round-trips, the dedicated-server driver
 * is sound and the richer scenarios can build on it.
 */
class MultiplayerCaptureSmokeTest : FabricClientGameTest {
    private companion object {
        const val CAPTURE_NAME = "mp-driver-smoke"

        // Air just above the superflat surface (grass at -61), inside the spawn chunk (0, 0).
        const val MARKER_X = 2
        const val MARKER_Y = -60
        const val MARKER_Z = 2
        const val MARKER_BLOCK = "minecraft:diamond_block"

        // Section index covering y -64..-49; the marker at y -60 lands here.
        const val MARKER_SECTION_Y = -4

        val MARKER_CHUNK: ChunkPos = ChunkPos(MARKER_X shr 4, MARKER_Z shr 4)

        const val BLOCK_SYNC_TICKS = 20
        const val SCAN_TICKS = 20
    }

    override fun runTest(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.onDedicatedServer(context) { server ->
            // Place the marker block from the server console (operator level); the server pushes a
            // block update to the in-range client.
            server.runCommand("setblock $MARKER_X $MARKER_Y $MARKER_Z $MARKER_BLOCK")
            context.waitTicks(BLOCK_SYNC_TICKS)

            MultiplayerCaptureDriver.startCapture(context, CAPTURE_NAME)
            context.waitTicks(SCAN_TICKS)
            MultiplayerCaptureDriver.stopCaptureAndDrain(context)

            verifyMarker(MultiplayerCaptureDriver.captureRegionFile(context, CAPTURE_NAME))
        }
    }

    private fun verifyMarker(regionFile: Path) {
        val chunk =
            CaptureArtifacts.readChunk(regionFile, MARKER_CHUNK)
                ?: throw AssertionError("no captured chunk $MARKER_CHUNK in $regionFile")
        val normalized = NbtNormalizer.normalizeChunk(chunk)
        val section =
            normalized
                .getList("sections", Tag.TAG_COMPOUND.toInt())
                ?.filterIsInstance<CompoundTag>()
                ?.firstOrNull { it.getInt("Y") == MARKER_SECTION_Y }
                ?: throw AssertionError("captured chunk has no section Y=$MARKER_SECTION_Y")
        val palette =
            section
                .getCompound("block_states")
                ?.getList("palette", Tag.TAG_COMPOUND.toInt())
                ?.filterIsInstance<CompoundTag>()
                ?: throw AssertionError("section Y=$MARKER_SECTION_Y has no block_states palette")
        val hasMarker = palette.any { it.getString("Name") == MARKER_BLOCK }
        if (!hasMarker) {
            throw AssertionError(
                "marker block $MARKER_BLOCK not in the captured chunk; the MP capture did not " +
                    "round-trip the server-placed block. palette=$palette",
            )
        }
    }
}
