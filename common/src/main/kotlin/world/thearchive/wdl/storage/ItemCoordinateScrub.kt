package world.thearchive.wdl.storage

import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import world.thearchive.wdl.config

/**
 * Removes location-bearing data components from captured item NBT so a download cannot
 * disclose a coordinate outside the captured area. The only such vanilla component is the
 * lodestone compass target ([net.minecraft.world.item.component.LodestoneTracker]), a
 * GlobalPos that can point at a stash or base the user is not downloading; left intact it
 * would ship in player, container, and entity NBT and leak the moment the download is shared.
 *
 * [scrub] walks the NBT tree and blanks the `target` of every `minecraft:lodestone_tracker`
 * component it finds, including items nested inside containers (shulker boxes, bundles). The
 * component is kept with an empty target, which is the same state vanilla produces when a
 * tracked lodestone is destroyed, so the compass stays a valid item that simply points
 * nowhere. Free-text coordinates typed into books or signs are not structured data and are
 * out of scope.
 *
 * [scrub] is a pure function over NBT; [scrubUnlessKept] gates it on the user's opt-in to
 * keep item location data and is what each capture surface calls.
 */
internal object ItemCoordinateScrub {
    private const val COMPONENTS = "components"
    private const val LODESTONE_TRACKER = "minecraft:lodestone_tracker"
    private const val TARGET = "target"

    fun scrub(tag: CompoundTag) {
        (tag.get(COMPONENTS) as? CompoundTag)
            ?.let { it.get(LODESTONE_TRACKER) as? CompoundTag }
            ?.remove(TARGET)
        // Recurse into every child so items nested in containers (chest Items, the
        // minecraft:container of a shulker box, bundle contents) are reached too.
        for (key in tag.allKeys.toList()) {
            when (val child = tag.get(key)) {
                is CompoundTag -> scrub(child)
                is ListTag -> scrubList(child)
            }
        }
    }

    private fun scrubList(list: ListTag) {
        for (element in list) {
            when (element) {
                is CompoundTag -> scrub(element)
                is ListTag -> scrubList(element)
            }
        }
    }

    fun scrubUnlessKept(tag: CompoundTag) {
        if (!config.download.contents.itemLocationData) scrub(tag)
    }
}
