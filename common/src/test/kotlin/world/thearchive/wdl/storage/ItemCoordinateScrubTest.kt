package world.thearchive.wdl.storage

import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos
import net.minecraft.core.RegistryAccess
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.IntArrayTag
import net.minecraft.nbt.ListTag
import net.minecraft.server.Bootstrap
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.LodestoneTracker
import net.minecraft.world.level.Level
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val TARGET_KEY = "target"

class ItemCoordinateScrubTest {
    companion object {
        // The real-serialization test encodes an ItemStack, which touches the component
        // registry; Bootstrap.bootStrap is idempotent and harmless for the hand-built cases.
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

    private fun lodestoneComponent(): CompoundTag =
        CompoundTag().apply {
            put(
                "target",
                CompoundTag().apply {
                    putString("dimension", "minecraft:overworld")
                    put("pos", IntArrayTag(intArrayOf(1000, 64, 2000)))
                },
            )
            putBoolean("tracked", true)
        }

    private fun itemWithComponents(components: CompoundTag): CompoundTag =
        CompoundTag().apply {
            putString("id", "minecraft:compass")
            putInt("count", 1)
            put("components", components)
        }

    private fun lodestoneCompassNbt(): CompoundTag =
        itemWithComponents(CompoundTag().apply { put("minecraft:lodestone_tracker", lodestoneComponent()) })

    private fun CompoundTag.lodestoneTrackerOrNull(): CompoundTag? =
        (get("components") as? CompoundTag)?.get("minecraft:lodestone_tracker") as? CompoundTag

    @Test
    fun `scrub blanks the target of a real serialized lodestone compass`() {
        val stack = ItemStack(Items.COMPASS)
        stack.set(
            DataComponents.LODESTONE_TRACKER,
            LodestoneTracker(Optional.of(GlobalPos.of(Level.OVERWORLD, BlockPos(1000, 64, 2000))), true),
        )
        val nbt = stack.save(registries) as CompoundTag

        // Sanity: the real serialized form actually carries the target we are about to scrub.
        val before = nbt.lodestoneTrackerOrNull()
        assertTrue(before != null && before.contains(TARGET_KEY), "fixture carries a real lodestone target")

        ItemCoordinateScrub.scrub(nbt)

        val tracker = nbt.lodestoneTrackerOrNull()
        assertNotNull(tracker, "lodestone_tracker component is kept")
        assertFalse(tracker.contains(TARGET_KEY), "target is removed")

        // The scrubbed NBT re-parses to a valid compass that keeps the component but points nowhere,
        // the same state vanilla leaves when a tracked lodestone is destroyed.
        val reparsed = ItemStack.parse(registries, nbt).orElseThrow()
        val reparsedTracker = reparsed.get(DataComponents.LODESTONE_TRACKER)
        assertNotNull(reparsedTracker, "scrubbed item is still a lodestone compass")
        assertTrue(reparsedTracker.target().isEmpty, "scrubbed compass points nowhere")
    }

    @Test
    fun `scrub blanks a target nested in a container Items list`() {
        val chestBe =
            CompoundTag().apply {
                putString("id", "minecraft:chest")
                put("Items", ListTag().apply { add(lodestoneCompassNbt()) })
            }

        ItemCoordinateScrub.scrub(chestBe)

        val item = (chestBe.get("Items") as ListTag)[0] as CompoundTag
        assertFalse(item.lodestoneTrackerOrNull()!!.contains(TARGET_KEY))
    }

    @Test
    fun `scrub blanks a target nested inside a shulker container component`() {
        val shulker =
            itemWithComponents(
                CompoundTag().apply {
                    put(
                        "minecraft:container",
                        ListTag().apply {
                            add(
                                CompoundTag().apply {
                                    putInt("slot", 0)
                                    put("item", lodestoneCompassNbt())
                                },
                            )
                        },
                    )
                },
            )
        val chestBe = CompoundTag().apply { put("Items", ListTag().apply { add(shulker) }) }

        ItemCoordinateScrub.scrub(chestBe)

        val container =
            ((chestBe.get("Items") as ListTag)[0] as CompoundTag)
                .let { it.get("components") as CompoundTag }
                .get("minecraft:container") as ListTag
        val nested = (container[0] as CompoundTag).get("item") as CompoundTag
        assertFalse(nested.lodestoneTrackerOrNull()!!.contains(TARGET_KEY))
    }

    @Test
    fun `scrub keeps sibling components and only drops the target`() {
        val item =
            itemWithComponents(
                CompoundTag().apply {
                    putString("minecraft:custom_name", "Home")
                    put("minecraft:lodestone_tracker", lodestoneComponent())
                },
            )

        ItemCoordinateScrub.scrub(item)

        val scrubbed = item.get("components") as CompoundTag
        assertEquals("Home", scrubbed.getString("minecraft:custom_name"), "sibling component survives")
        assertFalse((scrubbed.get("minecraft:lodestone_tracker") as CompoundTag).contains(TARGET_KEY))
    }
}
