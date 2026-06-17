package world.thearchive.wdl.storage

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

// Pin the literal level.dat root key vanilla uses for game rules. Our level
// data writer emits the game-rules compound under "GameRules"; a singleplayer
// load of a captured world only applies those rules while vanilla's reader
// (LevelSettings) parses the same key. Upstream renames the key to game_rules
// at 1.21.11, so this canary is expected to trip during fan-out to newer
// branches; when it does, update the writer in LevelDataStorable and this pin
// together. The check scans the class file constant pool for the exact UTF-8
// entry, so no MC class is loaded or initialized.
@Tag("mc-api-stability")
class LevelDataGameRulesKeyTest {
    private val gameRulesKey = "GameRules"

    private fun constantPoolHasLiteral(
        className: String,
        literal: String,
    ): Boolean {
        val resource = className.replace('.', '/') + ".class"
        val bytes =
            checkNotNull(javaClass.classLoader.getResourceAsStream(resource)) {
                "$className not found on the test classpath"
            }.use { it.readBytes() }
        val utf8 = literal.toByteArray(Charsets.UTF_8)
        // CONSTANT_Utf8_info layout: tag 0x01, u2 big-endian length, content bytes.
        val needle = byteArrayOf(1, (utf8.size ushr 8).toByte(), utf8.size.toByte()) + utf8
        return (0..bytes.size - needle.size).any { offset ->
            needle.indices.all { i -> bytes[offset + i] == needle[i] }
        }
    }

    @Test
    fun `vanilla reader parses the GameRules root key`() {
        assertTrue(
            constantPoolHasLiteral("net.minecraft.world.level.LevelSettings", gameRulesKey),
            "LevelSettings no longer references the literal GameRules; vanilla likely renamed the level.dat " +
                "game-rules key (game_rules from 1.21.11). Update the GameRules put in LevelDataStorable to match.",
        )
    }

    @Test
    fun `vanilla writer emits the GameRules root key`() {
        assertTrue(
            constantPoolHasLiteral("net.minecraft.world.level.storage.PrimaryLevelData", gameRulesKey),
            "PrimaryLevelData no longer references the literal GameRules; vanilla likely renamed the level.dat " +
                "game-rules key (game_rules from 1.21.11). Update the GameRules put in LevelDataStorable to match.",
        )
    }
}
