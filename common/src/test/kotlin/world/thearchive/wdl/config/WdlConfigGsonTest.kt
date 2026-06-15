package world.thearchive.wdl.config

import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import world.thearchive.wdl.config.WdlConfig.Display.HudPosition
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WdlConfigGsonTest {
    @Test
    fun `unknown enum value fails at parse time instead of writing null into a non-nullable field`() {
        // Gson's default enum adapter maps unknown names to null and reflectively
        // injects it past Kotlin's null checks; the failure would then surface as
        // an NPE on a later render frame instead of at load. The custom adapter
        // must throw here so WdlConfigStore.load() can fall back to defaults.
        val exception =
            assertFailsWith<JsonParseException> {
                wdlConfigGson.fromJson("""{"anchor": "TOP_MIDDLE"}""", HudPosition::class.java)
            }
        assertTrue("TOP_MIDDLE" in exception.message.orEmpty())
    }

    @Test
    fun `known enum value round-trips by constant name`() {
        val parsed = wdlConfigGson.fromJson("""{"anchor": "BOTTOM_LEFT"}""", HudPosition::class.java)
        assertEquals(HudPosition.Anchor.BOTTOM_LEFT, parsed.anchor)

        val written = JsonParser.parseString(wdlConfigGson.toJson(parsed)).asJsonObject
        assertEquals("BOTTOM_LEFT", written.get("anchor").asString)
    }

    @Test
    fun `camelCase properties serialize as snake_case wire keys`() {
        val written = JsonParser.parseString(wdlConfigGson.toJson(HudPosition())).asJsonObject
        assertTrue(written.has("offset_x"))
        assertTrue(written.has("offset_y"))
    }

    @Test
    fun `snake_case wire keys deserialize back into camelCase properties`() {
        val parsed = wdlConfigGson.fromJson("""{"offset_x": 5, "offset_y": -3}""", HudPosition::class.java)
        assertEquals(5, parsed.offsetX)
        assertEquals(-3, parsed.offsetY)
    }
}
