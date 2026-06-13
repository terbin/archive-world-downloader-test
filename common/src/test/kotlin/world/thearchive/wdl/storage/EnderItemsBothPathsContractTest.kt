package world.thearchive.wdl.storage

import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

// Pin the both-paths rule for the captured ender chest mirror: the player NBT
// reaches disk twice, as playerdata/<uuid>.dat (PlayerStorable.captureSnapshot)
// and as the level.dat Player tag (LevelDataStorable.buildPlayerData), and both
// builds must call injectEnderItems or SP loads see an empty ender chest on one
// of them. The helper's semantics are pinned by EnderItemsInjectionTest; this
// pins that each save path still references it. Neither class declares the
// helper (it is top-level in PlayerStorable.kt, compiled to PlayerStorableKt),
// so the name appears in their constant pools only as the outgoing call.
//
// A behavioral assertion would need live Player/LocalPlayer instances and a
// Level; the class-file probe fails just as loudly when a refactor drops one
// call site, without dragging in a mocking framework.
class EnderItemsBothPathsContractTest {
    @Test
    fun `playerdata snapshot path references injectEnderItems`() {
        assertTrue(
            classFileBytes(PlayerStorable::class.java).containsUtf8("injectEnderItems"),
            "PlayerStorable no longer references injectEnderItems; playerdata/<uuid>.dat loses the ender chest mirror",
        )
    }

    @Test
    fun `level dat Player tag path references injectEnderItems`() {
        assertTrue(
            classFileBytes(LevelDataStorable::class.java).containsUtf8("injectEnderItems"),
            "LevelDataStorable no longer references injectEnderItems; the level.dat Player tag loses the ender chest mirror",
        )
    }

    private fun classFileBytes(target: Class<*>): ByteArray {
        val resourceName = target.name.replace('.', '/') + ".class"
        return checkNotNull(target.classLoader.getResourceAsStream(resourceName)) {
            "$resourceName not resolvable on the test classpath"
        }.use { it.readAllBytes() }
    }

    private fun ByteArray.containsUtf8(literal: String): Boolean {
        val needle = literal.toByteArray(Charsets.UTF_8)
        return (0..size - needle.size).any { i ->
            needle.indices.all { j -> this[i + j] == needle[j] }
        }
    }
}
