package world.thearchive.wdl.storage.report

import world.thearchive.wdl.gson
import world.thearchive.wdl.log
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.io.path.exists
import kotlin.io.path.readLines

internal object DownloadJsonlAppender {
    fun append(
        jsonl: Path,
        record: SessionRecord,
    ) {
        Files.createDirectories(jsonl.parent)
        val line = gson.toJson(record) + "\n"
        Files.writeString(
            jsonl,
            line,
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND,
        )
    }

    fun readAll(jsonl: Path): List<SessionRecord> {
        if (!jsonl.exists()) return emptyList()
        val lines = jsonl.readLines().filter { it.isNotBlank() }
        val out = ArrayList<SessionRecord>(lines.size)
        lines.forEachIndexed { idx, raw ->
            try {
                out += gson.fromJson(raw, SessionRecord::class.java)
            } catch (e: Exception) {
                // Tolerate a JVM-crash-truncated trailing line: readers skip it
                // rather than failing the whole read. A bad line anywhere other
                // than the tail is unexpected; log it but do not fail.
                if (idx != lines.lastIndex) {
                    log.warn("Skipping unparseable download.jsonl line {} of {} at {}", idx + 1, lines.size, jsonl, e)
                }
            }
        }
        return out
    }
}
