package world.thearchive.wdl.storage

import net.minecraft.FileUtil
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtIo
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.level.saveddata.maps.MapIndex
import net.minecraft.world.level.saveddata.maps.MapItemSavedData
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.DAT_EXTENSION
import world.thearchive.wdl.config
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.cache.SessionCache

// Writes data/idcounts.dat so SP's MapIndex picks up where the capture left
// off. Without this file, a fresh MapIndex defaults to "map" = -1 (see
// Object2IntMap.defaultReturnValue in MapIndex.<init>); the next map the SP
// player allocates would get aux value 0 and silently overwrite our
// data/map_0.dat, then map_1.dat, etc.
//
// MapIndex.getFreeAuxValueForMap reads the stored "map" value, adds 1,
// stores the new value back, and returns it as a MapId. So a stored value
// of N means the last allocated aux is N: exactly the latest map_<N>.dat
// we just wrote. Storing max(captured aux values) makes SP's next
// allocation return N+1, beyond our captured range.
internal class MapIndexStorable(
    // ClientLevel's dynamic-registry handle, snapshotted on the caller's
    // thread so store() on IO never reaches mc.level.
    private val registries: HolderLookup.Provider?,
    private val mapStatesSnapshot: Map<MapId, MapItemSavedData>,
) : Storable {
    // Same filter MapDataStorable applies: only IDs whose map_<id>.dat we
    // actually wrote contribute to the latest-aux watermark. Resolved once
    // so a SessionCache.mapIDs mutation between shouldStore and store cannot
    // skew the count.
    private val maxAuxValue: Int? by lazy {
        mapStatesSnapshot.keys
            .filter { SessionCache.mapIDs.contains(it.id) }
            .maxOfOrNull { it.id }
    }

    // Shares the maps capture toggle: idcounts.dat only matters when we
    // wrote map_<id>.dat that SP could otherwise overwrite.
    override fun shouldStore() = config.download.contents.maps

    override fun store(session: LevelStorageSource.LevelStorageAccess) {
        val registries = registries ?: return
        val latest = maxAuxValue ?: return

        // Round-trip through MapIndex.load + SavedData.save(provider) so
        // the on-disk shape stays whatever the current MC version dictates.
        // load reads a flat {<string>: int} compound into usedAuxIds, and
        // the no-CompoundTag save overload wraps with {data: ..., DataVersion}.
        // If a future MC adds sibling aux counters to MapIndex, this path
        // picks them up at their defaults.
        val seed = CompoundTag().apply { putInt("map", latest) }
        val index = MapIndex.load(seed, registries)
        val wrapped = index.save(registries)

        val dataDirectory = session.getLevelPath(LevelResource.ROOT).resolve("data")
        FileUtil.createDirectoriesSafe(dataDirectory)
        NbtIo.writeCompressed(wrapped, dataDirectory.resolve("${MapIndex.FILE_NAME}${DAT_EXTENSION}"))
        log.info("Saved idcounts (map=$latest).")
    }
}
