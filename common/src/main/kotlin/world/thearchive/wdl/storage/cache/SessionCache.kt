package world.thearchive.wdl.storage.cache

import it.unimi.dsi.fastutil.longs.LongArrayList
import it.unimi.dsi.fastutil.longs.LongCollection
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceKey
import net.minecraft.world.Container
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.animal.horse.AbstractChestedHorse
import net.minecraft.world.entity.animal.horse.AbstractHorse
import net.minecraft.world.entity.vehicle.ContainerEntity
import net.minecraft.world.inventory.PlayerEnderChestContainer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity
import net.minecraft.world.level.block.entity.BeehiveBlockEntity
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity
import net.minecraft.world.level.block.entity.JukeboxBlockEntity
import net.minecraft.world.level.block.entity.LecternBlockEntity
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.config
import world.thearchive.wdl.log
import world.thearchive.wdl.mc
import world.thearchive.wdl.mixin.WdlAbstractHorseAccessor
import world.thearchive.wdl.render.SpatialIndex
import world.thearchive.wdl.storage.ChunkStorable
import world.thearchive.wdl.storage.EntitiesStorable
import world.thearchive.wdl.storage.PlayerStorable
import world.thearchive.wdl.storage.StoragePipeline
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.time.TimeSource

/**
 * [SessionCache] that caches all currently loaded objects in the world that are needed for the world download.
 * It will be maintained until the user stops the capture process.
 * Then the data will be released into the storage data flow to be serialized in the storage thread.
 * This is needed because objects won't be saved to disk until they are unloaded from the world.
 */
internal object SessionCache {
    // Dimension-partitioned so a portal traversal cannot collide a new-dimension chunk
    // wrapper onto a stale-dimension wrapper at the same ChunkPos.
    // ClientPacketListener.handleRespawn replaces ClientLevel via Minecraft.setLevel
    // without invoking ClientChunkCache.drop / replaceWithPacketData / updateLoadDistance,
    // so neither Fabric (ClientChunkManagerMixin posts CHUNK_UNLOAD from those three
    // sites) nor NeoForge (ChunkEvent.Unload posted only from ClientChunkCache.drop)
    // fires per-chunk unload on dimension swap, and stale wrappers for the leaving
    // dimension would otherwise be GC'd without ever emitting. drainLeavingDimension
    // removes the dependence on that loader-side fact by explicitly emit+flush'ing the
    // leaving dimension's wrappers before mc.level swaps;
    // ClientPacketListenerMixin.onPreRespawn invokes it. The inner CHM matches a
    // single-map shape; computeIfAbsent on the outer map is atomic per key so the
    // helpers below are race-free.
    internal val chunks = ConcurrentHashMap<ResourceKey<Level>, ConcurrentHashMap<ChunkPos, ChunkStorable>>()
    internal val savedDimensionChunks = ConcurrentHashMap<ResourceKey<Level>, LongOpenHashSet>()

    // Tracks which dimensions CoverageScanner has already seeded this session,
    // so re-entering a dimension (cross-portal then back) doesn't re-read region
    // files or re-merge them into savedDimensionChunks. ConcurrentHashMap
    // Set.add is atomic and returns true on first insertion only, so the
    // guard is race-free between the storage-thread session-start seed and
    // any post-respawn seed dispatched onto StoragePipeline.launchOnIO. Cleared
    // in clear.
    internal val seededDimensions: ConcurrentHashMap.KeySetView<ResourceKey<Level>, Boolean> =
        ConcurrentHashMap.newKeySet()

    // Inner map is keyed by entity UUID so CachedEntity.cache can swap a
    // re-arriving entity's wrapper in O(1) via put-returns-prior.
    internal val entities =
        ConcurrentHashMap<ResourceKey<Level>, ConcurrentHashMap<ChunkPos, ConcurrentHashMap<UUID, CachedEntity>>>()

    internal fun chunksFor(dimension: ResourceKey<Level>): ConcurrentHashMap<ChunkPos, ChunkStorable> =
        chunks.computeIfAbsent(dimension) { ConcurrentHashMap() }

    internal fun entitiesFor(dimension: ResourceKey<Level>): ConcurrentHashMap<ChunkPos, ConcurrentHashMap<UUID, CachedEntity>> =
        entities.computeIfAbsent(dimension) { ConcurrentHashMap() }

    // Mirror of Events.onChunkUnload's emit+flush for every wrapper in the
    // leaving dimension, invoked from the ClientPacketListener.handleRespawn HEAD
    // hook before mc.level swaps. Each chunk's IO-thread writeToStorage still pulls
    // SessionCache.entities for its chunkPos (see ChunkStorable.writeToStorage);
    // the per-dimension entities bucket therefore stays in place until session stop,
    // which is the same lifetime it has today on a within-session
    // chunk-unload-then-reload.
    internal fun drainLeavingDimension(dimension: ResourceKey<Level>) {
        val perDimension = chunks[dimension] ?: return
        // Snapshot the values before iterating; flush() removes from the
        // underlying map and would otherwise CME the iterator.
        perDimension.values.toList().forEach { wrapper ->
            StoragePipeline.emit(wrapper)
            wrapper.flush()
        }
    }

    // Snapshot accessor for cross-thread consumers (e.g. the XaeroPlus
    // chunk-highlight overlay, which calls this from XaeroPlus's async draw
    // thread). The underlying LongOpenHashSet is mutated on the client thread
    // under a synchronized(set) lock every mutator must hold; we copy under
    // that lock so the returned list is a stable snapshot that can be
    // iterated without races. Public, not
    // internal: cross-module Java consumers (XaeroPlusBinding) need the bare
    // JVM method name; Kotlin internal would mangle it past those callers.
    fun savedChunksFor(dimension: ResourceKey<Level>): LongCollection {
        val set = savedDimensionChunks[dimension] ?: return LongArrayList()
        synchronized(set) {
            return LongArrayList(set)
        }
    }

    internal val players: ConcurrentHashMap.KeySetView<PlayerStorable, Boolean> = ConcurrentHashMap.newKeySet()

    // Mirror of the captured ender chest container. The live mc.player.enderChestInventory
    // does not survive ClientPlayNetworkHandler.handleRespawn (the new LocalPlayer's
    // PlayerEntity constructor initializes a fresh empty container), so cross-dimension captures
    // lose the items at the stop-time PlayerStorable write. PlayerStorable injects from
    // this mirror so the saved <uuid>.dat carries the contents regardless of which
    // dimension's LocalPlayer is the emit source. null = never captured this session.
    // Mostly render-thread (DataInjectionHandler.captureEnderChest from onScreenRemoved,
    // SessionCache.clear, and the reads in PlayerStorable.captureSnapshot,
    // LevelDataStorable constructor, CaptureController.seedMapIDsFromCapturedItems), but
    // PlayerEnderItemsRecovery seeds it from the IO drain thread at resume start (before
    // the world becomes interactive, so it cannot race a live open); @Volatile publishes
    // that single-reference write to the later render-thread reads.
    @Volatile
    internal var capturedEnderItems: PlayerEnderChestContainer? = null

    // Keyed on UUID, not Entity reference. Entity.equals/hashCode are
    // network-id-based (javap-verified at MC 1.21.4 mapping hash 814163857:
    // equals does instanceof + this.id == other.id, hashCode returns
    // this.id), and the server reassigns the network id on a cross-dimension
    // respawn (the leaving dimension's ClientLevel is replaced by
    // ClientPacketListener.handleRespawn, so the re-added entity arrives
    // with a fresh ClientboundAddEntityPacket id). Without UUID keying, a
    // container vehicle opened pre-dimension-switch would not id-match its
    // post-dimension-return Java object, fall outside this set, and the
    // unscanned walk would paint a red rim on a container the user had
    // already captured. UUID stays stable across the wire and across MC
    // restart. CHM newKeySet picks up client-thread mutations that race the
    // render-thread refreshRenderIndices rebuild.
    private val scannedEntityUuids: ConcurrentHashMap.KeySetView<UUID, Boolean> = ConcurrentHashMap.newKeySet()
    internal val loadedEntityUuids: ConcurrentHashMap.KeySetView<UUID, Boolean> = ConcurrentHashMap.newKeySet()

    // UUID -> saved entity NBT (containing the "Items" tag), populated by
    // EntityRecoveryScanner at drain start. Acts as the entity-side analog of
    // BlockEntityMigrationStorable: a live ContainerEntity arriving from the server
    // through ClientboundAddEntityPacket carries an empty inventory (the server
    // sends container contents only on open), so without this map a resumed
    // save's chest minecart / chest boat / hopper minecart would observe an
    // empty live entity, miss its prior-session items, and overwrite the disk's
    // captured Items NBT with empty when the chunk unloads. CachedEntity.cache
    // drains this map by UUID on observation; whatever does not match by session
    // end is dropped on clear() below.
    internal val pendingEntityRecovery = ConcurrentHashMap<UUID, CompoundTag>()

    // Render-thread only: written from MultiPlayerGameModeMixin's HEAD inject on
    // useItemOn / interact (the client-prediction path runs on the client thread),
    // read from DataInjectionHandler.onScreenRemoved (Fabric ScreenEvents fires on
    // the client thread). No fence needed.
    internal var lastInteractedBlockEntity: BlockEntity? = null
    internal var lastInteractedEntity: Entity? = null

    // Section-bucketed mirrors of the three renderable collections, queried by
    // Events.onDebugRenderStart through forEachInVolume. refreshRenderIndices
    // rebuilds them from the live collections under a 100 ms throttle (called
    // once per frame from the render path). Per-frame staleness ceiling is
    // therefore 100 ms; capture toggle clears all four indices in clear().
    internal val loadedEntitiesIndex: SpatialIndex<Entity> = SpatialIndex()
    internal val unscannedBlockEntitiesIndex: SpatialIndex<BlockPos> = SpatialIndex()
    internal val recoveredBlockEntitiesIndex: SpatialIndex<BlockPos> = SpatialIndex()
    internal val unscannedEntitiesIndex: SpatialIndex<CachedEntity> = SpatialIndex()
    private var renderIndicesLastRefresh: Instant? = null

    // Chunks whose BlockEntityMigrationStorable is queued or in-flight at
    // StoragePipeline. ChunkEvents.onChunkLoad adds before emitting the step,
    // BlockEntityMigrationStorable.store removes in a try-finally tail. The unscanned
    // render walk excludes positions in these chunks so a freshly-loaded chunk
    // does not paint red on its packet-chunk observations before migration
    // promotes the opened-in-prior-session positions to PRIOR_SESSION. Without
    // this gate, a player resuming a captured area sees a ~50 ms red-then-blue
    // flicker for every opened container on every chunk arrival. Dimension-partitioned
    // so the same ChunkPos under two dimensions cannot collide. CHM newKeySet
    // mirrors loadedEntityUuids for the same client-thread-vs-IO-thread race shape.
    internal val chunksPendingMigration: ConcurrentHashMap<ResourceKey<Level>, ConcurrentHashMap.KeySetView<ChunkPos, Boolean>> =
        ConcurrentHashMap()

    internal fun chunksPendingMigrationFor(dimension: ResourceKey<Level>): ConcurrentHashMap.KeySetView<ChunkPos, Boolean> =
        chunksPendingMigration.computeIfAbsent(dimension) { ConcurrentHashMap.newKeySet() }

    // Both writer (refreshRenderIndices) and reader (Events.onDebugRenderStart's
    // periodic log.info) run on the render thread, so no fence is needed.
    internal var lastRefreshDuration: Duration = Duration.ZERO
    private val RENDER_INDEX_REFRESH_INTERVAL: Duration = 100.milliseconds

    internal fun refreshRenderIndices() {
        val now = Clock.System.now()
        val last = renderIndicesLastRefresh
        if (last != null && (now - last) < RENDER_INDEX_REFRESH_INTERVAL) return
        renderIndicesLastRefresh = now
        val start = TimeSource.Monotonic.markNow()

        // Empty every bucket up front so a dimension swap between two
        // refreshes drops the prior dimension's outlines instead of carrying
        // them into the new dimension's view. SpatialIndex keys
        // by SectionPos.asLong(x shr 4, y shr 4, z shr 4) with no dimension
        // axis (see SpatialIndex.put), so any leftover entry from a
        // prior dimension would otherwise render at its world coords inside
        // the current dimension's frustum: e.g. Overworld observations near
        // origin painting "in the air" at small End coords. Each walk below
        // gates on currentDimension and only repopulates from sources owned
        // by it. mc.level is null briefly during ClientPacketListener
        // .handleRespawn; treating that window as "render nothing" leaves
        // the empty buckets in place until the next tick's refresh hits a
        // settled mc.level.
        unscannedBlockEntitiesIndex.clear()
        recoveredBlockEntitiesIndex.clear()
        unscannedEntitiesIndex.clear()
        loadedEntitiesIndex.clear()
        val currentDimension = mc.level?.dimension()
        if (currentDimension == null) {
            lastRefreshDuration = start.elapsedNow()
            return
        }

        // Rank-winner classifier per pos: PACKET_CHUNK paints unscanned-red
        // (untouched, packet-only), PRIOR_SESSION paints recovered-blue
        // (cross-session resume, not re-opened), OPENED_GUI paints no rim by
        // absence from both filters (any in-session open displaces the prior
        // rank-winner). The unscanned walk needs supportedBlockEntityIDs to
        // drop signs/banners/comparators riding the PACKET_CHUNK slot to the
        // save; the recovered walk does not because BlockEntityMigrationStorable
        // filters PRIOR_SESSION emit by isSupported at intake. Stream is
        // concurrent by construction so no CME defense is needed for the
        // cross-thread network-vs-render race the prior snapshot guarded.
        // The chunksPendingMigration filter suppresses red paint on chunks
        // whose BlockEntityMigrationStorable is still in-flight, so opened-in-
        // prior-session positions do not flash red before migration promotes
        // them to PRIOR_SESSION; the recovered walk does not need the same
        // filter because no PRIOR_SESSION observation exists at the pos until
        // migration finishes anyway.
        // Union the ender chest id into the unscanned filter only while its shared
        // inventory is uncaptured, and only in MP: in SP the live player holds the
        // authoritative ender chest and it always saves through saveWithoutId, so it
        // is effectively always captured and must paint no rim. Capturing any one
        // ender chest (or recovering on resume) sets capturedEnderItems, dropping the
        // id from the set so every observed ender chest clears at the next refresh.
        // Suppressed entirely when ender chest capture is opted out: there is then
        // nothing to scan, so the rim would be a standing nag for a download the
        // user has chosen not to take.
        val enderChestID = enderChestBlockEntityID
        val unscannedIDs =
            if (config.download.contents.enderChest && !mc.isLocalServer && capturedEnderItems == null && enderChestID != null) {
                supportedBlockEntityIDs + enderChestID
            } else {
                supportedBlockEntityIDs
            }
        BlockEntityObservations
            .snapshotByDimension()
            .filter { (dimension, _) -> dimension == currentDimension }
            .filter { (_, observation) -> observation.source == BlockEntitySource.PACKET_CHUNK }
            .filter { (_, observation) -> observation.nbt.getString("id") in unscannedIDs }
            .filterNot { (dimension, observation) -> isMigrationPending(dimension, observation.blockPos) }
            .forEach { (_, observation) -> unscannedBlockEntitiesIndex.put(observation.blockPos, observation.blockPos) }

        BlockEntityObservations
            .snapshotByDimension()
            .filter { (dimension, _) -> dimension == currentDimension }
            .filter { (_, observation) -> observation.source == BlockEntitySource.PRIOR_SESSION }
            .forEach { (_, observation) -> recoveredBlockEntitiesIndex.put(observation.blockPos, observation.blockPos) }

        val currentDimensionEntities = entities[currentDimension]
        if (currentDimensionEntities != null) {
            val cachedEntities =
                currentDimensionEntities.values
                    .asSequence()
                    .flatMap { it.values.asSequence() } // Sequence<CachedEntity>

            cachedEntities
                .filter { it.entity.isSupported }
                // Exclude recovered (cache-loaded) container entities: they are captured,
                // not missing, and render under recoveredContentsContainerColor instead of red.
                .filterNot { it.entity.uuid in scannedEntityUuids || it.entity.uuid in loadedEntityUuids }
                .forEach { unscannedEntitiesIndex.put(it.entity.blockPosition(), it) }

            // Container vehicles move between observations, so the bucket position
            // is resampled here rather than mirrored at markScanned. The UUID set
            // is the authoritative membership; the per-dimension entities CHM
            // provides the live Entity refs.
            cachedEntities
                .filter { it.entity.uuid in loadedEntityUuids }
                .forEach { loadedEntitiesIndex.put(it.entity.blockPosition(), it.entity) }
        }

        lastRefreshDuration = start.elapsedNow()
    }

    // Distinct BlockPos values whose OPENED_GUI observation has been recorded this
    // session, gating the SessionStatistics.containers counter increment so concurrent
    // observeOpenedGui calls from the network/render thread mixin entry points cannot
    // double-count the same pos. ConcurrentHashMap Set.add is atomic and returns true
    // only on first insertion. Cleared in clear().
    private val countedContainerPositions: ConcurrentHashMap.KeySetView<BlockPos, Boolean> = ConcurrentHashMap.newKeySet()

    // UUID-keyed rather than BlockPos-keyed because container entities move
    // between observations.
    private val countedContainerEntityUuids: ConcurrentHashMap.KeySetView<UUID, Boolean> = ConcurrentHashMap.newKeySet()

    // map id's of maps that we've seen during the capture. Written on the client
    // thread (Events.onMapStateGet) and read on the IO drain thread (MapDataStorable),
    // so it must be concurrent.
    internal val mapIDs: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    internal val BlockEntity.isSupported get() =
        this is BaseContainerBlockEntity ||
            this is LecternBlockEntity ||
            this is ChiseledBookShelfBlockEntity ||
            this is BeehiveBlockEntity ||
            this is JukeboxBlockEntity
    internal val Entity.isSupported get() =
        this is ContainerEntity || (this is AbstractChestedHorse && hasChest())

    // NBT-id parallel of BlockEntity.isSupported for the render-walk filter, which
    // reads from BlockEntityObservations and so cannot type-check a live ref. Mirrors the
    // concrete BlockEntityType instances whose Java class extends one of the five
    // base classes the live-ref predicate names; any new entry there must gain a
    // matching reference here, or the unscanned-red rim stops painting for it.
    // Lazy so BuiltInRegistries.BLOCK_ENTITY_TYPE is bootstrapped at first read,
    // not at SessionCache class-init.
    internal val supportedBlockEntityIDs: Set<String> by lazy {
        sequenceOf(
            BlockEntityType.CHEST,
            BlockEntityType.TRAPPED_CHEST,
            BlockEntityType.BARREL,
            BlockEntityType.HOPPER,
            BlockEntityType.DISPENSER,
            BlockEntityType.DROPPER,
            BlockEntityType.SHULKER_BOX,
            BlockEntityType.FURNACE,
            BlockEntityType.BLAST_FURNACE,
            BlockEntityType.SMOKER,
            BlockEntityType.BREWING_STAND,
            BlockEntityType.CRAFTER,
            BlockEntityType.LECTERN,
            BlockEntityType.CHISELED_BOOKSHELF,
            BlockEntityType.BEEHIVE,
            BlockEntityType.JUKEBOX,
        ).mapNotNullTo(HashSet()) { type ->
            BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type)?.toString()
        }
    }

    // The ender chest is deliberately absent from supportedBlockEntityIDs: its
    // contents are one shared per-player PlayerEnderChestContainer (captured on a
    // live open or seeded on resume, tracked by the global capturedEnderItems
    // flag), not per-position observation state, and EnderChestBlockEntity carries
    // no container interface so isSupported never matches it. Do NOT fold this id
    // into supportedBlockEntityIDs to make the rim paint: that ranks each position
    // by its own observation source, so opening one ender chest would clear only
    // that position and strand every other ender chest red even though one shared
    // inventory already covers them. refreshRenderIndices instead unions this id in
    // only while capturedEnderItems is null, so the whole set clears at once.
    private val enderChestBlockEntityID: String? by lazy {
        BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(BlockEntityType.ENDER_CHEST)?.toString()
    }

    internal fun entitiesStorableFor(
        chunkPos: ChunkPos,
        world: Level,
    ) = entities[world.dimension()]?.get(chunkPos)?.let { byUuid ->
        // Snapshot the values to guard the isEmpty()/forEach in
        // EntitiesStorable against the live map flipping empty between
        // lookup and write. Container entity inventory leakage across
        // sessions is handled by clearing mutations on the live Entity in
        // clear() below (MP only), not by filtering here, because skipping
        // the wrapper would drop the entity's position/identity entirely
        // from the save and not just the contents.
        EntitiesStorable(chunkPos, byUuid.values.toList(), world)
    }

    internal fun clear() {
        chunks.clear()
        savedDimensionChunks.clear()
        seededDimensions.clear()
        // Revert cross-session item-leak surface on live container vehicles BEFORE
        // emptying both the entities CHM and the UUID sets that index them: in MP,
        // DataInjectionHandler routes container vehicles through
        // Container.copyFromScreenSlots, which writes captured items directly to
        // the live Entity owned by MC's ClientLevel, and that Java object
        // survives this clear when neither a chunk-unload nor a disconnect-reload
        // fires between captures. Without this revert, the
        // follow-up capture's CachedEntity.cache would observe a polluted live
        // entity and write the prior session's items to the new session's save
        // (the entity-side analog of the chest block-entity leak handled in
        // ChunkStorable.buildMergedBlockEntitiesByPos). Restricted to MP because
        // SP's integrated server is the source of truth for entity inventories;
        // clearing there would delete real game data. Iteration walks the
        // entities CHM and filters by UUID-set membership: that map is the
        // canonical source of CachedEntity wrappers per session, and the UUID
        // sets are membership-only.
        if (!mc.isLocalServer) {
            entities.values
                .asSequence()
                .flatMap { it.values.asSequence() }
                .flatMap { it.values.asSequence() }
                .map { it.entity }
                .filter { it.uuid in scannedEntityUuids || it.uuid in loadedEntityUuids }
                .forEach { entity ->
                    when (entity) {
                        is ContainerEntity -> entity.clearContent()

                        // Saddleable mounts carry the saddle (and a chested mount its
                        // chest) in AbstractHorse.inventory, not through ContainerEntity.
                        // Clear the whole inventory so the next session re-derives from
                        // synced state, not a stale mirror: emptying slots 1+ stops the
                        // chest leak, and emptying slot 0 lets the saddle re-derive from
                        // the synced isSaddled() flag in toNbt rather than persisting a
                        // prior session's custom saddle. The whole saddleable family is
                        // covered, since a plain mount's mirror can go stale the same way
                        // (a server-side unsaddle the client never re-observed).
                        is AbstractHorse -> (entity as WdlAbstractHorseAccessor).inventory.clearContent()
                    }
                }
        }
        entities.clear()
        players.clear()
        // Cross-session isolation: UUIDs are stable across reconnect and MC
        // restart, so a stale entry from the prior capture would still
        // filter a freshly-arrived live entity out of the unscanned walk
        // and the user would see a captured-this-session signal on a
        // container they have not opened yet. Saved data is unaffected.
        scannedEntityUuids.clear()
        loadedEntityUuids.clear()
        BlockEntityObservations.clear()
        // Empty all four indices so the render path cannot draw stale outlines
        // until refreshRenderIndices repopulates them at its next 100 ms tick.
        // Then trim each backing fastutil table so the peak bucket-array size
        // from a tall-world session does not stay resident across the next
        // session's smaller footprint; the next put grows the table back up on
        // demand.
        loadedEntitiesIndex.clear()
        unscannedBlockEntitiesIndex.clear()
        recoveredBlockEntitiesIndex.clear()
        unscannedEntitiesIndex.clear()
        loadedEntitiesIndex.trim()
        unscannedBlockEntitiesIndex.trim()
        recoveredBlockEntitiesIndex.trim()
        unscannedEntitiesIndex.trim()
        // Dead-drain backstop. The within-session try-finally on
        // BlockEntityMigrationStorable.store covers normal flow and IO failure, but a
        // Throwable from DrainState.process that escapes to runDrain's outer catch
        // closes the channel and leaves queued migrations to never run. Without
        // this clear, the next session would inherit the stuck entries and never
        // paint red in those chunks.
        chunksPendingMigration.clear()
        pendingEntityRecovery.clear()
        mapIDs.clear()
        countedContainerPositions.clear()
        countedContainerEntityUuids.clear()

        capturedEnderItems = null
        resetEnderChestIfNeeded()
        lastInteractedBlockEntity = null
        lastInteractedEntity = null
        log.info("Cleared cache between downloads")
    }

    private fun isMigrationPending(
        dimension: ResourceKey<Level>,
        blockPos: BlockPos,
    ): Boolean = ChunkPos(blockPos) in (chunksPendingMigration[dimension] ?: emptySet<ChunkPos>())

    // Clears the live player's ender chest between captures so its contents are not
    // carried into the next capture and saved by accident. This writes mc.player state,
    // so it must run on the render/client thread; clear() is already called from there.
    private fun resetEnderChestIfNeeded() {
        if (!mc.isLocalServer) {
            mc.player?.enderChestInventory = PlayerEnderChestContainer()
        }
    }

    internal fun BlockEntity.observeOpenedGui(countAsContainer: Boolean = true) {
        val level = level ?: return
        val nbt = saveWithFullMetadata(level.registryAccess())
        BlockEntityObservations.observe(level.dimension(), blockPos, BlockEntitySource.OPENED_GUI, System.nanoTime(), nbt)
        (this as? Container)?.recordMapIDsInto(mapIDs)
        // countAsContainer=false still consumes the slot so a later sighting
        // of the same pos can't double-count what an earlier caller
        // intentionally left uncounted.
        val firstSighting = countedContainerPositions.add(blockPos)
        if (countAsContainer && firstSighting) {
            SessionStatistics.containers.incrementAndGet()
        }
        SessionStatistics.dimensions.add(level.dimension().location().path)
        if (config.debug.logSavedContainers) {
            log.info("Saved block entity: ${BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type)?.path}")
        }
    }

    internal fun Entity.markScanned(fromCache: Boolean = false) {
        if (fromCache) {
            // Promote to the recovered set; drop any prior scanned mark so
            // the two sets stay mutually exclusive at the UUID. Called from
            // CachedEntity.cache() in the cross-session resume branch.
            scannedEntityUuids.remove(uuid)
            loadedEntityUuids.add(uuid)
            if (config.debug.logSavedContainers) {
                log.info("Recovered container entity: ${BuiltInRegistries.ENTITY_TYPE.getKey(type).path} $uuid")
            }
        } else {
            // !fromCache promotes/inserts into scanned. If the UUID was
            // previously recovered, drop it from loaded so the outline
            // flips cleanly (recovered blue-violet -> scanned no-outline).
            loadedEntityUuids.remove(uuid)
            scannedEntityUuids.add(uuid)
        }
        // Plain saddleable mounts (the horse-screen branch) and a mob clicked
        // after a recent container interaction both reach markScanned without
        // being containers; the isSupported gate keeps them out of the count.
        if (isSupported && countedContainerEntityUuids.add(uuid)) {
            SessionStatistics.containers.incrementAndGet()
        }
    }
}
