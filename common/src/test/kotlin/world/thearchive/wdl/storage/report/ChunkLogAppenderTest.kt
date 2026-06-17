package world.thearchive.wdl.storage.report

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import world.thearchive.wdl.TestFixtures
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChunkLogAppenderTest {
    @Test
    fun `resolveChunkLogPath escapes colon and slash to underscore`(
        @TempDir wdlDirectory: Path,
    ) {
        assertEquals(
            wdlDirectory.resolve("chunks").resolve("minecraft_overworld.jsonl"),
            ChunkLogAppender.resolveChunkLogPath(wdlDirectory, "minecraft:overworld"),
        )
        assertEquals(
            wdlDirectory.resolve("chunks").resolve("minecraft_the_nether.jsonl"),
            ChunkLogAppender.resolveChunkLogPath(wdlDirectory, "minecraft:the_nether"),
        )
        // Exercise multi-segment namespaced paths (one colon, two slashes,
        // preserved underscores and digits) without leaning on a specific
        // server brand.
        assertEquals(
            wdlDirectory.resolve("chunks").resolve("minecraft_custom_server_a_world_1.jsonl"),
            ChunkLogAppender.resolveChunkLogPath(wdlDirectory, "minecraft:custom/server_a/world_1"),
        )
    }

    @Test
    fun `append writes a single compact line ending in newline`(
        @TempDir wdlDirectory: Path,
    ) {
        val jsonl = ChunkLogAppender.resolveChunkLogPath(wdlDirectory, "minecraft:overworld")
        ChunkLogAppender.append(jsonl, sampleRow(TestFixtures.SAMPLE_DOWNLOAD_ID, 0, 0))
        val text = Files.readString(jsonl)
        assertTrue(text.endsWith("\n"))
        assertEquals(1, text.lines().filter { it.isNotEmpty() }.size)
    }

    @Test
    fun `append twice produces two lines newest-last`(
        @TempDir wdlDirectory: Path,
    ) {
        val jsonl = ChunkLogAppender.resolveChunkLogPath(wdlDirectory, "minecraft:overworld")
        val first = TestFixtures.sampleUuid(1)
        val second = TestFixtures.sampleUuid(2)
        ChunkLogAppender.append(jsonl, sampleRow(first, 0, 0))
        ChunkLogAppender.append(jsonl, sampleRow(second, 1, 1))
        val rows = ChunkLogAppender.readAll(jsonl)
        assertEquals(2, rows.size)
        assertEquals(first, rows[0].downloadID)
        assertEquals(second, rows[1].downloadID)
        assertEquals(0 to 0, rows[0].chunkX to rows[0].chunkZ)
        assertEquals(1 to 1, rows[1].chunkX to rows[1].chunkZ)
    }

    @Test
    fun `readAll tolerates a trailing unparseable line`(
        @TempDir wdlDirectory: Path,
    ) {
        val jsonl = ChunkLogAppender.resolveChunkLogPath(wdlDirectory, "minecraft:overworld")
        val id = TestFixtures.SAMPLE_DOWNLOAD_ID
        ChunkLogAppender.append(jsonl, sampleRow(id, 7, 9))
        Files.writeString(jsonl, "{not-json", StandardOpenOption.APPEND)
        val rows = ChunkLogAppender.readAll(jsonl)
        assertEquals(1, rows.size)
        assertEquals(id, rows[0].downloadID)
    }

    @Test
    fun `readAll returns empty when file absent`(
        @TempDir wdlDirectory: Path,
    ) {
        assertEquals(emptyList<ChunkLogRecord>(), ChunkLogAppender.readAll(wdlDirectory.resolve("absent.jsonl")))
    }

    @Test
    fun `append creates the chunks directory on demand`(
        @TempDir wdlDirectory: Path,
    ) {
        val jsonl = ChunkLogAppender.resolveChunkLogPath(wdlDirectory, "minecraft:overworld")
        assertTrue(!Files.exists(jsonl.parent))
        ChunkLogAppender.append(jsonl, sampleRow(TestFixtures.SAMPLE_DOWNLOAD_ID, 0, 0))
        assertTrue(Files.isDirectory(jsonl.parent))
    }

    @Test
    fun `readChunkPositions coalesces duplicate positions across sessions into one set entry`(
        @TempDir wdlDirectory: Path,
    ) {
        val jsonl = ChunkLogAppender.resolveChunkLogPath(wdlDirectory, "minecraft:overworld")
        val sessionA = TestFixtures.sampleUuid(1)
        val sessionB = TestFixtures.sampleUuid(2)
        val rows =
            listOf(
                sampleRow(sessionA, 5, 7),
                sampleRow(sessionA, 5, 8),
                sampleRow(sessionB, 5, 7), // duplicate of row 1, different session
                sampleRow(sessionB, 6, 7),
            )
        rows.forEach { ChunkLogAppender.append(jsonl, it) }
        val expected =
            setOf(
                packChunkPos(5, 7),
                packChunkPos(5, 8),
                packChunkPos(6, 7),
            )
        val positions = ChunkLogAppender.readChunkPositions(jsonl)
        assertEquals(expected, positions)
    }

    @Test
    fun `readChunkPositions returns empty when file absent`(
        @TempDir wdlDirectory: Path,
    ) {
        assertTrue(ChunkLogAppender.readChunkPositions(wdlDirectory.resolve("absent.jsonl")).isEmpty())
    }

    @Test
    fun `readChunkPositions skips unparseable trailing line`(
        @TempDir wdlDirectory: Path,
    ) {
        val jsonl = ChunkLogAppender.resolveChunkLogPath(wdlDirectory, "minecraft:overworld")
        ChunkLogAppender.append(jsonl, sampleRow(TestFixtures.SAMPLE_DOWNLOAD_ID, 3, 4))
        Files.writeString(jsonl, "{not-json", StandardOpenOption.APPEND)
        val positions = ChunkLogAppender.readChunkPositions(jsonl)
        assertEquals(setOf(packChunkPos(3, 4)), positions)
    }

    private fun sampleRow(
        id: UUID,
        x: Int,
        z: Int,
    ) = ChunkLogRecord(
        downloadID = id,
        chunkX = x,
        chunkZ = z,
        dimension = "minecraft:overworld",
        savedAt = TestFixtures.SAMPLE_CHUNK_SAVED_AT,
        blockEntityCount = 0,
        populatedSectionCount = null,
        blockEntityTypes = emptyMap(),
        biomeIDs = listOf("minecraft:plains"),
    )
}
