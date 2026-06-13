package world.thearchive.wdl.storage

import net.minecraft.FileUtil
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.NbtUtils
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.level.saveddata.maps.MapItemSavedData
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.DAT_EXTENSION
import world.thearchive.wdl.config
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.Storable
import world.thearchive.wdl.storage.StoragePipeline
import world.thearchive.wdl.storage.cache.SessionCache

internal class MapDataStorable(
    // ClientLevel's dynamic-registry handle, snapshotted on the caller's
    // thread so store() on IO never reaches mc.level.
    private val registries: HolderLookup.Provider?,
    private val mapStatesSnapshot: Map<MapId, MapItemSavedData>,
) : Storable,
    HudStorable {
    override fun shouldStore() = config.download.contents.maps

    override val category: String = "wdl.hud.stage.maps"

    override fun store(session: LevelStorageSource.LevelStorageAccess) {
        val dataDirectory = session.getLevelPath(LevelResource.ROOT).resolve("data")
        FileUtil.createDirectoriesSafe(dataDirectory)

        val registries = registries ?: return
        val maps =
            mapStatesSnapshot
                .filterKeys { SessionCache.mapIDs.contains(it.id) }
                .entries
                .toList()
        maps.forEachIndexed { index, (component, mapState) ->
            val id = component.id
            try {
                val tag =
                    CompoundTag().apply {
                        put("data", mapState.save(CompoundTag(), registries))
                        NbtUtils.addCurrentDataVersion(this)
                    }
                val mapFile = dataDirectory.resolve("map_$id${DAT_EXTENSION}")
                // NbtIo.writeCompressed opens the file with CREATE +
                // TRUNCATE_EXISTING, so a separate createNewFile call would
                // be dead motion (the parent dataDirectory is the only
                // pre-existing structure NbtIo needs).
                NbtIo.writeCompressed(tag, mapFile)
                if (config.debug.logSavedMaps) {
                    log.info("Map data saved: $id")
                }
            } catch (e: Exception) {
                // A single map's codec / IO / permissions failure must not
                // abort the rest of the drain. Mirrors the per-entity catch
                // in EntitiesStorable.compound.
                log.error("Failed to save map data for $id", e)
            }
            // maps is non-empty inside its own forEach, so maps.size is a safe divisor.
            StoragePipeline.recordWithinFraction((index + 1).toFloat() / maps.size)
        }
    }
}
