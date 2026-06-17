package world.thearchive.wdl.harness

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.Path
import kotlin.io.path.readLines

// Reads a WDL capture's session report (wdl/download.jsonl) without depending on the
// :common-internal SessionRecord / DownloadJsonlAppender types, which a separate Kotlin module
// cannot see. Each line is one JSON session row; values are read by their stable wire keys,
// mirroring how CaptureArtifacts reads region NBT through MC's own reader rather than re-deriving
// the binary layout.
object SessionReport {
    // The container tally the finalize path wrote for this capture's single session row. Each
    // capture writes to its own save folder, so the file holds exactly one row; this returns its
    // statistics.containers (the JSONL field surfaced as the user-facing "containers" count).
    fun containerCount(jsonl: Path): Int {
        val row =
            readRows(jsonl).singleOrNull()
                ?: throw AssertionError("expected exactly one session row in $jsonl")
        val statistics =
            row.getAsJsonObject("statistics")
                ?: throw AssertionError("session row has no statistics object: $row")
        return statistics.get("containers")?.asInt
            ?: throw AssertionError("session statistics has no containers field: $statistics")
    }

    private fun readRows(jsonl: Path): List<JsonObject> =
        jsonl
            .readLines()
            .filter { it.isNotBlank() }
            .map { JsonParser.parseString(it).asJsonObject }
}
