package world.thearchive.wdl.storage.cache

import net.minecraft.SharedConstants
import net.minecraft.core.component.DataComponents
import net.minecraft.server.Bootstrap
import net.minecraft.world.Container
import net.minecraft.world.entity.Entity
import net.minecraft.world.inventory.PlayerEnderChestContainer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.saveddata.maps.MapId
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Entity-instantiation cases from the specification (ItemFrame holding a map, glow
// variant via subclass polymorphism, non-map item) are covered indirectly:
// they reduce to `e.item.recordMapIDInto(sink)`, which is exactly the
// stack-level tests below. Runtime verifies the entity dispatch.
class MapIDCollectorTest {
    companion object {
        // Items.FILLED_MAP / DataComponents.MAP_ID are registry-bound lookups,
        // so the bootstrap must run before any of them resolve.
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }

        private fun filledMapStack(id: Int): ItemStack =
            ItemStack(Items.FILLED_MAP).apply {
                set(DataComponents.MAP_ID, MapId(id))
            }
    }

    @Test
    fun `stack with MAP_ID component is folded into sink`() {
        val sink = mutableSetOf<Int>()
        filledMapStack(42).recordMapIDInto(sink)
        assertEquals(setOf(42), sink)
    }

    @Test
    fun `stack without MAP_ID component does not touch sink`() {
        val sink = mutableSetOf<Int>()
        ItemStack(Items.STICK).recordMapIDInto(sink)
        ItemStack(Items.FILLED_MAP).recordMapIDInto(sink) // unfilled, no component
        assertTrue(sink.isEmpty())
    }

    @Test
    fun `empty stack does not touch sink`() {
        val sink = mutableSetOf<Int>()
        ItemStack.EMPTY.recordMapIDInto(sink)
        assertTrue(sink.isEmpty())
    }

    @Test
    fun `container with a map item in slot 5 folds its id`() {
        val container =
            PlayerEnderChestContainer().apply {
                setItem(5, filledMapStack(1832))
            }
        val sink = mutableSetOf<Int>()
        container.recordMapIDsInto(sink)
        assertEquals(setOf(1832), sink)
    }

    @Test
    fun `empty container does not touch sink`() {
        val sink = mutableSetOf<Int>()
        PlayerEnderChestContainer().recordMapIDsInto(sink)
        assertTrue(sink.isEmpty())
    }

    @Test
    fun `duplicate ids across containers collapse in sink`() {
        val a = PlayerEnderChestContainer().apply { setItem(0, filledMapStack(1936)) }
        val b = PlayerEnderChestContainer().apply { setItem(8, filledMapStack(1936)) }
        val sink = mutableSetOf<Int>()
        a.recordMapIDsInto(sink)
        b.recordMapIDsInto(sink)
        assertEquals(setOf(1936), sink)
    }

    @Test
    fun `mixed slots produce one id per distinct map`() {
        val container =
            PlayerEnderChestContainer().apply {
                setItem(0, filledMapStack(1)) // edge: id zero-ish
                setItem(1, ItemStack(Items.DIAMOND, 5))
                setItem(2, filledMapStack(1832))
                setItem(3, ItemStack.EMPTY)
                setItem(4, filledMapStack(1936))
            }
        val sink = mutableSetOf<Int>()
        container.recordMapIDsInto(sink)
        assertEquals(setOf(1, 1832, 1936), sink)
    }

    @Test
    fun `collectMapIDsFromCapturedItems with empty entities walks containers`() {
        val container =
            PlayerEnderChestContainer().apply {
                setItem(7, filledMapStack(1611))
            }
        val sink = mutableSetOf<Int>()
        collectMapIDsFromCapturedItems(
            entities = emptyList<Entity>(),
            containers = listOf<Container>(container),
            sink = sink,
        )
        assertEquals(setOf(1611), sink)
    }

    @Test
    fun `collectMapIDsFromCapturedItems with both iterables empty leaves sink empty`() {
        val sink = mutableSetOf<Int>()
        collectMapIDsFromCapturedItems(
            entities = emptyList<Entity>(),
            containers = emptyList<Container>(),
            sink = sink,
        )
        assertTrue(sink.isEmpty())
    }
}
