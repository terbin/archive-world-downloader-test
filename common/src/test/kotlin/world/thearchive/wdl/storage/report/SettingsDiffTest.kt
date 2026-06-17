package world.thearchive.wdl.storage.report

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import org.junit.jupiter.api.Test
import world.thearchive.wdl.storage.report.SettingsDiff.DiffEntry
import kotlin.test.assertEquals

class SettingsDiffTest {
    @Test
    fun `all-defaults returns empty list`() {
        val defaults =
            JsonObject().apply {
                addProperty("auto_download", false)
                add("capture", JsonObject().apply { addProperty("chunks", true) })
            }
        val snapshot = defaults.deepCopy()
        assertEquals(emptyList<DiffEntry>(), SettingsDiff.diff(snapshot, defaults))
    }

    @Test
    fun `surfaces nested non-default leaf`() {
        val defaults =
            JsonObject().apply {
                addProperty("auto_download", false)
                add(
                    "capture",
                    JsonObject().apply {
                        addProperty("chunks", true)
                        addProperty("entities", true)
                    },
                )
            }
        val snapshot =
            defaults.deepCopy().apply {
                getAsJsonObject("capture").addProperty("entities", false)
            }

        val diffs = SettingsDiff.diff(snapshot, defaults)

        assertEquals(1, diffs.size)
        assertEquals(DiffEntry("capture.entities", JsonPrimitive(false)), diffs[0])
    }

    @Test
    fun `surfaces top-level non-default leaf`() {
        val defaults = JsonObject().apply { addProperty("auto_download", false) }
        val snapshot = JsonObject().apply { addProperty("auto_download", true) }

        val diffs = SettingsDiff.diff(snapshot, defaults)

        assertEquals(1, diffs.size)
        assertEquals(DiffEntry("auto_download", JsonPrimitive(true)), diffs[0])
    }
}
