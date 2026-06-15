package world.thearchive.wdl.storage

import net.minecraft.nbt.CompoundTag
import net.minecraft.world.entity.Entity
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Pin the two Entity-side invariants EntitiesStorable.toNbt's passenger skip relies on:
// the isPassenger predicate it filters on, and the "Passengers" NBT key that
// Entity.saveWithoutId emits for nested passengers. If a future MC patch renames or
// retypes the predicate, or stops nesting passengers under that key from saveWithoutId,
// the skip would silently drop passenger data instead of producing a clean save. Failing
// here at the contract layer is louder than diagnosing it from an in-game artifact.
//
// The behavioral assertion (live boat + mounted creepers round-trips to NBT with one
// top-level entry and two nested) needs a Level the test layer has no stub for (see
// BlockEntityObservationsTest.kt), and adding a mocking framework for one fix is the
// kind of test-dep churn the project has so far avoided.
@Tag("mc-entity-save-contract")
class EntityPassengerSaveContractTest {
    @Test
    fun `Entity exposes the isPassenger predicate the write-side filter calls`() {
        val method = Entity::class.java.getDeclaredMethod("isPassenger")
        assertEquals(Boolean::class.javaPrimitiveType, method.returnType)
    }

    @Test
    fun `Entity exposes saveWithoutId with the CompoundTag signature CachedEntity calls`() {
        val method = Entity::class.java.getDeclaredMethod("saveWithoutId", CompoundTag::class.java)
        assertEquals(CompoundTag::class.java, method.returnType)
    }

    @Test
    fun `Entity class file still embeds the Passengers literal saveWithoutId nests passengers under`() {
        val resourceName = Entity::class.java.name.replace('.', '/') + ".class"
        val bytes =
            Entity::class.java.classLoader
                .getResourceAsStream(resourceName)
                ?.use { it.readAllBytes() }
                ?: error("Entity.class not resolvable on the test classpath")
        val needle = "Passengers".toByteArray(Charsets.UTF_8)
        val found =
            (0..bytes.size - needle.size).any { i ->
                needle.indices.all { j -> bytes[i + j] == needle[j] }
            }
        assertTrue(found, "Entity.class no longer contains the 'Passengers' literal that saveWithoutId emits")
    }
}
