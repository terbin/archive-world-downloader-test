package world.thearchive.wdl.storage

import net.minecraft.core.UUIDUtil
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtAccounter
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.Tag
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.chunk.storage.RegionFile
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.CURRENT_VERSION
import world.thearchive.wdl.MAX_NBT_READ_BYTES
import world.thearchive.wdl.config
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.cache.SessionCache
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/**
 * Pre-loads inventory NBT from previously-saved `entities` region files at drain start so
 * that [world.thearchive.wdl.storage.cache.CachedEntity.cache] can re-hydrate a fresh empty
 * live entity arriving from the server with the inventory the prior session captured. Stages
 * any entity that saved a non-empty `Items` list or a `SaddleItem`: chest minecart, chest
 * boat, and hopper minecart, plus chested mounts and their saddles (donkey, mule, llama). Mirrors
 * [world.thearchive.wdl.storage.BlockEntityMigrationStorable] for block entities
 * but uses a single up-front pass instead of a per-chunk-load hook: live entities
 * arrive on the client through separate
 * [net.minecraft.network.protocol.game.ClientboundAddEntityPacket] frames after the
 * chunk packet, so a per-chunk read would race entity arrival; a UUID-keyed map
 * populated before any chunk-load can fire removes the ordering hazard.
 *
 * Without this, resuming a save that holds an opened chest minecart, chest boat, hopper
 * minecart, or chested mount would observe an empty live entity, write that empty state
 * through the regular chunk-save merge, and overwrite the disk's captured items with empty
 * NBT. Same root mechanism as the block-entity cross-session leak fixed in
 * ChunkStorable.mergedBlockEntitiesByPos, just on the entity side.
 *
 * Only the three vanilla dimension folders are scanned; Bukkit/Paper/Multiverse
 * non-vanilla worlds reach the client typed as one of these (see
 * EntitiesStorable.dimensionPath for the matching reason on the write side).
 */
internal object EntityRecoveryScanner {
    private const val REGION_SIZE = 32
    private val REGION_FILE_NAME = Regex("""^r\.(-?\d+)\.(-?\d+)\.mca$""")
    private val VANILLA_DIMENSIONS = listOf(Level.OVERWORLD, Level.NETHER, Level.END)

    fun run(session: LevelStorageSource.LevelStorageAccess) {
        if (!config.download.contents.reloadBlockEntities) return
        var total = 0
        for (dimension in VANILLA_DIMENSIONS) {
            total += scanDimension(session, dimension)
        }
        if (total > 0) {
            log.info("Entity recovery scan: staged {} entities with stored Items or a saddle for cross-session inventory recovery", total)
        }
    }

    private fun scanDimension(
        session: LevelStorageSource.LevelStorageAccess,
        dimension: ResourceKey<Level>,
    ): Int {
        val directory = session.getDimensionPath(dimension).resolve("entities")
        if (!Files.isDirectory(directory)) return 0
        var count = 0
        try {
            Files.newDirectoryStream(directory, "r.*.mca").use { stream ->
                for (file in stream) count += scanFile(file, directory)
            }
        } catch (e: Exception) {
            log.warn("Entity recovery scan: failed to enumerate entities region files in {}", directory, e)
        }
        return count
    }

    private fun scanFile(
        file: Path,
        directory: Path,
    ): Int {
        val match = REGION_FILE_NAME.matchEntire(file.fileName.toString()) ?: return 0
        val regionX = match.groupValues[1].toInt()
        val regionZ = match.groupValues[2].toInt()
        var count = 0
        try {
            // DEFAULT_STORAGE_KEY is profiler-only metadata; reusing the overworld key
            // for every dimension does not affect the read. dsync=false: a read needs
            // no synchronous writes.
            RegionFile(RegionStorage.DEFAULT_STORAGE_KEY, file, directory, false).use { regionFile ->
                for (localX in 0 until REGION_SIZE) {
                    for (localZ in 0 until REGION_SIZE) {
                        val pos = ChunkPos(regionX * REGION_SIZE + localX, regionZ * REGION_SIZE + localZ)
                        count += harvestChunkIfFresh(regionFile, pos, file)
                    }
                }
            }
        } catch (e: Exception) {
            log.warn("Entity recovery scan: failed to open region file {}", file, e)
        }
        return count
    }

    // Per-chunk runCatching: a single malformed chunk used to bubble out of the
    // region-wide try and drop up to 1023 siblings; isolating the catch to one
    // chunk caps the availability hit at one entity-recovery row.
    private fun harvestChunkIfFresh(
        regionFile: RegionFile,
        pos: ChunkPos,
        file: Path,
    ): Int {
        if (!regionFile.hasChunk(pos)) return 0
        return runCatching {
            val nbt =
                regionFile.getChunkDataInputStream(pos)?.use { stream ->
                    NbtIo.read(stream, NbtAccounter.create(MAX_NBT_READ_BYTES))
                } ?: return@runCatching 0
            // Mirror the chunk-side DataVersion gate at
            // RegionStorage.migrationDataAt: harvesting entity NBT
            // under a different schema would stage prior-version CompoundTags
            // into SessionCache.pendingEntityRecovery and feed them to live
            // ContainerEntity instances at codec-load time, where schema
            // confusion can fire.
            val storedVersion = nbt.getInt("DataVersion")
            if (storedVersion != CURRENT_VERSION) {
                log.warn(
                    "Entity recovery scan: skipping chunk $pos in {}: stored DataVersion " +
                        "$storedVersion differs from running $CURRENT_VERSION",
                    file,
                )
                return@runCatching 0
            }
            harvestChunk(nbt)
        }.onFailure { log.warn("Entity recovery scan: skipping unreadable chunk $pos in {}", file, it) }
            .getOrDefault(0)
    }

    // Sub-angle-C invariant: the literal NBT keys "Entities", "Items", and the
    // UUID-int-array encoding mirror vanilla saveWithoutId output for MC 1.21.4
    // (Entity.UUID_TAG is "UUID" and the id is written as IntArray of length 4
    // via NbtUtils.createUUID). A future MC bump that renames "Entities" to
    // snake_case (block_entities-style), reshapes the items field (e.g. into a
    // component store), or changes UUID encoding would silently break recovery
    // without throwing. Reverify per MC bump alongside EntitiesStorable, the
    // write side that has to keep matching the same shape.
    private fun harvestChunk(nbt: CompoundTag): Int {
        val entities = nbt.getList("Entities", Tag.TAG_COMPOUND.toInt())
        var count = 0
        for (entry in entities) {
            if (tryStageEntity(entry)) count++
        }
        return count
    }

    private fun tryStageEntity(entry: Tag): Boolean {
        if (entry !is CompoundTag) return false
        // Stage on a non-empty chest (Items) or a saddle. The SaddleItem clause lets a
        // chested mount keep a renamed or enchanted saddle on resume even when its chest
        // is empty; CachedEntity.cache decides red versus blue from the Items presence,
        // so staging a bare saddle preserves it without falsely marking the mount.
        val hasItems = !entry.getList("Items", Tag.TAG_COMPOUND.toInt()).isEmpty()
        val hasSaddle = entry.contains("SaddleItem", Tag.TAG_COMPOUND.toInt())
        if (!hasItems && !hasSaddle) return false
        val uuid = readEntityUuid(entry) ?: return false
        SessionCache.pendingEntityRecovery[uuid] = entry
        return true
    }

    // Entity.UUID_TAG is "UUID" and saveWithoutId writes the 128-bit id as a 4-int
    // array (big-endian half-pairs). UUIDUtil.uuidFromIntArray is vanilla's parser
    // for that exact shape; anything that does not match (missing tag, wrong length)
    // is data we cannot match a live entity against, so we filter to a 4-int array
    // before the call.
    private fun readEntityUuid(entry: CompoundTag): UUID? =
        entry.getIntArray("UUID")?.takeIf { it.size == 4 }?.let(UUIDUtil::uuidFromIntArray)
}
