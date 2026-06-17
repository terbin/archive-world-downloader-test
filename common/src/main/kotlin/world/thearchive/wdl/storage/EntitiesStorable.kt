package world.thearchive.wdl.storage

import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.IntArrayTag
import net.minecraft.nbt.ListTag
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.CURRENT_VERSION
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.config
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.cache.CachedEntity

internal class EntitiesStorable(
    val chunkPos: ChunkPos,
    val entities: Collection<CachedEntity>, // can be empty, signifies we should clear any previously saved entities
    val world: Level,
) : Storable,
    HudStorable {
    val dimensionPath: String = world.dimension().location().path
    private val writer = RegionFileWriter(chunkPos, world, "entities")

    override fun shouldStore() = config.download.contents.entities

    override val category: String = "wdl.hud.stage.entities"

    private fun toNbt() =
        CompoundTag().apply {
            put(
                "Entities",
                ListTag().apply {
                    entities.forEach { entity ->
                        // Vanilla MC nests passengers inside their vehicle's Passengers tag
                        // via Entity.saveWithoutId. Writing a passenger as a top-level entry
                        // too would put its UUID in the chunk twice, and EntityLookup.add
                        // silently rejects the second occurrence with a Duplicate entity UUID
                        // warn: the standalone entry wins and the vehicle loads empty.
                        if (entity.entity.isPassenger) return@forEach
                        try {
                            add(entity.toNbt())
                        } catch (e: Exception) {
                            // Skip the bad entity; otherwise the catch in
                            // RegionFileWriter.write drops every entity in the chunk.
                            // Log entity type + UUID only: Entity.toString() embeds
                            // live x/y/z and ChunkPos.toString() prints chunk-grid
                            // coords, so the prior format leaked the user's current
                            // surroundings into latest.log every time an entity failed
                            // to serialize.
                            val key = EntityType.getKey(entity.entity.type) ?: "<unknown>"
                            log.error("Failed to serialize entity $key (uuid=${entity.entity.uuid}); skipping it", e)
                        }
                    }
                },
            )

            putInt("DataVersion", CURRENT_VERSION)
            put("Position", IntArrayTag(intArrayOf(chunkPos.x, chunkPos.z)))
            if (config.debug.logSavedEntities) {
                entities.forEach { entity ->
                    val key = EntityType.getKey(entity.entity.type) ?: "<unknown>"
                    log.info("Entity saved: $key (uuid=${entity.entity.uuid})")
                }
            }
        }

    override fun store(session: LevelStorageSource.LevelStorageAccess) {
        if (!shouldStore()) return
        val storage = writer.resolveStorage(session) ?: return
        if (entities.isEmpty()) {
            if (!storage.hasChunk(chunkPos)) {
                // No prior data for this slot; clearing it would only create an
                // empty .mca file to zero out a slot that is already absent.
                return
            }
            if (config.debug.logSavedEntities) {
                log.info("Removing any previously saved entities from a chunk that emptied out")
            }
            writer.write(storage, null)
            return
        }
        writer.write(storage, toNbt())
        incrementStatistics()
    }

    private fun incrementStatistics() {
        entities.forEach { SessionStatistics.entities.add(it.entity.uuid) }
        SessionStatistics.dimensions.add(dimensionPath)
    }
}
