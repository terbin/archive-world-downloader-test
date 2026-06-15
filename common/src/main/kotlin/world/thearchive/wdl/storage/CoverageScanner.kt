package world.thearchive.wdl.storage

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.chunk.storage.RegionFile
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.cache.SessionCache
import world.thearchive.wdl.storage.report.ChunkLogAppender
import java.nio.file.Files
import java.nio.file.Path

/**
 * Rebuilds the in-memory saved-chunk set from region files already on disk
 * so cross-session coverage survives a resume.
 *
 * Lazy per-dimension. Fires at session start for the dimension the player is in,
 * and again from the post-handleRespawn hook (dispatched onto
 * [StoragePipeline.launchOnIO]) for any new dimension entered during the session. Keys
 * the seeded set by [Level.dimension] (the client's actual ResourceKey) and
 * resolves the disk folder by dimension TYPE via
 * [DimensionPaths.dimensionFolder], the same routing the live-capture path
 * already uses. That alignment is the fix for the Multiverse-Core case: a
 * world like `worlds/survival/survival_nether` reaches the client as a
 * custom ResourceKey, but its on-disk chunks live in `DIM-1/` (TYPE-routed),
 * and the prior implementation iterated three hardcoded vanilla ResourceKeys
 * and stored hits under those, so the XaeroPlus query under the live custom
 * key found nothing.
 *
 * Population is additive and best-effort: merges into the per-dimension set
 * that [world.thearchive.wdl.storage.ChunkStorable.cache] extends (never
 * replacing), reuses the same synchronized guard, and swallows its own IO
 * errors so a corrupt region file cannot abort the capture. The
 * [SessionCache.seededDimensions] guard makes repeated calls for the same dimension a
 * no-op.
 */
internal object CoverageScanner {
    private const val REGION_SIZE = 32
    private val REGION_FILE_NAME = Regex("""^r\.(-?\d+)\.(-?\d+)\.mca$""")

    internal fun seedIfNeeded(
        sessionRoot: Path,
        world: Level,
    ) {
        // Resolve the live dimension key and its TYPE-routed disk folder, then hand
        // both to the Level-free core. DimensionPaths.dimensionFolder routes by
        // dimension TYPE (overworld -> root, nether -> DIM-1/, end -> DIM1/,
        // datapack/custom-type -> dimensions/.../), matching the live-capture write
        // side; MC's own getDimensionPath would route by dimension ID, which on
        // Multiverse points at an empty dimensions/<ns>/<path>/ folder while the
        // chunks actually live in the TYPE-mapped folder.
        seedDimension(sessionRoot, world.dimension(), DimensionPaths.dimensionFolder(world))
    }

    // Level-free core. The dimension key the coverage is stored under is decoupled
    // from the folder the chunks are read from: a Multiverse nether-typed world
    // arrives under a custom key but its chunks live under DIM-1/, so tying the two
    // together would store the hits where the live XaeroPlus query never looks.
    // Lazy per-dimension; the seededDimensions guard makes repeated calls for the
    // same dimension a no-op.
    internal fun seedDimension(
        sessionRoot: Path,
        dimension: ResourceKey<Level>,
        dimensionFolder: String,
    ) {
        if (!SessionCache.seededDimensions.add(dimension)) return
        val wdlDirectory = sessionRoot.resolve("wdl")
        val hits =
            seedFromChunkLog(wdlDirectory, dimension.location().toString())
                ?: seedFromRegionFiles(sessionRoot, dimensionFolder)
        if (hits.isEmpty()) return
        val set = SessionCache.savedDimensionChunks.getOrPut(dimension) { LongOpenHashSet() }
        synchronized(set) { set.addAll(hits) }
        log.info("Coverage scan: seeded {} chunks for {}", hits.size, dimension.location())
    }

    /**
     * Reads the per-dimension chunk log if present (knob-on past sessions wrote one row per save);
     * returns null when the file is absent or empty.
     */
    private fun seedFromChunkLog(
        wdlDirectory: Path,
        dimensionID: String,
    ): LongOpenHashSet? {
        val jsonl = ChunkLogAppender.resolveChunkLogPath(wdlDirectory, dimensionID)
        if (!Files.isRegularFile(jsonl)) return null
        val hits = ChunkLogAppender.readChunkPositions(jsonl)
        return if (hits.isEmpty()) null else hits
    }

    private fun seedFromRegionFiles(
        sessionRoot: Path,
        dimensionFolder: String,
    ): LongOpenHashSet {
        val regionDirectory =
            sessionRoot
                .resolve(dimensionFolder)
                .resolve("region")
        if (!Files.isDirectory(regionDirectory)) return LongOpenHashSet()
        val hits = LongOpenHashSet()
        try {
            Files.newDirectoryStream(regionDirectory, "r.*.mca").use { stream ->
                for (file in stream) scanRegionFile(file, regionDirectory, hits)
            }
        } catch (e: Exception) {
            log.warn("Coverage scan: failed to enumerate region files in {}", regionDirectory, e)
        }
        return hits
    }

    private fun scanRegionFile(
        file: Path,
        regionDirectory: Path,
        hits: LongOpenHashSet,
    ) {
        val match = REGION_FILE_NAME.matchEntire(file.fileName.toString()) ?: return
        val regionX = match.groupValues[1].toInt()
        val regionZ = match.groupValues[2].toInt()
        runCatching {
            // DEFAULT_STORAGE_KEY is profiler-only metadata; reusing the overworld
            // key for every dimension does not affect the read. dsync=false: a
            // read needs no synchronous writes.
            RegionFile(RegionStorage.DEFAULT_STORAGE_KEY, file, regionDirectory, false).use { regionFile ->
                for (localX in 0 until REGION_SIZE) {
                    for (localZ in 0 until REGION_SIZE) {
                        val pos = ChunkPos(regionX * REGION_SIZE + localX, regionZ * REGION_SIZE + localZ)
                        if (regionFile.hasChunk(pos)) hits.add(pos.toLong())
                    }
                }
            }
        }.onFailure { log.warn("Coverage scan: skipped unreadable region file {}", file, it) }
    }
}
