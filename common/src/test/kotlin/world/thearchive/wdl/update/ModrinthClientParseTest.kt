package world.thearchive.wdl.update

import com.google.gson.JsonSyntaxException
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ModrinthClientParseTest {
    private companion object {
        // Date is irrelevant for tests that drop every row (status / type /
        // missing-field filters fire before the date is read).
        const val DATE_IRRELEVANT = "2026-01-01T00:00:00Z"

        // Shared across same-day tie-break tests; the value matters only in
        // that all rows must carry it byte-for-byte so the tie path fires.
        const val DATE_SAME_DAY = "2026-03-01T12:00:00Z"
    }

    @Test
    fun `fixture keeps only listed releases and sorts by date descending`() {
        val json = readFixture("modrinth-versions-fixture.json")
        assertEquals(listOf("1.2.0", "1.1.0"), ModrinthClient.parse(json))
    }

    @Test
    fun `non-listed statuses are dropped`() {
        val json = """[
            {"version_number":"a","version_type":"release","status":"draft","date_published":"$DATE_IRRELEVANT"},
            {"version_number":"b","version_type":"release","status":"archived","date_published":"$DATE_IRRELEVANT"},
            {"version_number":"c","version_type":"release","status":"unlisted","date_published":"$DATE_IRRELEVANT"},
            {"version_number":"d","version_type":"release","status":"scheduled","date_published":"$DATE_IRRELEVANT"},
            {"version_number":"e","version_type":"release","status":"unknown","date_published":"$DATE_IRRELEVANT"}
        ]"""
        assertTrue(ModrinthClient.parse(json).isEmpty())
    }

    @Test
    fun `non-release version_types are dropped`() {
        val json = """[
            {"version_number":"a","version_type":"beta","status":"listed","date_published":"$DATE_IRRELEVANT"},
            {"version_number":"b","version_type":"alpha","status":"listed","date_published":"$DATE_IRRELEVANT"}
        ]"""
        assertTrue(ModrinthClient.parse(json).isEmpty())
    }

    @Test
    fun `date_published ties break by semver descending`() {
        val json = """[
            {"version_number":"1.1.0","version_type":"release","status":"listed","date_published":"$DATE_SAME_DAY"},
            {"version_number":"1.2.0","version_type":"release","status":"listed","date_published":"$DATE_SAME_DAY"},
            {"version_number":"1.0.0","version_type":"release","status":"listed","date_published":"$DATE_SAME_DAY"}
        ]"""
        assertEquals(listOf("1.2.0", "1.1.0", "1.0.0"), ModrinthClient.parse(json))
    }

    @Test
    fun `same-day tie picks semver-newer over lex-newer for double-digit minor`() {
        val json = """[
            {"version_number":"1.2.0","version_type":"release","status":"listed","date_published":"$DATE_SAME_DAY"},
            {"version_number":"1.10.0","version_type":"release","status":"listed","date_published":"$DATE_SAME_DAY"}
        ]"""
        assertEquals(listOf("1.10.0", "1.2.0"), ModrinthClient.parse(json))
    }

    @Test
    fun `lex fallback engages when neither side parses as semver`() {
        val json = """[
            {"version_number":"alpha","version_type":"release","status":"listed","date_published":"$DATE_SAME_DAY"},
            {"version_number":"beta","version_type":"release","status":"listed","date_published":"$DATE_SAME_DAY"}
        ]"""
        assertEquals(listOf("beta", "alpha"), ModrinthClient.parse(json))
    }

    @ParameterizedTest(name = "row missing {0} is dropped")
    @ValueSource(strings = ["version_number", "version_type", "status", "date_published"])
    fun `rows with a missing required field are dropped`(missingField: String) {
        val full =
            mapOf(
                "version_number" to "v",
                "version_type" to "release",
                "status" to "listed",
                "date_published" to DATE_IRRELEVANT,
            )
        val pairs = full.filterKeys { it != missingField }.entries.joinToString(",") { (k, v) -> "\"$k\":\"$v\"" }
        val json = "[{$pairs}]"
        assertTrue(
            ModrinthClient.parse(json).isEmpty(),
            "expected empty list when field '$missingField' is missing; got ${ModrinthClient.parse(json)}",
        )
    }

    @Test
    fun `empty JSON array returns empty list`() {
        assertTrue(ModrinthClient.parse("[]").isEmpty())
    }

    @Test
    fun `HTML body throws JsonSyntaxException`() {
        val html = "<!doctype html><html><body>503 Service Unavailable</body></html>"
        assertFailsWith<JsonSyntaxException> { ModrinthClient.parse(html) }
    }

    private fun readFixture(name: String): String {
        val stream =
            javaClass.classLoader.getResourceAsStream(name)
                ?: error("fixture not on classpath: $name")
        return stream.bufferedReader().use { it.readText() }
    }
}
