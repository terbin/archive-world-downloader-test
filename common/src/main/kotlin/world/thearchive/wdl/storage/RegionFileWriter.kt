package world.thearchive.wdl.storage

import net.minecraft.nbt.CompoundTag
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.log

// Per-drain LRU storage lookup + chunk write. Composes into the concrete
// Storables (ChunkStorable, EntitiesStorable) instead of the prior
// inheritance-based parent. resolveStorage memoizes one RegionStorage per
// resolved path across the active drain; write() runs the storage.write
// under a try/catch that logs but does not propagate, so a single failing
// chunk does not abort the drain.
internal class RegionFileWriter(
    val chunkPos: ChunkPos,
    val world: Level,
    private val suffix: String,
) {
    fun resolveStorage(session: LevelStorageSource.LevelStorageAccess): RegionStorage? {
        val cachedStorages =
            StoragePipeline.cachedStorages ?: run {
                log.error("Region file write requested outside an active drain context")
                return null
            }
        val root = session.getLevelPath(LevelResource.ROOT)
        val folder = DimensionPaths.dimensionFolder(world)
        val path =
            DimensionPaths.regionDirectory(root, folder, suffix) ?: run {
                log.error("Refusing region write outside world dir for folder '$folder'")
                return null
            }
        return cachedStorages.getOrPut(path.toString()) {
            RegionStorage(path, false)
        }
    }

    fun write(
        storage: RegionStorage,
        nbt: CompoundTag?,
    ) {
        try {
            storage.write(chunkPos, nbt)
        } catch (e: Exception) {
            log.error("Failed to write chunk $chunkPos in $suffix", e)
        }
    }
}
