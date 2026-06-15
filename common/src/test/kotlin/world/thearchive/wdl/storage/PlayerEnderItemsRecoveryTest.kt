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
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// Pins the resume-recovery seam: PlayerEnderItemsRecovery rebuilds the captured
// ender chest from a prior session's player NBT so a resumed multiplayer save that
// never reopens the chest does not overwrite the disk's EnderItems with the empty
// post-login container. The has-content gate (null on absent/empty) mirrors the
// EntityRecoveryScanner / RegionStorage.hasContent philosophy: recover only when
// there is something to preserve.
class PlayerEnderItemsRecoveryTest {
    companion object {
        // ItemStack.parse touches the registry for component-bearing stacks, so the
        // populated round-trip needs a real RegistryAccess. Bootstrap.bootStrap is
        // idempotent; calling it once per test class is the cheapest path.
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
    fun `player nbt without EnderItems recovers nothing`() {
        val nbt = CompoundTag().apply { putString("marker", "no ender items") }
        assertNull(PlayerEnderItemsRecovery.containerFromPlayerNbt(nbt, RegistryAccess.EMPTY))
    }

    @Test
    fun `empty EnderItems list recovers nothing`() {
        val nbt = CompoundTag().apply { put("EnderItems", ListTag()) }
        assertNull(PlayerEnderItemsRecovery.containerFromPlayerNbt(nbt, RegistryAccess.EMPTY))
    }

    @Test
    fun `populated EnderItems round-trips into a container`() {
        val source =
            PlayerEnderChestContainer().apply {
                setItem(3, ItemStack(Items.DIAMOND, 5))
                setItem(7, ItemStack(Items.STICK, 2))
            }
        val nbt = CompoundTag().apply { put("EnderItems", source.createTag(registries)) }

        val recovered =
            assertNotNull(
                PlayerEnderItemsRecovery.containerFromPlayerNbt(nbt, registries),
                "content-bearing EnderItems must recover a container",
            )
        assertEquals(Items.DIAMOND, recovered.getItem(3).item)
        assertEquals(5, recovered.getItem(3).count)
        assertEquals(Items.STICK, recovered.getItem(7).item)
        assertEquals(2, recovered.getItem(7).count)
    }
}
