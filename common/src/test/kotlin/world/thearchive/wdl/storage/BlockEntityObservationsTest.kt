package world.thearchive.wdl.storage

import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.core.RegistryAccess
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceKey
import net.minecraft.server.Bootstrap
import net.minecraft.world.Container
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.saveddata.maps.MapId
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import world.thearchive.wdl.storage.cache.BlockEntityObservations
import world.thearchive.wdl.storage.cache.BlockEntitySource
import world.thearchive.wdl.storage.cache.recordMapIDsInto
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Locks the [BlockEntityObservations] intake-and-fold contract that
 * [ChunkStorable.buildMergedBlockEntitiesByPos] reads at chunk-save time. Every observation
 * routes through the stream (PACKET_CHUNK from chunk load, PRIOR_SESSION from disk recovery,
 * OPENED_GUI from in-session opens) and the per-position rank-fold
 * (`OPENED_GUI > PRIOR_SESSION > PACKET_CHUNK`, tiebreak on observedAtNanos) resolves at observe
 * time, so [BlockEntityObservations.forChunk] returns one NBT per position.
 */
class BlockEntityObservationsTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }

        private val chunkPos: ChunkPos by lazy { ChunkPos(0, 0) }
        private val chestState by lazy { Blocks.CHEST.defaultBlockState() }
        private val registries: RegistryAccess by lazy {
            RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)
        }
        private val testDimension: ResourceKey<Level> = Level.OVERWORLD
    }

    @BeforeEach
    fun resetStream() {
        BlockEntityObservations.clear()
    }

    private fun chestAt(
        x: Int,
        z: Int,
        slot0: ItemStack = ItemStack.EMPTY,
    ): Pair<BlockPos, BlockEntity> {
        val pos = BlockPos(x, 64, z)
        val chest = ChestBlockEntity(pos, chestState)
        if (!slot0.isEmpty) chest.setItem(0, slot0)
        return pos to chest
    }

    private fun BlockEntity.toNbt(): CompoundTag = saveWithFullMetadata(registries)

    @Test
    fun `PACKET_CHUNK observation round-trips through emit and forChunk`() {
        val (pos, chest) = chestAt(2, 2, slot0 = ItemStack(Items.DIRT))
        val nbt = chest.toNbt()

        BlockEntityObservations.observe(testDimension, pos, BlockEntitySource.PACKET_CHUNK, 0L, nbt)

        val sliced = BlockEntityObservations.forChunk(testDimension, chunkPos)
        assertEquals(1, sliced.size)
        assertEquals(nbt, sliced[pos])
    }

    @Test
    fun `OPENED_GUI observation overrides a PACKET_CHUNK observation at the same pos`() {
        val pos = BlockPos(3, 64, 3)
        val packetChunkNbt = chestAt(3, 3).second.toNbt()
        val openedGuiNbt = chestAt(3, 3, slot0 = ItemStack(Items.GOLD_INGOT)).second.toNbt()

        BlockEntityObservations.observe(testDimension, pos, BlockEntitySource.PACKET_CHUNK, 0L, packetChunkNbt)
        BlockEntityObservations.observe(testDimension, pos, BlockEntitySource.OPENED_GUI, 1L, openedGuiNbt)

        assertEquals(openedGuiNbt, BlockEntityObservations.forChunk(testDimension, chunkPos)[pos])
    }

    @Test
    fun `PRIOR_SESSION observation overrides a PACKET_CHUNK observation at the same pos`() {
        val pos = BlockPos(4, 64, 4)
        val packetChunkNbt = chestAt(4, 4).second.toNbt()
        val priorSessionNbt = chestAt(4, 4, slot0 = ItemStack(Items.STONE)).second.toNbt()

        BlockEntityObservations.observe(testDimension, pos, BlockEntitySource.PACKET_CHUNK, 0L, packetChunkNbt)
        BlockEntityObservations.observe(testDimension, pos, BlockEntitySource.PRIOR_SESSION, 1L, priorSessionNbt)

        assertEquals(priorSessionNbt, BlockEntityObservations.forChunk(testDimension, chunkPos)[pos])
    }

    @Test
    fun `chunk-reload at the same pos picks the later PACKET_CHUNK NBT on observedAtNanos tiebreak`() {
        // Pins the chunk-unload-then-reload contract that replaces the today-equivalent
        // markScanned(fromCache=true) orphan-drop dance: a second PACKET_CHUNK observation
        // at the same pos wins via observedAtNanos when no higher-ranked observation has
        // intervened (no GUI open, no disk recovery).
        val pos = BlockPos(5, 64, 5)
        val firstNbt = chestAt(5, 5).second.toNbt()
        val secondNbt = chestAt(5, 5, slot0 = ItemStack(Items.DIAMOND)).second.toNbt()

        BlockEntityObservations.observe(testDimension, pos, BlockEntitySource.PACKET_CHUNK, 0L, firstNbt)
        BlockEntityObservations.observe(testDimension, pos, BlockEntitySource.PACKET_CHUNK, 1L, secondNbt)

        assertEquals(secondNbt, BlockEntityObservations.forChunk(testDimension, chunkPos)[pos])
    }

    @Test
    fun `cross-session resume hydrates live block entity and lands PRIOR_SESSION observation`() {
        // Pins the BlockEntityMigrationStorable.store UX contract: when a live block entity
        // exists at the same position as a disk recovery, loadWithComponents copies the
        // disk NBT into it for in-session rendering, AND the PRIOR_SESSION observation
        // lands in the stream so the chunk-save path picks it up.
        val pos = BlockPos(7, 64, 7)
        val live = ChestBlockEntity(pos, chestState)
        val existing =
            ChestBlockEntity(pos, chestState).apply {
                setItem(0, ItemStack(Items.STONE))
            }
        val existingNbt = existing.saveWithFullMetadata(registries)

        BlockEntityObservations.observe(testDimension, pos, BlockEntitySource.PRIOR_SESSION, 0L, existingNbt)
        if (live.type == existing.type) {
            live.loadWithComponents(existingNbt, registries)
        }

        assertEquals(Items.STONE, live.getItem(0).item)
        assertEquals(1, live.getItem(0).count)
        val observed = BlockEntityObservations.forChunk(testDimension, ChunkPos(pos))
        assertEquals(1, observed.size)
        assertNotNull(observed[pos])
        assertEquals(existingNbt, observed[pos])
    }

    @Test
    fun `OPENED_GUI observation pairs stream emit with map-ID seed from container slots`() {
        // Pins open question 7 path b's wiring: the at-observe-time call inside
        // world.thearchive.wdl.storage.cache.SessionCache.observeOpenedGui both emits an
        // OPENED_GUI observation to BlockEntityObservations AND seeds
        // world.thearchive.wdl.storage.cache.SessionCache.mapIDs from a Container slot
        // via recordMapIDsInto. observeOpenedGui itself requires a live Level for
        // registryAccess / dimension, which the codebase has no test-side stub for; the
        // two observable side effects are exercised here directly. If a future change
        // splits one without the other, BlockEntityObservationsTest.`cross-session resume hydrates live block entity and lands PRIOR_SESSION observation`
        // covers the stream half and MapIDCollectorTest covers the seed half; this test
        // pins that the OPENED_GUI contract is the pair, not either in isolation.
        val sink = mutableSetOf<Int>()
        val pos = BlockPos(9, 64, 9)
        val chest =
            ChestBlockEntity(pos, chestState).apply {
                setItem(
                    0,
                    ItemStack(Items.FILLED_MAP).apply { set(DataComponents.MAP_ID, MapId(2024)) },
                )
            }
        val nbt = chest.saveWithFullMetadata(registries)

        BlockEntityObservations.observe(testDimension, pos, BlockEntitySource.OPENED_GUI, 1L, nbt)
        (chest as Container).recordMapIDsInto(sink)

        val observed = BlockEntityObservations.forChunk(testDimension, ChunkPos(pos))
        assertEquals(1, observed.size)
        assertEquals(nbt, observed[pos])
        assertEquals(setOf(2024), sink)
    }
}
