package world.thearchive.wdl.storage.cache

import net.minecraft.core.NonNullList
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.world.ContainerHelper
import net.minecraft.world.SimpleContainer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.animal.horse.AbstractHorse
import net.minecraft.world.entity.vehicle.ContainerEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.config
import world.thearchive.wdl.mixin.WdlAbstractHorseAccessor
import world.thearchive.wdl.storage.ItemCoordinateScrub
import world.thearchive.wdl.storage.cache.SessionCache.markScanned
import world.thearchive.wdl.toByte
import java.util.concurrent.ConcurrentHashMap

internal data class CachedEntity(
    val entity: Entity,
) {
    fun toNbt() =
        CompoundTag().apply {
            // saveSelfNbt has a check for RemovalReason.DISCARDED
            EntityType.getKey(entity.type)?.let { putString(Entity.ID_TAG, it.toString()) }
            entity.saveWithoutId(this)

            // A saddled mount the player never opened saves no SaddleItem: the saddle
            // rides slot 0 of the unsynced inventory (see WdlAbstractHorseAccessor).
            // isSaddled() is synced, so reconstruct a plain saddle from it and keep
            // capture from depending on opening every mount. A custom-named or
            // enchanted saddle is kept in full only when the screen was opened; this
            // fallback writes the vanilla item. Llamas are not saddleable, so the flag
            // never sets for them.
            if (entity is AbstractHorse && entity.isSaddled && !contains("SaddleItem", Tag.TAG_COMPOUND.toInt())) {
                put("SaddleItem", ItemStack(Items.SADDLE).save(entity.registryAccess()))
            }

            if (config.download.entityBehavior.modifyEntityBehavior) {
                putByte(
                    "NoAI",
                    config.download.entityBehavior.noAI
                        .toByte(),
                )
                putByte(
                    "NoGravity",
                    config.download.entityBehavior.noGravity
                        .toByte(),
                )
                putByte(
                    "Invulnerable",
                    config.download.entityBehavior.invulnerable
                        .toByte(),
                )
                putByte(
                    "Silent",
                    config.download.entityBehavior.silent
                        .toByte(),
                )
            }

            // PersistenceRequired is server-authoritative and arrives as false on the
            // client, so name-tagged mobs would despawn after world load. Restore the
            // flag here: always for named mobs (vanilla's NameTagItem path), and for
            // every mob when the aggressive opt-in is set.
            if (entity is Mob && (entity.hasCustomName() || config.download.entityBehavior.forceMobPersistence)) {
                putByte("PersistenceRequired", 1)
            }

            // Strip lodestone targets from any items this entity carries (held, equipped,
            // chest-vehicle/horse inventory, dropped item, passengers) so a captured entity
            // cannot disclose a coordinate outside the download area.
            ItemCoordinateScrub.scrubUnlessKept(this)
        }

    fun cache() {
        // UUID-keyed ConcurrentHashMap: writer is the client thread on cache,
        // reader is the IO coroutine via EntitiesStorable.compound, and
        // put-returns-prior swaps a re-arriving wrapper in O(1).
        val perChunk =
            SessionCache
                .entitiesFor(entity.level().dimension())
                .computeIfAbsent(entity.chunkPosition()) { ConcurrentHashMap() }
        val previous = perChunk.put(entity.uuid, this)
        val previousEntity = previous?.entity

        // Container-entity inventory does not ride respawn (server only sends
        // contents on screen-open). Two recovery paths feed the fresh empty
        // Entity, mutually exclusive:
        if (entity is ContainerEntity && entity.isChestVehicleEmpty) {
            if (previousEntity is ContainerEntity && !previousEntity.isChestVehicleEmpty) {
                // In-session orphan transfer: chunk-unload-reload or
                // dimension-switch-and-return hands us a fresh empty Entity at
                // a UUID we already wrote items for. Copy items over; the rim
                // stays off because scannedEntityUuids is UUID-keyed and the
                // prior open already added this UUID. Recovered-blue is
                // reserved for cross-session resume per the visual semantic,
                // so do NOT call markScanned(fromCache = true) here.
                for (i in 0 until entity.containerSize) {
                    entity.setItem(i, previousEntity.getItem(i).copy())
                }
            } else {
                // Cross-session resume: EntityRecoveryScanner staged inventory
                // NBT from entities/*.mca at drain start, keyed by UUID. Hydrate
                // and promote to loadedEntityUuids for the recovered-blue rim.
                // Without this branch the empty live entity would ride the
                // chunk-save merge and overwrite the disk's captured Items NBT
                // with empty at the next chunk-unload.
                val savedNbt = SessionCache.pendingEntityRecovery.remove(entity.uuid)
                if (savedNbt != null) {
                    val recovered = NonNullList.withSize(entity.containerSize, ItemStack.EMPTY)
                    ContainerHelper.loadAllItems(savedNbt, recovered, entity.level().registryAccess())
                    for (i in 0 until entity.containerSize) {
                        entity.setItem(i, recovered[i])
                    }
                    entity.markScanned(fromCache = true)
                }
            }
        }

        // The saddle (inventory slot 0) and a chested mount's chest (slots 1+)
        // cannot ride the ContainerEntity path above; the field is empty here for
        // the same reason (see WdlAbstractHorseAccessor). Same two recovery shapes,
        // reached through the accessor and the horse NBT layout (the "Slot" byte is
        // the chest index, slot 0 the saddle). The saddle is recovered for every
        // saddleable mount; the chest, and the recovered-blue promotion, stay
        // chested-only: markScanned fires only when chest content actually returns.
        if (entity is AbstractHorse && entity.hasEmptyInventory()) {
            val accessor = entity as WdlAbstractHorseAccessor
            if (previousEntity is AbstractHorse && previousEntity.hasInventoryContents()) {
                // In-session orphan transfer, same intent as the ContainerEntity
                // branch: copy the prior wrapper's inventory (chest and saddle) onto
                // the fresh empty arrival and leave the rim off (the UUID is already
                // scanned).
                val previousInventory = (previousEntity as WdlAbstractHorseAccessor).inventory
                val rebuilt = SimpleContainer(entity.inventorySize)
                for (i in 0 until minOf(rebuilt.containerSize, previousInventory.containerSize)) {
                    rebuilt.setItem(i, previousInventory.getItem(i).copy())
                }
                accessor.inventory = rebuilt
            } else {
                // Cross-session resume: rebuild from the staged horse NBT. Promote to
                // recovered-blue only when chest content actually came back; a mount
                // staged for its saddle alone keeps the saddle but stays unscanned-red,
                // because its chest was never captured.
                val savedNbt = SessionCache.pendingEntityRecovery.remove(entity.uuid)
                if (savedNbt != null) {
                    accessor.inventory = buildHorseInventory(entity, savedNbt)
                    val recoveredChestContent = !savedNbt.getList("Items", Tag.TAG_COMPOUND.toInt()).isEmpty()
                    if (recoveredChestContent) entity.markScanned(fromCache = true)
                }
            }
        }

        // Mirror ChunkStorable.cache(): bump the HUD-visible entity counter on
        // observation instead of waiting for the drain to write the chunk's
        // entity list. UUID-keyed set, so re-cache on chunk reload is a no-op.
        SessionStatistics.entities.add(entity.uuid)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is CachedEntity) return super.equals(other)
        return entity.uuid == other.entity.uuid
    }

    override fun hashCode() = entity.uuid.hashCode()
}

// Inventory-state predicates for the recovery branch (see WdlAbstractHorseAccessor:
// a fresh arrival's inventory reads empty, size 1 for a mount with no chest).
// hasEmptyInventory gates the live entity; hasInventoryContents gates the previous
// wrapper, so an in-session reload transfers a renamed saddle as well as any chest.
private fun AbstractHorse.hasEmptyInventory(): Boolean {
    val inventory = (this as WdlAbstractHorseAccessor).inventory
    return (0 until inventory.containerSize).all { inventory.getItem(it).isEmpty }
}

private fun AbstractHorse.hasInventoryContents(): Boolean {
    val inventory = (this as WdlAbstractHorseAccessor).inventory
    return (0 until inventory.containerSize).any { !inventory.getItem(it).isEmpty }
}

// Rebuilds a mount's inventory from staged save NBT, mirroring
// AbstractChestedHorse.readAdditionalSaveData: the "Slot" byte is the chest index,
// one below the inventory index, and the SaddleItem rides slot 0. Size to the live
// entity, widened to max(Slot)+2 only if the staged NBT indexes past it.
private fun buildHorseInventory(
    entity: AbstractHorse,
    nbt: CompoundTag,
): SimpleContainer {
    val registry = entity.registryAccess()
    val items = nbt.getList("Items", Tag.TAG_COMPOUND.toInt())
    val maxSlot = items.maxOfOrNull { (it as CompoundTag).getByte("Slot").toInt() and 255 } ?: -1
    val inventory = SimpleContainer(maxOf(entity.inventorySize, maxSlot + 2))
    for (tag in items) {
        val itemTag = tag as CompoundTag
        val slot = (itemTag.getByte("Slot").toInt() and 255) + 1
        if (slot < inventory.containerSize) {
            inventory.setItem(slot, ItemStack.parse(registry, itemTag).orElse(ItemStack.EMPTY))
        }
    }
    if (nbt.contains("SaddleItem", Tag.TAG_COMPOUND.toInt())) {
        val saddle = ItemStack.parse(registry, nbt.getCompound("SaddleItem")).orElse(ItemStack.EMPTY)
        if (saddle.`is`(Items.SADDLE)) {
            inventory.setItem(0, saddle)
        }
    }
    return inventory
}
