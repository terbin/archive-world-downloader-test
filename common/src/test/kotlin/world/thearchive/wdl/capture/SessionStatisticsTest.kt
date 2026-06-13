package world.thearchive.wdl.capture

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import world.thearchive.wdl.TestFixtures
import world.thearchive.wdl.storage.report.PlayerEntry
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionStatisticsTest {
    private companion object {
        const val OVERWORLD = "overworld"
        const val NETHER = "DIM-1"

        // ChunkPos.toLong packs (x, z); the statistics layer treats it as an
        // opaque key, so literals stand in for real packed positions.
        const val PACKED_CHUNK_POS = 42L
        const val OTHER_PACKED_CHUNK_POS = 43L
    }

    @BeforeEach
    fun resetSingleton() {
        SessionStatistics.reset()
    }

    private fun recordChunk(
        dimension: String,
        packedPos: Long,
    ) {
        SessionStatistics.chunks.computeIfAbsent(dimension) { LongOpenHashSet() }.add(packedPos)
    }

    @Test
    fun `chunk count sums positions across dimensions so one position in two dimensions counts twice`() {
        recordChunk(OVERWORLD, PACKED_CHUNK_POS)
        recordChunk(OVERWORLD, OTHER_PACKED_CHUNK_POS)
        recordChunk(NETHER, PACKED_CHUNK_POS)
        SessionStatistics.captureStopSnapshot()
        assertEquals(3, assertNotNull(SessionStatistics.stopSnapshot).chunks)
    }

    @Test
    fun `re-recording the same chunk in the same dimension counts once`() {
        recordChunk(OVERWORLD, PACKED_CHUNK_POS)
        recordChunk(OVERWORLD, PACKED_CHUNK_POS)
        SessionStatistics.captureStopSnapshot()
        assertEquals(1, assertNotNull(SessionStatistics.stopSnapshot).chunks)
    }

    @Test
    fun `stop snapshot freezes counts while the underlying counters keep ticking`() {
        recordChunk(OVERWORLD, PACKED_CHUNK_POS)
        SessionStatistics.entities.add(TestFixtures.SAMPLE_PLAYER_UUID)
        SessionStatistics.containers.incrementAndGet()
        SessionStatistics.captureStopSnapshot()

        recordChunk(NETHER, PACKED_CHUNK_POS)
        SessionStatistics.entities.add(TestFixtures.SAMPLE_DOWNLOAD_ID)
        SessionStatistics.containers.incrementAndGet()

        val snapshot = assertNotNull(SessionStatistics.stopSnapshot)
        assertEquals(1, snapshot.chunks)
        assertEquals(1, snapshot.entities)
        assertEquals(1, snapshot.containers)

        // The live counters still feed the final SessionRecord.
        assertEquals(2, SessionStatistics.chunks.values.sumOf { it.size })
        assertEquals(2, SessionStatistics.entities.size)
        assertEquals(2, SessionStatistics.containers.get())
    }

    @Test
    fun `reset clears every counter and discards the stop snapshot`() {
        recordChunk(OVERWORLD, PACKED_CHUNK_POS)
        SessionStatistics.entities.add(TestFixtures.SAMPLE_PLAYER_UUID)
        SessionStatistics.players.add(TestFixtures.SAMPLE_PLAYER_UUID)
        SessionStatistics.dimensions.add(OVERWORLD)
        SessionStatistics.dimensionDescriptors[OVERWORLD] =
            DimensionDescriptor(minSectionY = -4, maxSectionY = 20, dimensionType = "minecraft:overworld")
        SessionStatistics.containers.incrementAndGet()
        SessionStatistics.capturedPlayers[TestFixtures.SAMPLE_PLAYER_UUID] =
            PlayerEntry(TestFixtures.SAMPLE_PLAYER_UUID, TestFixtures.SAMPLE_PLAYER_NAME)
        SessionStatistics.captureStopSnapshot()

        SessionStatistics.reset()

        assertTrue(SessionStatistics.chunks.isEmpty())
        assertTrue(SessionStatistics.entities.isEmpty())
        assertTrue(SessionStatistics.players.isEmpty())
        assertTrue(SessionStatistics.dimensions.isEmpty())
        assertTrue(SessionStatistics.dimensionDescriptors.isEmpty())
        assertEquals(0, SessionStatistics.containers.get())
        assertTrue(SessionStatistics.capturedPlayers.isEmpty())
        assertNull(SessionStatistics.stopSnapshot)
        assertNotNull(SessionStatistics.startedAt)
    }
}
