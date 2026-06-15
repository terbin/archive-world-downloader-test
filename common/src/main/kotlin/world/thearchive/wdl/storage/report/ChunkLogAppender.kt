package world.thearchive.wdl.storage.report

import com.google.gson.stream.JsonReader
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import world.thearchive.wdl.gson
import world.thearchive.wdl.log
import java.io.BufferedWriter
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.io.path.exists
import kotlin.io.path.readLines

// Mirror of net.minecraft.world.level.ChunkPos.asLong(x, z) kept at file scope
// so both ChunkLogAppender.readChunkPositions and its JUnit test reference the
// same arithmetic seam. Importing ChunkPos here would trigger
// ChunkStatus.register() at class-load time, which throws outside an MC
// bootstrap and breaks the test surface.
internal fun packChunkPos(
    x: Int,
    z: Int,
): Long = (x.toLong() and 0xFFFFFFFFL) or ((z.toLong() and 0xFFFFFFFFL) shl 32)

internal object ChunkLogAppender {
    fun resolveChunkLogPath(
        wdlDirectory: Path,
        dimensionID: String,
    ): Path {
        val mangled = dimensionID.replace(':', '_').replace('/', '_')
        return wdlDirectory.resolve("chunks").resolve("$mangled.jsonl")
    }

    // writers, when non-null, is a per-drain BufferedWriter cache keyed by
    // path. First append opens the writer once and keeps it open for the
    // lifetime of the drain; subsequent appends reuse it. Caller (StoragePipeline's
    // drain cleanup tail) must close every cached writer. Pass null for
    // unit-test paths and any one-off appender that does not have a drain
    // context to attach to, in which case the old open-write-close-per-row
    // shape is preserved.
    fun append(
        jsonl: Path,
        record: ChunkLogRecord,
        writers: MutableMap<String, BufferedWriter>? = null,
    ) {
        val line = gson.toJson(record) + "\n"
        if (writers == null) {
            Files.createDirectories(jsonl.parent)
            Files.writeString(
                jsonl,
                line,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND,
            )
            return
        }
        val key = jsonl.toString()
        val writer =
            writers.getOrPut(key) {
                Files.createDirectories(jsonl.parent)
                Files.newBufferedWriter(jsonl, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
            }
        writer.write(line)
        // Flush eagerly so a JVM crash mid-drain still surfaces buffered rows
        // to CoverageScanner's seedFromChunkLog on the next resume. The cost is a
        // single OS write per row, not an open + close cycle; the original
        // Files.writeString path did not fsync either.
        writer.flush()
    }

    fun closeAllWriters(writers: MutableMap<String, BufferedWriter>) {
        if (writers.isEmpty()) return
        for ((path, writer) in writers) {
            try {
                writer.close()
            } catch (e: Exception) {
                log.warn("Failed to close chunk-log writer for $path", e)
            }
        }
        writers.clear()
    }

    fun readAll(jsonl: Path): List<ChunkLogRecord> {
        if (!jsonl.exists()) return emptyList()
        val lines = jsonl.readLines().filter { it.isNotBlank() }
        val out = ArrayList<ChunkLogRecord>(lines.size)
        lines.forEachIndexed { idx, raw ->
            try {
                out += gson.fromJson(raw, ChunkLogRecord::class.java)
            } catch (e: Exception) {
                if (idx != lines.lastIndex) {
                    log.warn("Skipping unparseable chunk-log line {} of {} at {}", idx + 1, lines.size, jsonl, e)
                }
            }
        }
        return out
    }

    /**
     * Streams the per-dimension chunk log and plucks chunk_x / chunk_z off each row.
     *
     * Streams rather than reusing readAll because the caller only needs the
     * position set; at hundreds of thousands of captured chunks the jsonl runs
     * to hundreds of MB, and materializing every row as a ChunkLogRecord only
     * to keep two ints per row peaks heap by roughly the size of the file.
     * Trailing-line tolerance mirrors readAll: an unparseable line at EOF is
     * dropped, and an unparseable line elsewhere is logged only once a
     * subsequent line confirms it was not the JVM-crash-truncation case.
     */
    fun readChunkPositions(jsonl: Path): LongOpenHashSet {
        val out = LongOpenHashSet()
        if (!jsonl.exists()) return out
        var lineIndex = 0
        var pendingWarning: Pair<Int, Exception>? = null
        Files.newBufferedReader(jsonl).use { reader ->
            var line = reader.readLine()
            while (line != null) {
                if (line.isNotBlank()) {
                    lineIndex++
                    pendingWarning?.let { (idx, error) ->
                        log.warn("Skipping unparseable chunk-log line {} at {}", idx, jsonl, error)
                    }
                    pendingWarning = null
                    try {
                        pluckChunkPos(line)?.let(out::add)
                    } catch (e: Exception) {
                        pendingWarning = lineIndex to e
                    }
                }
                line = reader.readLine()
            }
        }
        return out
    }

    private fun pluckChunkPos(line: String): Long? =
        JsonReader(line.reader()).use { reader ->
            var chunkX: Int? = null
            var chunkZ: Int? = null
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "chunk_x" -> chunkX = reader.nextInt()
                    "chunk_z" -> chunkZ = reader.nextInt()
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            val x = chunkX
            val z = chunkZ
            if (x != null && z != null) packChunkPos(x, z) else null
        }
}
