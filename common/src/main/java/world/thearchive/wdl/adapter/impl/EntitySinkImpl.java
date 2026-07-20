package world.thearchive.wdl.adapter.impl;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.TagValueOutput;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.adapter.EntitySink;

/**
 * 1.21.11 entity sink: a client-safe lift of {@code EntityStorage.storeEntities}'s write branch.
 *
 * <p>Two steps (see {@link EntitySink}): {@link #encodeChunk(List, ChunkPos, RegistryAccess, boolean)} serializes
 * the live client entities, and {@link #encodeChunk(List, ChunkPos)}
 * builds the entities-region envelope from already-serialized tags (pure, so the headless round-trip
 * guards it).
 */
public final class EntitySinkImpl implements EntitySink {
    @Override
    public @Nullable CompoundTag encodeChunk(List<Entity> entities, ChunkPos pos, RegistryAccess registries,
            boolean forceMobPersistence) {
        // Lift of EntityStorage.storeEntities, server-free: a DISCARDING ProblemReporter replaces the
        // ServerLevel-scoped collector (the write path's only ServerLevel touch).
        List<CompoundTag> entityTags = new ArrayList<>();
        for (Entity entity : entities) {
            if (!entity.shouldBeSaved()) {
                continue; // drops passengers (they also nest under their vehicle's Passengers list, so the flat
                         // list would otherwise write them twice), removed entities, and player-only vehicles
            }
            TagValueOutput out = DiscardingTagOutput.create(registries);
            if (saveDroppingUnsavableLeashes(entity, out)) {
                CompoundTag entityTag = out.buildResult();
                boolean isMob = entity instanceof Mob;
                boolean namedMob = false;
                boolean derivedPickup = false;
                if (entity instanceof Mob mob) {
                    namedMob = mob.hasCustomName();
                    derivedPickup = NaturalEquipment.wasLootEquipped(mob);
                }
                applyMobPersistence(entityTag, isMob, namedMob, derivedPickup, forceMobPersistence);
                entityTags.add(entityTag);
            }
        }
        return encodeChunk(entityTags, pos);
    }

    /**
     * Save the entity, first detaching any leash the client cannot save from the entity and its passengers. A
     * leash with neither a resolved holder nor a delayed attachment is what vanilla's {@link Leashable.LeashData}
     * codec requireNonNulls on, so {@link Entity#save} throws on it; and because save recurses into passengers, a
     * passenger's unsavable leash aborts the whole vehicle group, dropping a chested mob's container with it.
     * Detaching just those unsavable leash links loses only the leash, mirroring the reconstruct path which leaves
     * an unresolved leash link unset. Capture runs on the client main thread, so the detach is unobservable, and
     * every detached leash is restored before returning so the live entities are unchanged.
     */
    private static boolean saveDroppingUnsavableLeashes(Entity entity, TagValueOutput out) {
        List<DetachedLeash> detached = detachIfUnsavable(entity, null);
        if (entity.isVehicle()) {
            for (Entity passenger : entity.getIndirectPassengers()) {
                detached = detachIfUnsavable(passenger, detached);
            }
        }
        try {
            return entity.save(out);
        } finally {
            if (detached != null) {
                for (DetachedLeash restore : detached) {
                    restore.leashable().setLeashData(restore.leashData());
                }
            }
        }
    }

    private static @Nullable List<DetachedLeash> detachIfUnsavable(Entity entity,
            @Nullable List<DetachedLeash> detached) {
        if (entity instanceof Leashable leashable) {
            Leashable.LeashData leashData = leashable.getLeashData();
            // Vanilla's LeashData codec requireNonNulls a leash with neither a resolved holder nor a delayed
            // attachment, so save() throws on exactly that state; a resolvable leash still saves normally
            if (leashData != null && leashData.leashHolder == null && leashData.delayedLeashInfo == null) {
                List<DetachedLeash> list = detached != null ? detached : new ArrayList<>();
                list.add(new DetachedLeash(leashable, leashData));
                leashable.setLeashData(null);
                return list;
            }
        }
        return detached;
    }

    private record DetachedLeash(Leashable leashable, Leashable.LeashData leashData) {}

    /**
     * Restore the server-authoritative {@code PersistenceRequired} the client never receives. Two vanilla
     * mechanisms set it that the capture can reconstruct: the NameTagItem sets it on any {@link Mob} it
     * renames, and {@code Mob.setItemSlotAndDropWhenKilled} sets it when a mob equips a picked-up item. A
     * named mob and a mob whose equipment proves such a pickup (an item impossible for its natural spawn,
     * {@link NaturalEquipment#wasLootEquipped}) are both stamped unconditionally, since either is a lossless
     * correctness restoration. With {@code forceMobPersistence} on, every captured {@link Mob} is stamped too.
     * A non-Mob entity is never touched.
     */
    static void applyMobPersistence(CompoundTag entityTag, boolean isMob, boolean namedMob,
            boolean derivedPickup, boolean forceMobPersistence) {
        if (namedMob || derivedPickup || (isMob && forceMobPersistence)) {
            entityTag.putBoolean("PersistenceRequired", true);
        }
    }

    @Override
    public @Nullable CompoundTag encodeChunk(List<CompoundTag> entityTags, ChunkPos pos) {
        if (entityTags.isEmpty()) {
            return null; // skip empty entity-chunks: capture omits them (vanilla writes IOWorker.STORE_EMPTY)
        }
        ListTag entities = new ListTag();
        for (CompoundTag entityTag : entityTags) {
            entities.add(entityTag);
        }
        CompoundTag tag = NbtUtils.addCurrentDataVersion(new CompoundTag());
        tag.put("Entities", entities);
        tag.store("Position", ChunkPos.CODEC, pos);
        return tag;
    }
}
