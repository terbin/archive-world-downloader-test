package world.thearchive.wdl.storage

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.FileUtil
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtAccounter
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.Tag
import net.minecraft.resources.ResourceLocation
import net.minecraft.util.ExceptionCollector
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.chunk.storage.RegionFile
import net.minecraft.world.level.chunk.storage.RegionStorageInfo
import world.thearchive.wdl.CURRENT_VERSION
import world.thearchive.wdl.MAX_NBT_READ_BYTES
import world.thearchive.wdl.MCA_EXTENSION
import world.thearchive.wdl.MOD_ID
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.cache.SessionCache
import java.io.DataOutput
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal open class RegionStorage internal constructor(
    private val directory: Path,
    private val dsync: Boolean,
) : AutoCloseable {
    private val cachedRegionFiles: Long2ObjectLinkedOpenHashMap<RegionFile?> = Long2ObjectLinkedOpenHashMap()
    private val knownExistingRegions = LongOpenHashSet()

    companion object {
        // LRU cap on open RegionFile handles; the least-recently-used is closed past this.
        // Bounds open file descriptors during a wide drain that touches many regions.
        private const val MAX_CACHED_REGION_FILES = 256

        // Seems to only be used for MC's profiler
        // simpler to just use a default key instead of wiring this all in here
        val DEFAULT_STORAGE_KEY: RegionStorageInfo = RegionStorageInfo(MOD_ID, Level.OVERWORLD, "chunk")
    }

    @Throws(IOException::class)
    private fun regionFileAt(pos: ChunkPos): RegionFile {
        val longPos = ChunkPos.asLong(pos.regionX, pos.regionZ)
        cachedRegionFiles.getAndMoveToFirst(longPos)?.let { return it }

        if (cachedRegionFiles.size >= MAX_CACHED_REGION_FILES) {
            cachedRegionFiles.removeLast()?.close()
        }

        FileUtil.createDirectoriesSafe(directory)
        val path = directory.resolve("r." + pos.regionX + "." + pos.regionZ + MCA_EXTENSION)
        val regionFile = RegionFile(DEFAULT_STORAGE_KEY, path, directory, dsync)
        cachedRegionFiles.putAndMoveToFirst(longPos, regionFile)
        return regionFile
    }

    private fun hasRegionFile(pos: ChunkPos): Boolean {
        val regionKey = ChunkPos.asLong(pos.regionX, pos.regionZ)
        if (knownExistingRegions.contains(regionKey)) return true
        val path = directory.resolve("r.${pos.regionX}.${pos.regionZ}${MCA_EXTENSION}")
        val exists = Files.exists(path)
        // Only cache existence; absence stays uncached because a later write()
        // in the same session may materialize the file.
        if (exists) knownExistingRegions.add(regionKey)
        return exists
    }

    fun hasChunk(pos: ChunkPos): Boolean {
        if (!hasRegionFile(pos)) return false
        return regionFileAt(pos).hasChunk(pos)
    }

    @Throws(IOException::class)
    fun write(
        pos: ChunkPos,
        nbt: CompoundTag?,
    ) {
        val regionFile = regionFileAt(pos)
        if (nbt == null) {
            regionFile.clear(pos)
        } else {
            regionFile.getChunkDataOutputStream(pos).use { dataOutputStream ->
                NbtIo.writeUnnamedTagWithFallback(nbt, dataOutputStream as DataOutput)
            }
            knownExistingRegions.add(ChunkPos.asLong(pos.regionX, pos.regionZ))
        }
    }

    private fun nbtAt(chunkPos: ChunkPos) =
        regionFileAt(chunkPos).getChunkDataInputStream(chunkPos)?.use { dataInputStream ->
            NbtIo.read(dataInputStream, NbtAccounter.create(MAX_NBT_READ_BYTES))
        }

    fun migrationDataAt(
        chunkPos: ChunkPos,
        world: Level,
    ): List<BlockEntity> {
        val chunkNbt = nbtAt(chunkPos) ?: return emptyList()
        // Refuse to migrate block entities from a chunk written by a different MC
        // version. Reading them under the running version would interpret the NBT
        // against the wrong schema, and a partial migration is worse than none.
        // Captures we write always stamp the running DataVersion via
        // SerializableChunkData.write, so a mismatch means the user upgraded MC
        // (or imported foreign region files) between captures. CompoundTag.getInt
        // returns 0 when the key is absent (verified via javap on 1.21.4 mojmap:
        // contains(key, 99) -> iconst_0/ireturn on the miss branch, ClassCastException
        // handler also returns 0). CURRENT_VERSION is never 0 on a 1.21.x branch,
        // so a missing DataVersion fails the equality and falls through to the
        // safe skip rather than parsing under whatever the wrong-version schema
        // would have been.
        val storedVersion = chunkNbt.getInt("DataVersion")
        if (storedVersion != CURRENT_VERSION) {
            log.warn(
                "Skipping block-entity reload for chunk $chunkPos: stored DataVersion " +
                    "$storedVersion differs from running $CURRENT_VERSION",
            )
            return emptyList()
        }
        // Walking the block_entities ListTag directly skips
        // SerializableChunkData.parse, which would build sections, lighting,
        // heightmaps, and biomes that the migration path does not consume. The
        // structural validation parse offers (Status-field gate for proto chunks)
        // collapses to a safe outcome here: a proto chunk has no block_entities
        // key, so getList returns empty and the migration emits nothing.
        // BlockEntity.loadStatic encapsulates ResourceLocation.tryParse (which
        // returns null on malformed ids instead of throwing), the
        // BLOCK_ENTITY_TYPE registry lookup, and create + loadWithComponents
        // under one helper that returns null on error. That keeps
        // attacker-controlled NBT off our own parse/registry surface.
        // The supported-id and has-content checks run BEFORE loadStatic so the
        // allocation-heavy BlockEntity construct only fires for survivors;
        // BlockEntityMigrationStorable.store no longer re-filters on these axes.
        // Modded BE ids fall out here because supportedBlockEntityIDs mirrors the
        // vanilla-only live-class predicate. The has-content check is the
        // cross-session discriminator: vanilla saveAdditional emits the same
        // empty-Items shape for never-opened and opened-empty containers, so an
        // unfiltered emit would paint every chunk-loaded container blue. Recover
        // only on disk evidence of actual content.
        val supportedIDs = SessionCache.supportedBlockEntityIDs
        return chunkNbt.getList("block_entities", Tag.TAG_COMPOUND.toInt())?.mapNotNull { rawTag ->
            val tag = rawTag as? CompoundTag ?: return@mapNotNull null
            val idStr = tag.getString("id")
            if (idStr !in supportedIDs) return@mapNotNull null
            if (!hasContent(tag)) return@mapNotNull null
            val pos = BlockPos(tag.getInt("x"), tag.getInt("y"), tag.getInt("z"))
            val id = ResourceLocation.tryParse(idStr) ?: return@mapNotNull null
            val state = BuiltInRegistries.BLOCK.getValue(id).defaultBlockState()
            BlockEntity.loadStatic(pos, state, tag, world.registryAccess())
        } ?: emptyList()
    }

    // Per-type content probe over the on-disk NBT for the supported BE families.
    // Items: every container BE (chest, trapped_chest, barrel, hopper, dispenser,
    // dropper, shulker_box, furnace, blast_furnace, smoker, brewing_stand, crafter,
    // chiseled_bookshelf). Book: lectern (saveAdditional gates on isEmpty, so the
    // key is absent on empty). bees: beehive (Codec writes the key unconditionally,
    // so list-emptiness is the signal). RecordItem: jukebox (gated on isEmpty
    // identically to lectern). All four key names verified against MC 1.21.4 mojmap
    // saveAdditional bytecode (hash 814163857); reverify per MC bump.
    private fun hasContent(tag: CompoundTag): Boolean {
        val items = tag.getList("Items", Tag.TAG_COMPOUND.toInt())
        if (items != null && !items.isEmpty()) return true
        if (tag.contains("Book")) return true
        val bees = tag.getList("bees", Tag.TAG_COMPOUND.toInt())
        if (bees != null && !bees.isEmpty()) return true
        if (tag.contains("RecordItem")) return true
        return false
    }

    @Throws(IOException::class)
    override fun close() {
        val exceptionCollector = ExceptionCollector<IOException>()

        cachedRegionFiles.values.filterNotNull().forEach { regionFile ->
            try {
                regionFile.close()
            } catch (ioException: IOException) {
                exceptionCollector.add(ioException)
            }
        }

        exceptionCollector.throwIfPresent()
    }
}
