package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.chunk.status.ChunkStatus
import world.thearchive.wdl.harness.CaptureArtifacts
import world.thearchive.wdl.harness.NbtNormalizer
import java.nio.file.Path
import kotlin.io.path.exists

/**
 * A capture that crosses the overworld, the nether, and the end mid-capture routes each dimension's
 * chunk to its own vanilla save folder. The overworld spawn chunk lands at the world root `region/`;
 * the arriving nether chunk lands under `DIM-1/` and the arriving end chunk under `DIM1/`, the folders
 * vanilla names by dimension type. None overwrites another and none is misfiled under
 * `dimensions/minecraft/the_nether/` or `dimensions/minecraft/the_end/`.
 *
 * The routing is keyed on dimension TYPE rather than the `the_nether` or `the_end` id string, so a
 * Bukkit or Multiverse overworld-typed world under a custom id still reaches the right folder. Nothing
 * else in the harness crosses dimensions on the chunk side, so this is the only guard on that routing:
 * each region file is read back and its `block_states.palette` is scanned for a block that only the
 * right dimension's terrain carries. An overworld surface block at the root proves the overworld chunk
 * is there; netherrack under `DIM-1/` and end_stone under `DIM1/` prove the nether and end chunks are
 * theirs. A mis-route leaves one file absent or fills it with another dimension's blocks, and the
 * matching assertion fails.
 *
 * The pin is the destination folder, not the swap-time drain that emits the leaving dimension's chunks
 * early: the client fires no chunk-unload on respawn, so each leaving dimension's chunks survive in the
 * session cache and reach their folder at capture stop regardless, and that drain stays unobservable
 * here.
 */
class MultiplayerCrossDimensionChunkRoutingTest : FabricClientGameTest {
    private companion object {
        const val CAPTURE_NAME = "chunks-across-three-dimensions"

        // On the superflat overworld surface (grass at -61), inside the spawn chunk (0, 0).
        const val PLAYER_X = 2
        const val PLAYER_Y = -60
        const val PLAYER_Z = 4

        // Nether teleport target inside chunk (0, 0). The creative player is invulnerable, so the
        // exact landing spot does not matter; a fixed mid-air Y keeps the swap deterministic.
        const val NETHER_X = 2
        const val NETHER_Y = 100
        const val NETHER_Z = 2

        // End teleport target inside chunk (0, 0), above the central end_stone island. Same
        // invulnerable-creative reasoning as the nether target.
        const val END_X = 2
        const val END_Y = 100
        const val END_Z = 2

        // Every dimension's captured chunk; (0, 0) is the spawn chunk and the post-tp center chunk.
        val CAPTURED_CHUNK: ChunkPos = ChunkPos(0, 0)

        // Save folders chosen by dimension type: the overworld at the world root, the nether under
        // vanilla's DIM-1, the end under DIM1. captureRegionFile resolves the slash in each path.
        const val OVERWORLD_REGION = "region"
        const val NETHER_REGION = "DIM-1/region"
        const val END_REGION = "DIM1/region"

        // Right-dimension content. The overworld superflat preset lays down both; every nether column
        // carries netherrack and every central-island end column carries end_stone regardless of seed,
        // which keeps the pin robust across terrain-gen changes.
        val OVERWORLD_SURFACE_BLOCKS = setOf("minecraft:grass_block", "minecraft:dirt")
        val NETHER_TERRAIN_BLOCKS = setOf("minecraft:netherrack")
        val END_TERRAIN_BLOCKS = setOf("minecraft:end_stone")

        const val SCAN_TICKS = 20
        const val ARRIVING_CHUNK_TIMEOUT_TICKS = 600
        const val ARRIVING_CHUNK_OBSERVE_TICKS = 20
    }

    // A dimension's expected routing: the region file its chunk must land in and a block only that
    // dimension's terrain carries, scanned back out of that file to prove the right chunk arrived.
    private data class DimensionRouting(
        val regionFile: Path,
        val acceptedBlocks: Set<String>,
        val label: String,
    )

    override fun runTest(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.onDedicatedServer(context) { server ->
            server.runCommand("gamemode creative @a")
            server.runCommand("tp @a $PLAYER_X $PLAYER_Y $PLAYER_Z")

            // Capture starts in the overworld; the start scan caches the superflat spawn chunk (0, 0)
            // into the overworld bucket, so its grass and dirt are already in the capture.
            MultiplayerCaptureDriver.startCapture(context, CAPTURE_NAME)
            context.waitTicks(SCAN_TICKS)

            // Swap to the nether, then the end, mid-capture. handleRespawn fires no chunk-unload, so each
            // leaving dimension's chunks stay cached in their bucket while the arriving dimension's chunk
            // (0, 0) streams into its own bucket; all three are live when the capture stops.
            server.runCommand("execute in minecraft:the_nether run tp @a $NETHER_X $NETHER_Y $NETHER_Z")
            awaitArrivingChunk(context, Level.NETHER)
            server.runCommand("execute in minecraft:the_end run tp @a $END_X $END_Y $END_Z")
            awaitArrivingChunk(context, Level.END)

            MultiplayerCaptureDriver.stopCaptureAndDrain(context)

            val routings =
                listOf(
                    DimensionRouting(
                        MultiplayerCaptureDriver.captureRegionFile(context, CAPTURE_NAME, OVERWORLD_REGION),
                        OVERWORLD_SURFACE_BLOCKS,
                        "overworld root $OVERWORLD_REGION",
                    ),
                    DimensionRouting(
                        MultiplayerCaptureDriver.captureRegionFile(context, CAPTURE_NAME, NETHER_REGION),
                        NETHER_TERRAIN_BLOCKS,
                        "nether $NETHER_REGION",
                    ),
                    DimensionRouting(
                        MultiplayerCaptureDriver.captureRegionFile(context, CAPTURE_NAME, END_REGION),
                        END_TERRAIN_BLOCKS,
                        "end $END_REGION",
                    ),
                )

            // Existence before any read: reading a region path creates the file if it is missing, so a
            // mis-route is only visible if every folder is checked for existence ahead of the first read.
            routings.forEach { assertReachedOwnFolder(it.regionFile, it.label) }
            routings.forEach { assertPaletteContainsAny(it.regionFile, it.acceptedBlocks, it.label) }
        }
    }

    // Waits until the client has swapped to the given dimension's ClientLevel and its chunk (0, 0) is
    // fully downloaded, then settles a few ticks so onChunkLoad has cached the chunk into that
    // dimension's bucket. The predicate mirrors the framework's own areChunksLoaded check (getChunk at
    // FULL is null when the chunk is absent) but pins only the single chunk the assertion reads, so it
    // does not wait on the whole arriving view distance. The dimension guard keeps it from matching the
    // leaving dimension's chunk that is still present on the old level for the tick or two before the
    // respawn completes.
    private fun awaitArrivingChunk(
        context: ClientGameTestContext,
        dimension: ResourceKey<Level>,
    ) {
        context.waitFor({ client ->
            val level = client.level
            level != null &&
                level.dimension() == dimension &&
                level.getChunk(CAPTURED_CHUNK.x, CAPTURED_CHUNK.z, ChunkStatus.FULL, false) != null
        }, ARRIVING_CHUNK_TIMEOUT_TICKS)
        context.waitTicks(ARRIVING_CHUNK_OBSERVE_TICKS)
    }

    // The routing pin's first half: each dimension's chunk reached its own vanilla save folder, so its
    // region file exists. A regression that collides one dimension's chunk onto another's folder, or
    // misfiles it under dimensions/minecraft/<id>/, leaves the expected file absent. Checked before any
    // read, because reading a region path creates the file if it is missing.
    private fun assertReachedOwnFolder(
        regionFile: Path,
        label: String,
    ) {
        if (!regionFile.exists()) {
            throw AssertionError(
                "$label chunk did not reach its folder at $regionFile; per-dimension routing sent the " +
                    "arriving dimension's chunk to the wrong folder",
            )
        }
    }

    // The routing pin's second half: the right dimension's content sits at each path. An overworld
    // surface block proves the root region/ holds the overworld chunk; netherrack and end_stone prove
    // DIM-1/region/ and DIM1/region/ hold the nether and end chunks. A mis-route that swapped two would
    // fail here even with both files present. Scans every section because the accepted blocks sit at
    // different Ys across the dimensions.
    private fun assertPaletteContainsAny(
        regionFile: Path,
        acceptedBlocks: Set<String>,
        label: String,
    ) {
        val chunk =
            CaptureArtifacts.readChunk(regionFile, CAPTURED_CHUNK)
                ?: throw AssertionError("no captured chunk $CAPTURED_CHUNK in $label ($regionFile)")
        val sections =
            NbtNormalizer
                .normalizeChunk(chunk)
                .getList("sections", Tag.TAG_COMPOUND.toInt())
                ?.filterIsInstance<CompoundTag>()
                ?: throw AssertionError("$label chunk has no sections list: $chunk")
        val paletteNames =
            sections
                .flatMap { section ->
                    section
                        .getCompound("block_states")
                        ?.getList("palette", Tag.TAG_COMPOUND.toInt())
                        ?.filterIsInstance<CompoundTag>()
                        ?.map { it.getString("Name") }
                        ?: emptyList()
                }.toSet()
        if (acceptedBlocks.none { it in paletteNames }) {
            throw AssertionError(
                "$label chunk palette has none of $acceptedBlocks; the wrong dimension's chunk routed " +
                    "to this folder. palette=$paletteNames",
            )
        }
    }
}
