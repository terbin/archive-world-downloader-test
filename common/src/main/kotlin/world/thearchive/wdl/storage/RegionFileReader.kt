package world.thearchive.wdl.storage

import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.log

// Per-drain LRU storage lookup for read-side passes (BlockEntityMigrationStorable).
// Composes into the concrete Storable; same lookup body as RegionFileWriter so
// reads and writes share one RegionStorage per resolved path within a drain.
internal class RegionFileReader(
    val chunkPos: ChunkPos,
    val world: Level,
    private val suffix: String,
) {
    fun open(session: LevelStorageSource.LevelStorageAccess): RegionStorage? {
        val cachedStorages =
            StoragePipeline.cachedStorages ?: run {
                log.error("Region file read requested outside an active drain context")
                return null
            }
        val root = session.getLevelPath(LevelResource.ROOT)
        val folder = DimensionPaths.dimensionFolder(world)
        val path =
            DimensionPaths.regionDirectory(root, folder, suffix) ?: run {
                log.error("Refusing region read outside world dir for folder '$folder'")
                return null
            }
        return cachedStorages.getOrPut(path.toString()) {
            RegionStorage(path, false)
        }
    }
}
