package world.thearchive.wdl.storage

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.storage.SerializableChunkData
import net.minecraft.world.level.dimension.BuiltinDimensionTypes
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.levelgen.blending.BlendingData
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.capture.DimensionDescriptor
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.config
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.cache.BlockEntityObservations
import world.thearchive.wdl.storage.cache.BlockEntitySource
import world.thearchive.wdl.storage.cache.SessionCache
import world.thearchive.wdl.storage.report.ChunkLogAppender
import world.thearchive.wdl.storage.report.ChunkLogRecord
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.EnumMap
import java.util.Optional

internal open class ChunkStorable(
    val chunk: LevelChunk,
) : Storable,
    HudStorable {
    val chunkPos: ChunkPos = chunk.pos
    val world: Level = chunk.level
    val dimensionPath: String = world.dimension().location().path
    private val writer = RegionFileWriter(chunkPos, world, "region")

    init {
        // Seed the PACKET_CHUNK slice for block entities that arrived BEFORE this
        // wrapper was constructed. CaptureController.syncCacheFromWorldState builds
        // ChunkStorables for every already-loaded chunk at capture start, and
        // ChunkEvents.onChunkLoad fires AFTER MC has populated chunk.blockEntities
        // for a freshly-loaded chunk packet, so the LevelChunkMixin setBlockEntity
        // hook never fires for those initial entries; without this seed they would
        // never reach the stream.
        val dimension = world.dimension()
        val registries = world.registryAccess()
        for ((pos, blockEntity) in chunk.blockEntities) {
            BlockEntityObservations.observe(
                dimension,
                pos,
                BlockEntitySource.PACKET_CHUNK,
                System.nanoTime(),
                blockEntity.saveWithFullMetadata(registries),
            )
        }
    }

    override fun shouldStore() = config.download.contents.chunks

    override val category: String = "wdl.hud.stage.chunks"

    fun cache() {
        SessionCache.chunksFor(world.dimension())[chunkPos] = this
        val dimensionChunks = SessionCache.savedDimensionChunks.getOrPut(world.dimension()) { LongOpenHashSet() }
        synchronized(dimensionChunks) {
            dimensionChunks.add(chunkPos.toLong())
        }
        // Bump the user-facing counters at observation time so the HUD's "chunks"
        // and "entities" lines tick up as chunks arrive, not when the drain later
        // writes them to disk: a player standing still never unloads a chunk, so
        // the drain-time path would leave the counter at 0 until they moved. Sets
        // are dedup'd by (dimension, ChunkPos); incrementStatistics re-adds at write time as
        // defense in depth for the onChunkUnload fallback path that constructs a
        // fresh wrapper without going through cache.
        val statisticsChunks = SessionStatistics.chunks.getOrPut(dimensionPath) { LongOpenHashSet() }
        synchronized(statisticsChunks) {
            statisticsChunks.add(chunkPos.toLong())
        }
        SessionStatistics.dimensions.add(dimensionPath)
        SessionStatistics.dimensionDescriptors.putIfAbsent(
            dimensionPath,
            DimensionDescriptor(
                minSectionY = chunk.minSectionY,
                maxSectionY = chunk.maxSectionY,
                dimensionType = resolveCanonicalDimensionType(),
            ),
        )
    }

    fun flush() {
        SessionCache.chunks[world.dimension()]?.remove(chunkPos)
    }

    private fun incrementStatistics() {
        val statisticsChunks = SessionStatistics.chunks.getOrPut(dimensionPath) { LongOpenHashSet() }
        synchronized(statisticsChunks) {
            statisticsChunks.add(chunkPos.toLong())
        }
        SessionStatistics.dimensions.add(dimensionPath)
        SessionStatistics.dimensionDescriptors.putIfAbsent(
            dimensionPath,
            DimensionDescriptor(
                minSectionY = chunk.minSectionY,
                maxSectionY = chunk.maxSectionY,
                dimensionType = resolveCanonicalDimensionType(),
            ),
        )
        if (config.download.contents.chunkLog) {
            appendChunkLog()
        }
    }

    private fun appendChunkLog() {
        val wdlDirectory = CaptureController.wdlDirectory ?: return
        val dimensionID =
            chunk.level
                .dimension()
                .location()
                .toString()
        runCatching {
            ChunkLogAppender.append(
                ChunkLogAppender.resolveChunkLogPath(wdlDirectory, dimensionID),
                buildChunkLogRecord(),
                StoragePipeline.cachedChunkLogWriters,
            )
        }.onFailure { log.warn("Chunk-log append failed for $chunkPos in $dimensionID", it) }
    }

    override fun store(session: LevelStorageSource.LevelStorageAccess) {
        if (!shouldStore()) return
        // avoiding emit here due to flow order issues when capture is stopped
        // i.e., if DownloadDoneStorable is emitted before this,
        // these are not written because they're behind it in the flow
        SessionCache
            .entitiesStorableFor(chunkPos, world)
            ?.store(session)
            ?: run {
                // remove any previously stored entities in this chunk in case there are no entities to store
                EntitiesStorable(chunkPos, emptySet(), world).store(session)
            }
        if (chunk.isEmpty) return
        if (config.download.contents.skipVoidChunks && chunk.sections.all { it.hasOnlyAir() }) {
            // Still log the row so CoverageScanner does not re-evaluate this chunk next resume.
            if (config.download.contents.chunkLog) appendChunkLog()
            return
        }
        val storage = writer.resolveStorage(session) ?: return
        writer.write(storage, toNbt())
        incrementStatistics()
    }

    // kotlinc reads SerializableChunkData.carvingMask as non-null despite the
    // @Nullable on the record-component parameter, so this call needs a suppress;
    // the upstream is the Kotlin compiler, not Parchment. Mojang's chunk format
    // requires null for a fully-generated chunk: write() omits the carving_mask
    // tag only when null, and load() only calls setCarvingMask when non-null, so
    // wrapping the call or passing LongArray(0) would deserialize as mid-generation.

    /**
     * Builds the chunk NBT via MC's own serializer: construct a [SerializableChunkData]
     * from the captured client [LevelChunk] and call [SerializableChunkData.write], so the
     * per-version chunk-NBT format follows MC instead of being manually serialized.
     *
     * This mirrors [SerializableChunkData.copyOf], reading its five [net.minecraft.server.level.ServerLevel] touch-points
     * (light engine, registry access, game time, biome registry, structure context) off the
     * [net.minecraft.client.multiplayer.ClientLevel] instead, with three capture-specific choices:
     *  - block entities come from [BlockEntityObservations] (the per-position rank-fold over
     *    PACKET_CHUNK / PRIOR_SESSION / OPENED_GUI observations) so opened container contents
     *    and recovered disk state win over the chunk-packet stub at fold time;
     *  - `lightCorrect=false`, so `write()` omits `isLightOn` and MC relights on load. A
     *    capture holds light only for the sections it received, so trusting the flag would leave
     *    the gaps unlit;
     *  - each section is `.copy()`-snapshotted (as [SerializableChunkData.copyOf] does), which removes the need for the
     *    concurrent-encode lock workaround, and `structureData` is empty (captures store no
     *    structure starts; `write()` then emits an empty `structures` tag).
     *
     * This approach was prompted by WorldDownloadX by rfresh2 (LGPL-3.0), which validated
     * reusing MC's native save; that mod injects client chunks into a server to reach
     * it where this builds the record on the client, using none of its code.
     */
    @Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
    private fun toNbt(): CompoundTag {
        val level = chunk.level

        val data =
            SerializableChunkData(
                level.registryAccess().lookupOrThrow(Registries.BIOME),
                chunkPos,
                chunk.minSectionY,
                level.gameTime,
                chunk.inhabitedTime,
                chunk.persistedStatus,
                buildBlendingData(),
                chunk.belowZeroRetrogen,
                chunk.upgradeData.copy(),
                null as LongArray?, // carvingMask: null for a full chunk
                buildHeightmaps(),
                chunk.getTicksForSerialization(level.gameTime),
                chunk.postProcessing,
                false, // lightCorrect=false -> write() omits isLightOn
                buildSectionData(),
                emptyList(), // entities: stored separately as EntitiesStorable
                buildMergedBlockEntities(),
                CompoundTag(), // structureData: captures store no structures
            )

        if (config.debug.logSavedChunks) {
            log.info("Chunk saved: $chunkPos ($dimensionPath)")
        }

        return data.write()
    }

    /**
     * Walks the light engine's vertical range, emitting a [SerializableChunkData.SectionData]
     * for each Y that has either a block section or non-empty block/sky light. Sections and
     * light layers are `.copy()`-snapshotted so a concurrent client-side encode cannot corrupt
     * them mid-serialization.
     */
    private fun buildSectionData(): List<SerializableChunkData.SectionData> {
        val lightEngine = chunk.level.chunkSource.lightEngine
        val sections = chunk.sections
        val sectionData = ArrayList<SerializableChunkData.SectionData>()
        var y = lightEngine.minLightSection
        while (y < lightEngine.maxLightSection) {
            val sectionCoord = chunk.getSectionIndexFromSectionY(y)
            val inSection = sectionCoord in sections.indices
            val rawBlock = lightEngine.getLayerListener(LightLayer.BLOCK).getDataLayerData(SectionPos.of(chunkPos, y))
            val rawSky = lightEngine.getLayerListener(LightLayer.SKY).getDataLayerData(SectionPos.of(chunkPos, y))
            val blockLight = if (rawBlock != null && !rawBlock.isEmpty) rawBlock.copy() else null
            val skyLight = if (rawSky != null && !rawSky.isEmpty) rawSky.copy() else null
            if (inSection || blockLight != null || skyLight != null) {
                val section = if (inSection) sections[sectionCoord].copy() else null
                sectionData.add(SerializableChunkData.SectionData(y, section, blockLight, skyLight))
            }
            y++
        }
        return sectionData
    }

    private fun buildMergedBlockEntitiesByPos(): Map<BlockPos, CompoundTag> =
        BlockEntityObservations.forChunk(chunk.level.dimension(), chunkPos)

    private fun buildMergedBlockEntities(): List<CompoundTag> =
        buildMergedBlockEntitiesByPos().values.map { nbt ->
            nbt.apply {
                putBoolean("keepPacked", false)
                ItemCoordinateScrub.scrubUnlessKept(this)
            }
        }

    /**
     * Synthesize the `blending_data` key MC's BlendingDataFix would inject for an old-format
     * overworld chunk, so that fresh boundary chunks in SP re-blend against ours instead of
     * walling. The client never populates `chunk.blendingData` (server-only field), so passing
     * it through unchanged is always null and fails MC's [net.minecraft.world.level.chunk.storage.IOWorker.isOldChunk] on-disk gate.
     * Heights are left empty; MC fills them lazily on the first neighbor-generation call.
     * Gated on the dimension TYPE rather than the dimension ID so Bukkit/Paper/Multiverse
     * overworld-typed worlds (with custom IDs like `minecraft:worlds/foo/bar`) qualify too;
     * BlendingDataFix gates on ID because in its server-side context an overworld-typed
     * world always has the canonical ID, but on the client a Multiverse capture sees the
     * custom ID and would skip the fix entirely if we mirrored that gate verbatim.
     */
    private fun buildBlendingData(): BlendingData.Packed? =
        if (chunk.level.dimensionTypeRegistration().`is`(BuiltinDimensionTypes.OVERWORLD)) {
            BlendingData.Packed(chunk.minSectionY, chunk.maxSectionY + 1, Optional.empty())
        } else {
            null
        }

    /** Clones the chunk's heightmaps, keeping only the types the chunk's status persists. */
    private fun buildHeightmaps(): EnumMap<Heightmap.Types, LongArray> {
        val heightmaps = EnumMap<Heightmap.Types, LongArray>(Heightmap.Types::class.java)
        chunk.heightmaps.forEach { (key, value) ->
            if (chunk.persistedStatus.heightmapsAfter().contains(key)) {
                heightmaps[key] = value.rawData.clone()
            }
        }
        return heightmaps
    }

    private fun buildChunkLogRecord(): ChunkLogRecord {
        val level = chunk.level
        val mergedBlockEntities = buildMergedBlockEntitiesByPos().values
        return ChunkLogRecord(
            downloadID = CaptureController.downloadID,
            chunkX = chunkPos.x,
            chunkZ = chunkPos.z,
            dimension = level.dimension().location().toString(),
            savedAt = DateTimeFormatter.ISO_INSTANT.format(Instant.now()),
            blockEntityCount = mergedBlockEntities.size,
            populatedSectionCount = chunk.sections.count { !it.hasOnlyAir() },
            blockEntityTypes =
                mergedBlockEntities
                    .groupingBy { nbt -> nbt.getString("id").ifEmpty { "minecraft:unknown" } }
                    .eachCount(),
            biomeIDs = collectBiomeIDs(),
        )
    }

    private fun resolveCanonicalDimensionType(): String? =
        when (chunk.level.vanillaTypeOrNull()) {
            VanillaDimension.OVERWORLD -> "minecraft:overworld"
            VanillaDimension.NETHER -> "minecraft:the_nether"
            VanillaDimension.END -> "minecraft:the_end"
            null -> null
        }

    private fun collectBiomeIDs(): List<String> {
        val unique = LinkedHashSet<String>()
        for (section in chunk.sections) {
            section.biomes.count { holder, _ ->
                holder
                    .unwrapKey()
                    .map { it.location().toString() }
                    .orElse(null)
                    ?.let { unique += it }
            }
        }
        return unique.toList()
    }
}
