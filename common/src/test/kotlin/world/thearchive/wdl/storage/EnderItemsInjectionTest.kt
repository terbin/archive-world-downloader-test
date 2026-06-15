package world.thearchive.wdl.storage

import net.minecraft.SharedConstants
import net.minecraft.core.RegistryAccess
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.server.Bootstrap
import net.minecraft.world.inventory.PlayerEnderChestContainer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import world.thearchive.wdl.storage.injectEnderItems
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EnderItemsInjectionTest {
    companion object {
        // ItemStack.CODEC.encode touches the registry for component-bearing stacks, so
        // the populated-mirror branch needs a real RegistryAccess. Bootstrap.bootStrap
        // is idempotent; calling it once per test class is the cheapest path.
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }

        private val registries: RegistryAccess by lazy {
            RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)
        }
    }

    @Test
    fun `null mirror leaves base unmodified with no EnderItems key`() {
        val base = CompoundTag().apply { putString("marker", "untouched") }
        val result = injectEnderItems(base, null, RegistryAccess.EMPTY)
        assertFalse(result.contains("EnderItems"))
        assertEquals("untouched", result.getString("marker"))
    }

    @Test
    fun `empty container writes EnderItems as a list of size 0`() {
        val result = injectEnderItems(CompoundTag(), PlayerEnderChestContainer(), registries)
        assertTrue(result.contains("EnderItems"))
        assertEquals(0, (result.get("EnderItems") as ListTag).size)
    }

    @Test
    fun `populated container writes one EnderItems entry per non-empty slot`() {
        val container =
            PlayerEnderChestContainer().apply {
                setItem(3, ItemStack(Items.DIAMOND, 5))
                setItem(7, ItemStack(Items.STICK, 2))
            }
        val result = injectEnderItems(CompoundTag(), container, registries)
        assertTrue(result.contains("EnderItems"))
        assertEquals(2, (result.get("EnderItems") as ListTag).size)
    }
}
