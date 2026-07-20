package world.thearchive.wdl.adapter;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.LecternMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import world.thearchive.wdl.Wdl;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.CaptureController;
import world.thearchive.wdl.core.CaptureCounts;
import world.thearchive.wdl.core.CaptureOrder;
import world.thearchive.wdl.core.CapturedContainers;
import world.thearchive.wdl.core.ChatCopy;
import world.thearchive.wdl.core.ContainerAssociation;
import world.thearchive.wdl.core.CoveredChunkIndex;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.FlushPolicy;
import world.thearchive.wdl.core.GameRuleResolution;
import world.thearchive.wdl.core.MapManifest;
import world.thearchive.wdl.core.OutlineClass;
import world.thearchive.wdl.core.OutlineClassifier;
import world.thearchive.wdl.core.RecaptureMode;
import world.thearchive.wdl.core.RecapturePolicy;
import world.thearchive.wdl.core.RecoveredCoverage;
import world.thearchive.wdl.core.RegionChunkScan;
import world.thearchive.wdl.core.SaveFailureComposer;
import world.thearchive.wdl.core.SaveFailureReason;
import world.thearchive.wdl.core.SaveProgress;
import world.thearchive.wdl.core.SaveStage;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;
import world.thearchive.wdl.core.ToastCopy;
import world.thearchive.wdl.core.VoidChunkPolicy;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.core.export.FinalizeOutputs;
import world.thearchive.wdl.core.report.DimensionChunks;
import world.thearchive.wdl.core.report.DownloadCounts;
import world.thearchive.wdl.core.report.DownloadCountsBuilder;
import world.thearchive.wdl.core.report.DownloadIdentity;
import world.thearchive.wdl.core.report.DownloadReportStore;
import world.thearchive.wdl.core.report.ReportEnvironment;
import world.thearchive.wdl.core.report.WorldIconWriter;
import world.thearchive.wdl.platform.PlatformBridge;

/**
 * The live, MC-typed capture session behind the MC-free {@link CaptureController.Session} seam.
 *
 * <p>Bound to one {@link ClientLevel}. Each tick (client main thread) it snapshots each loaded chunk of
 * that level once, by walking the render-distance square around the player and reading the client chunk
 * cache directly (no packet Mixin). It does <b>not</b> gate on {@code isLightCorrect()}: that flag is a
 * server-only concept the client never sets, so the codec captures no light and reports
 * {@code lightCorrect=false}, leaving vanilla to recompute lighting on first open. The whole per-chunk
 * snapshot runs here on the main thread.
 *
 * <p>Captured chunk tags do not accumulate to the end: each tick the flush pump streams every tag that has
 * moved out of the keep-hot window around the player to a background {@link AsyncSaveWriter} and drops it
 * from memory, so the in-memory buffer stays bounded by a hot square no matter how far the capture roams.
 * Only fully-encoded immutable tags cross to the writer thread. {@code finish()} drains the remaining
 * buffer, snapshots and encodes the live entities, writes level.dat, and reports the saved world when the
 * background drain completes; none of it on the render thread.
 */
public final class LiveCaptureSession implements CaptureController.Session {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Sentinel for {@link #openContainerId} when no container menu is currently open. */
    private static final int NO_MENU = -1;

    // How many chunks past the render-distance capture square to keep buffered before flushing to disk.
    // Containers are opened far inside render distance, so any non-negative margin keeps merge-before-flush
    // correct; +2 just keeps a small band past the capture square so a chunk is not flushed the instant it
    // leaves it. The buffer is therefore bounded by the (renderDistance + this) square around the player,
    // independent of how far the capture roams.
    private static final int KEEP_HOT_MARGIN = 2;

    // Re-capture: the immediate edit zone is the (2*radius+1) square around the player, re-encoded
    // unconditionally so the player's own nearby edits (including block-entity-data edits like sign text,
    // which never flip a chunk's unsaved flag) stay current. Radius 1 is the 3x3 surroundings.
    private static final int EDIT_ZONE_RADIUS = 1;
    // The edit zone runs on a coarse cadence (once per second) rather than every tick: a per-encode cost
    // measurement showed an every-tick 3x3 is a continuous main-thread cost out of step with the "few-second
    // latency is immaterial" premise, so the immediate-area freshness guarantee is instead carried by a
    // save-time re-capture burst, and this cadence only lowers in-session latency for the player's vicinity.
    private static final int EDIT_ZONE_PERIOD_TICKS = 20;
    // Stats refresh cadence: re-request the async stats counter every 3 min so finish reads a
    // near-live copy. Low-stakes value: stats are lifetime-cumulative, so a few minutes' staleness is a
    // rounding error against an hours-plus counter. 3600 ticks = 3 min at 20 tps.
    private static final int STATS_REFRESH_PERIOD_TICKS = 3600;
    private static final int TICKS_PER_SECOND = 20;

    /** The wdl-private subfolder under the save root (mirrors the download report's location). */
    private static final String WDL_SUBFOLDER = "wdl";

    private final VersionAdapter adapter;
    private final PlatformBridge bridge;
    private final BobbyChunkFilter bobbyFilter;
    private final WdlConfig config;
    // The game-thread completion poke (CaptureController.tick), run when the background save completes so the
    // SAVING to IDLE transition lands even while a replay's paused timer has suspended the game tick.
    private final Runnable saveCompletePoke;
    private final SavedChunkIndex overlayIndex;
    // The covered half of the two-tone overlay: the chunks the recording path brought within entity send range,
    // fed a disc at a time from captureTick. The per-crossing disc feed stays unconditional like the saved
    // record-site; only the resume prior-coverage seed is gated on overlayActive.
    private final CoveredChunkIndex coveredIndex;
    // The live send-range estimator (owned by the controller): sizes each coverage disc and gates the cold-start
    // read. One per-dimension running max over the three sampler-gated feeds (arrivals, removals, and the seed
    // sweep in captureTick), clamped to the live render distance at read; the per-center caps recorded with the
    // trail keep the retroactive paint honest when the max grows.
    private final SendRangeEstimator sendRange;
    // The last chunk center a coverage disc was recorded around, so the disc is re-added only when the player
    // crosses into a new chunk rather than every tick. Null at construction and after a dimension rebind, so the
    // first tick in a dimension seeds its disc under the correct live-id partition.
    private @Nullable ChunkPos lastCoveredCenter;
    // The radius the covered trail was last laid at this dimension, re-read every tick so a changed radius (the
    // running max growing on a new sample, or the render-distance clamp dropping) triggers one recompute over
    // the whole trail rather than leaving the earlier path covered at the stale radius. Reset to 0 with
    // lastCoveredCenter on a dimension rebind, since the covered set is per dimension.
    private int lastCoveredRadius;
    // The previous tick's player position, the displacement baseline the sampler's speed gate reads at gate-arm.
    // Invalid at construction and after a dimension rebind, so the first guarded tick (and the first after a
    // cross-dimension jump) arms with displacement 0 instead of a spurious fast tick.
    private double lastTickPlayerX;
    private double lastTickPlayerZ;
    private boolean tickBaselineValid;
    // The overlay's resume prior-coverage seed reads region headers off disk only when a map overlay mod
    // (XaeroPlus or JourneyMap) will consume them; the per-chunk record-site add stays unconditional. Seeded
    // once per live dimension id.
    private final boolean overlayActive;
    private final Set<String> overlaySeededDimensions = new HashSet<>();
    // What this download targets: a fresh folder (NEW) or an existing wdl-managed one to add to (RESUME). On a
    // RESUME that does not re-open the ender chest, its prior contents carry forward from the prior level.dat.
    private final DownloadTarget target;
    // The ClientLevel currently being captured. Non-final: the session follows the player across a portal,
    // rebinding to the new dimension's level, so this advances with targetDimension and allCaptured.
    private ClientLevel level;
    // The vanilla single-player dimension this capture is laid out under, chosen by the captured
    // dimension's TYPE so non-standard server level keys (e.g. Multiverse's minecraft:worlds/2b2t/2b2t_1)
    // still write to the vanilla ./region / DIM-1 / DIM1 folders, not a nested dimensions/ns/path one.
    // Non-final: rebound on a dimension change to lay the new dimension out under its own folder.
    private ResourceKey<Level> targetDimension;
    // Connection-global (ClientLevel takes it from the packet listener, shared across a respawn's new level),
    // so it stays final and correct across a dimension rebind.
    private final RegistryAccess registries;

    /**
     * The bounded keep-hot working buffer: captured chunk snapshots not yet flushed to disk, keyed by position
     * (insertion order preserved). A chunk leaves here once it is farther than the keep-hot radius from the
     * player and is streamed to the writer (which runs the heavy encode), so this never grows with the area
     * roamed. It holds snapshots, not encoded tags, because the serialize is deferred to the writer thread.
     */
    private final Map<ChunkPos, ChunkSnapshotSource> captured = new LinkedHashMap<>();

    /**
     * Captured chunk positions per dimension (as {@link ChunkPos#toLong()}), retained for the whole session: the
     * position space is dimension-local (the overworld and the nether share positions), so following the player
     * across a portal must not let one dimension's captures dedup the other's. {@link #allCaptured} references the
     * current dimension's set; this map backs the per-dimension chunk count at finish.
     */
    private final Map<ResourceKey<Level>, LongOpenHashSet> capturedByDimension = new LinkedHashMap<>();

    /**
     * The current dimension's captured-position set (a reference into {@link #capturedByDimension}, swapped on a
     * dimension rebind): it dedups re-captures, backs the entity-chunk {@code ∩} terrain-chunk privacy gate, and
     * survives a flush-and-drop of the chunk tag. Positions are tiny, so this stays small even when the chunk tags
     * themselves must stream to disk.
     */
    private LongOpenHashSet allCaptured;

    /**
     * Positions a block-STATE change marked unsaved since the last re-encode, pushed here by the
     * {@link LevelChunk.UnsavedListener} installed at first capture (change-driven, low-latency rung). A
     * bounded slice is drained and re-encoded each tick. Nulled at {@link #finish()} teardown so the
     * listeners still attached to loaded chunks become no-ops and stop pinning the finished session's set.
     */
    private @Nullable LongOpenHashSet dirty = new LongOpenHashSet();

    /**
     * The always-on round-robin floor's work queue over the hot buffer: refilled from {@link #captured}'s
     * keys when drained, so every hot chunk is re-encoded within the configured period. It is the only rung
     * that catches block-entity-data edits (sign/lectern/banner text), which never mark a chunk unsaved.
     */
    private final ArrayDeque<ChunkPos> floorQueue = new ArrayDeque<>();

    /** Positions first-captured on the current tick, so the edit zone does not redundantly re-encode them. */
    private final LongOpenHashSet capturedThisTick = new LongOpenHashSet();

    /** Client ticks elapsed while capturing, driving the edit zone's coarse cadence. */
    private long captureTicks;

    /**
     * The wall-clock deadline ({@link System#nanoTime}) for this tick's chunk capture and entity encode:
     * one shared per-tick time budget drained new-capture-first, then the re-capture floor slice,
     * then the entity encode, so loading a fresh render-distance square or flying fast spills across ticks
     * instead of stuttering one frame. The chunk passes only capture (snapshot) on this thread; the
     * heavy serialize runs on the writer. {@link Long#MAX_VALUE} means unbounded, the state between ticks and at
     * finish (the finish drain must capture every chunk and encode every entity still loaded). The field keeps
     * its name for the unchanged {@code encodeBudgetMillis} config key.
     */
    private long encodeDeadlineNanos = Long.MAX_VALUE;

    /** Cached nearest-first capture offsets, rebuilt only when the render distance changes (a per-tick array). */
    private int @Nullable [] ringOffsetsCache;
    private int ringOffsetsRadius = -1;

    /** The MC-free guard deciding which block a freshly-opened container menu binds to. */
    private final ContainerAssociation association = new ContainerAssociation();

    /** The open menu's change gate: the per-tick stash re-serializes only when this reports a change. */
    private final MenuChangeTracker stashChangeTracker = new MenuChangeTracker();

    /**
     * Captured container {@code "Items"} holders keyed by block pos; last-seen-while-open wins. Each is
     * merged into its chunk's tag (and dropped) just before that chunk is flushed, by {@link
     * ContainerMerge#mergeChunkStash}.
     */
    private final Map<BlockPos, StashHolder> containerStash = new LinkedHashMap<>();

    /**
     * Captured lectern {@code "Book"}/{@code "Page"} holders keyed by block pos; last-seen-while-open wins.
     * The lectern axis beside {@link #containerStash}: a book reaches the client only through the open lectern
     * menu's slot 0, so it is lifted there and merged into its chunk's already-captured lectern block entity
     * (and dropped) just before that chunk is flushed, by {@link ContainerMerge#mergeLecternChunkStash}.
     */
    private final Map<BlockPos, StashHolder> lecternStash = new LinkedHashMap<>();

    /**
     * The captured ender-chest {@code "Items"} holder, last-seen-while-open wins. Unlike the block-keyed
     * stashes the ender chest is the player's single global inventory, so one field suffices; it is merged
     * into the captured player tag's {@code "EnderItems"} at {@link #finish()}, not into a chunk block
     * entity (the ender chest reaches the client only through its open menu, as with the lectern).
     */
    private @Nullable CompoundTag enderChestStash;

    /**
     * Captured container-vehicle {@code "Items"} holders keyed by entity {@link UUID}; last-seen-while-open
     * wins. The entity sibling of {@link #containerStash}: a chest minecart, hopper minecart, chest boat, or
     * chest raft reaches the client only through its open menu, so it is lifted there and merged into its
     * entity's tag in the {@code entities/} region when that entity's chunk flushes (by {@link
     * EntityContainerMerge#mergeEntityStash}, incidentally again at {@link #finish()}), not into a chunk block
     * entity.
     */
    private final Map<UUID, CompoundTag> entityContainerStash = new LinkedHashMap<>();

    /**
     * The standing captured-set the unsaved-container outline reads: which loaded containers had
     * their rich contents captured this session, so their rim clears. Populated at the stash content-gate the
     * {@code stash*} family puts at and, for a placed content-bearing container, the instant the interaction
     * recognizer records it, optimistically before the flush confirms it, the way the open-time stash marks
     * a chest on open and {@link #onBookshelfSlotCaptured} marks a bookshelf slot. So membership tracks
     * contents-stashed-for-save, not the live stash (which drains mid-session and would otherwise re-show a
     * flushed container's rim). Near-append-only: the sole removal is a lectern whose book is taken back, which
     * un-stashes its content and so must un-mark it. Block containers, double-chest halves, and placed containers
     * enter by block pos key, held per dimension and swapped on a portal like {@link #allCaptured} so a position
     * in one dimension never dedups another's; borne containers enter by globally-unique entity UUID, staying
     * session-wide, and every ender chest is derived from {@link #enderChestStash} (one shared capture).
     * Main-thread only, like the rest of capture; the cross-seam view contract is {@link CapturedContainers}.
     */
    private final Map<ResourceKey<Level>, LongOpenHashSet> capturedBlockKeysByDimension = new LinkedHashMap<>();
    private LongOpenHashSet capturedBlockKeys;
    // The block-entity registry id recorded per captured pos, the one id both staleness gates compare against:
    // each compares it against a like-for-like id to catch a same-position block replacement. Gate 1 rides
    // a copy on the drained holder (wdl_block_entity_id) for the writer thread; Gate 2 reads this map through
    // the outline.
    // Held per dimension and swapped on a portal like capturedBlockKeys so one dimension's pos never shadows
    // another's, last-recorded-wins on re-open.
    private final Map<ResourceKey<Level>, Long2ObjectMap<String>> capturedBlockTypesByDimension = new LinkedHashMap<>();
    private Long2ObjectMap<String> capturedBlockTypes;
    // The chiseled-bookshelf captured-slot masks the outline reads (per pos, bit n = slot n): a bookshelf is
    // captured one slot at a time, so a whole-block flag in capturedBlockKeys cannot express it. Held per
    // dimension and swapped on a portal like capturedBlockKeys, OR-updated when the interaction recognizer
    // records a book insert.
    private final Map<ResourceKey<Level>, Long2IntOpenHashMap> bookshelfSlotsByDimension = new LinkedHashMap<>();
    private Long2IntOpenHashMap bookshelfSlots;
    private final Set<UUID> capturedEntityIds = new HashSet<>();

    /**
     * The resume recovered-coverage scan: on a resumed download the writer thread feeds it each
     * prior on-disk chunk it carries forward, and it publishes the positions captured in a prior session for
     * the outline to mark recovered. Wired to the writer in {@link #ensureWriter}; empty on a fresh download.
     */
    private final RecoveredScan recoveredScan = new RecoveredScan();

    // Which chunks have had a recovered-coverage scan requested this dimension, so each on-disk prior is read
    // once; cleared on a portal so the new dimension re-scans its own chunks (coverage is per dimension).
    private final LongOpenHashSet recoveryScanned = new LongOpenHashSet();

    /**
     * The per-tick entity accumulation buffer of already-serialized entity tags, keyed by UUID and drained by
     * flush-eligibility alongside the terrain so it stays bounded as the player roams. Fed by two sources: the
     * packet path ({@link #promotePacketEntities}, reconstructing every non-player entity held independent of
     * unload) and the prime poll ({@link #captureLoadedEntities}, back-filling entities already loaded when the
     * download started). Touched only on the main thread.
     */
    private final EntityBuffer entityBuffer = new EntityBuffer();

    /**
     * The inbound entity packet accumulator, or null when entity capture is off. Every non-player entity that
     * streams in or reloads after the download starts is captured from this, held independent of unload (the
     * prime poll {@link #captureLoadedEntities} back-fills those already loaded before it): the per-loader
     * inbound tee feeds it the spawn, synced-data, equipment, passenger, leash, and movement
     * packets, and the main thread reconstructs and writes each entity as its chunk leaves the keep-hot window.
     * Published as the connection-scoped active capture so the tee, which has no session reference, can reach it.
     */
    private final @Nullable EntityPacketCapture packetCapture;

    /**
     * The interaction-prediction recognizer, published like {@link #packetCapture} so the per-loader use-block
     * hook can reach it. Created only when {@code captureContainers} is on (otherwise the hook no-ops); its
     * recording is coupled to {@code recaptureChunks}, since the reconcile gate can confirm a candidate only
     * against a re-captured snapshot. Null when interaction capture is off.
     */
    private final @Nullable InteractionCapture interactionCapture;

    /**
     * Remembers the block or entity the local player just right-clicked, published like {@link #interactionCapture}
     * so the per-loader use hooks can reach it, so the open-container bind seeds from the clicked target rather than
     * the crosshair, which keeps drifting until the menu freezes the camera. Created only when container capture is
     * on (the bind path's own flag); null otherwise.
     */
    private final @Nullable OpenClickTracker openClickTracker;

    /** Recognize-and-lift for an open container menu: decide what the menu is and lift its slots into a holder. */
    private final ContainerCapture containerCapture;

    /** Which path buffered an entity, so its write or flush-drop is tallied to the right counter at submit. */
    private enum EntitySource {
        RECONSTRUCTED, PRIMED
    }

    /**
     * The capture source of each entity buffered but not yet submitted, so the write tally is taken at successful
     * submit, not at buffer time where a later flush throw or null envelope would over-report it.
     * Keyed by the buffer's UUID; an entry is recorded when an entity is buffered and consumed when its chunk
     * flushes, either to disk (counted written) or to a flush drop. Main-thread only, like the rest of capture.
     */
    private final Map<UUID, EntitySource> bufferedEntitySources = new HashMap<>();

    /** Reconstructed root entities written this session, tallied at successful submit. */
    private int packetEntitiesWritten;

    /** Primed root entities (loaded before their AddEntity) written this session, tallied at successful submit. */
    private int primedEntitiesWritten;

    /** Held entities dropped at finish because their chunk's terrain was never captured, for the diagnostic. */
    private int droppedUncaptured;

    /** Reconstructed entities saved nested in a vehicle (not a written root), for the finish reconciliation. */
    private int nestedPassengers;

    /** Reconstructed entities dropped because the typed entity could not be created. */
    private int createDrops;

    /** Reconstructed entities dropped because their encode threw or the sink dropped them. */
    private int reconstructEncodeDrops;

    /** Reconstructed entities lost when their whole entity-chunk threw or nulled out during flush. */
    private int reconstructFlushDrops;

    /**
     * Primed entities dropped because their encode threw or the sink omitted them. An unresolvable leash never
     * throws here (the sink strips it and saves the mob unleashed), so an omission means shouldBeSaved
     * returned false (a live passenger saved nested under its vehicle, a removed entity, or a player-only
     * vehicle vanilla persists through the player) or save() returned false (a non-serializable type: a leash
     * knot, a bobber). Counted so the drop is visible; not part of the packet reconciliation residual (a
     * primed entity has no spawn packet).
     */
    private int primeEncodeDrops;

    /** Primed entities lost when their whole entity-chunk threw or nulled out during flush; counted, not residual. */
    private int primeFlushDrops;

    /**
     * The container-vehicle holders already scrubbed and map-remapped, by identity, so each is prepared exactly
     * once before it merges: a re-opened vehicle's fresh holder is a new object and is prepared
     * again, an old discarded holder stays harmlessly.
     */
    private final Set<CompoundTag> preparedEntityContainers = Collections.newSetFromMap(new IdentityHashMap<>());

    /** The UUID of the container vehicle the live menu is bound to, set once at bind time; read by the stash. */
    private @Nullable UUID boundEntityUuid;

    /**
     * The finish-snapshot of the local player, assembled on the main thread in {@link #finish()} and read
     * by the writer thread when the finalizer writes level.dat. Volatile because it crosses that boundary;
     * the writer's queue already establishes the happens-before, the keyword documents it. Stays null on a
     * disconnect-flush or when the assembly fails soft, and the level.dat write degrades to the
     * openable void-world output.
     */
    private volatile @Nullable CapturedPlayer capturedPlayer;
    private volatile @Nullable CapturedProgress capturedProgress;

    /**
     * The on-sight map archive: the live remap table (the persisted manifest, the session-to-archive
     * resolution, and the streaming gate) that resolves each filled map as it is seen and streams its data
     * through {@link #streamMapData} at first image, so a map in a container whose chunk flushes mid-roam is
     * captured before the holder drains rather than lost at finish. Created in {@link #ensureWriter} (where
     * the save path, hence the manifest, is known) on the main thread before the writer thread starts, so the
     * writer-thread finalizer sees the reference; the finalizer reads only its idcounts floor, the map files
     * having streamed during capture. Stays null only if the world never opened for writing.
     */
    private @Nullable MapArchive mapArchive;

    /** The wdl-private map-id manifest file ({@code <save>/wdl/map-ids}); resolved in {@link #ensureWriter}. */
    private @Nullable Path mapIdsFile;

    /** The save's level.dat ({@code <save>/level.dat}); read on a resume to carry the ender chest forward. */
    private @Nullable Path levelDatFile;

    /** containerId of the menu currently tracked, or {@link #NO_MENU} when none is open. */
    private int openContainerId = NO_MENU;

    /** The background writer draining captured tags to disk; opened lazily on the first chunk to flush. */
    private @Nullable AsyncSaveWriter writer;

    // The per-dimension save paths, resolved with the writer in ensureWriter and read by the overlay resume seed
    // to find each dimension's region folder. Null until the writer opens.
    private @Nullable WorldPaths worldPaths;

    /**
     * The live finalization phase and fraction for the HUD bar, set on the writer thread as the save drains
     * its phases (chunks, then the export zip; the map files stream during capture) and read each frame on
     * the main thread.
     */
    private final SaveProgress progress = new SaveProgress();

    /** The error from a failed attempt to open the world for writing; reported at {@link #finish()}. */
    private @Nullable Throwable startError;

    /** Whether the save outcome has been reported to the player (covers the nothing-captured/failure paths). */
    private boolean reported;

    /** The save-directory name (the target's folder, verbatim), used to open the world and report the save. */
    private String saveName;

    /** How many stashed containers were merged into their captured chunk tags (for the saved-world message). */
    private int mergedContainers;

    /** How many stashed lectern books were merged into their captured chunk tags (for the saved-world message). */
    private int mergedLecterns;

    /** How many stashed container vehicles were merged into their captured entity tags (for the saved message). */
    private int mergedEntityContainers;

    /** Captured maps whose write failed (writer thread); a non-zero tally makes the finish partial, not clean. */
    private int mapsFailed;

    /** Block-container merges lost to a throw (writer thread); folds into the partial-finish predicate. */
    private int blockContainersFailed;

    /** Container-vehicle merges lost to a throw (main thread); folds into the partial-finish predicate. */
    private int entityContainersFailed;

    /** Captured map items whose id remap threw and now render blank (main thread); folds into the predicate. */
    private int mapsRemapFailed;

    /** Opened container vehicles whose captured contents were never folded into a saved entity (main thread). */
    private int containerVehiclesLost;

    /** Reconstructed entities lost to a whole-entity-chunk flush throw or a create failure (main thread). */
    private int structuralEntitiesLost;

    /** The per-download report writer (begin at world-open, complete just before finalize). Fail-soft. */
    private final DownloadReportStore report = new DownloadReportStore();

    /**
     * Accumulates the report's dedup-correct counts over the session: containers at bind time (a double chest
     * as one), entities at submit, chunks at finish. Touched only on the client main thread, like the rest of
     * capture. The player count is settled later (it depends on the write succeeding), not through this.
     */
    private final DownloadCountsBuilder reportCounts = new DownloadCountsBuilder();

    /** The save root and stamped identity, set when the report begins at world-open; read at finish. */
    private @Nullable Path reportRoot;
    private @Nullable DownloadIdentity reportIdentity;
    private @Nullable ReportEnvironment reportEnvironment;

    /**
     * The source server's icon bytes, snapshotted on the main thread in {@link #finish()} (where {@code
     * getCurrentServer()} is live) and read by the writer thread, the same discipline as {@link
     * #capturedPlayer}. Null in singleplayer or on a connect that cached no icon, so no icon file is written.
     */
    private volatile byte @Nullable [] reportIconBytes;

    /**
     * The completion inputs frozen at end-of-capture, handed to the writer thread to write the completion marker.
     * Volatile because the writer-thread finalizer reads it; the writer's queue already establishes the
     * happens-before, the keyword documents it (the {@link #capturedPlayer} discipline).
     */
    private volatile @Nullable PendingReport pendingReport;

    /**
     * The {@code saveCompletePoke} argument re-polls the controller once the save has completed, and does
     * only that: the session owns its own finalization. It must be idempotent against the tick polls that
     * follow, and it must tolerate running synchronously on the caller's stack, since a {@link #finish()}
     * with nothing to write runs it inline from inside {@link CaptureController#stop()}.
     */
    public LiveCaptureSession(VersionAdapter adapter, PlatformBridge bridge, WdlConfig config, ClientLevel level,
            DownloadTarget target, SavedChunkIndex overlayIndex, CoveredChunkIndex coveredIndex,
            SendRangeEstimator sendRange, boolean overlayActive, BobbyChunkFilter bobbyFilter,
            Runnable saveCompletePoke) {
        this.adapter = adapter;
        this.bridge = bridge;
        this.bobbyFilter = bobbyFilter;
        this.config = config;
        this.target = target;
        this.overlayIndex = overlayIndex;
        this.coveredIndex = coveredIndex;
        this.sendRange = sendRange;
        this.overlayActive = overlayActive;
        this.saveCompletePoke = saveCompletePoke;
        this.saveName = target.folderName();
        this.level = level;
        this.targetDimension = VanillaDimensions.forType(level.dimensionTypeRegistration().unwrapKey().orElse(null));
        this.registries = level.registryAccess();
        this.allCaptured = capturedFor(targetDimension);
        this.capturedBlockKeys = capturedBlockKeysFor(targetDimension);
        this.bookshelfSlots = bookshelfSlotsFor(targetDimension);
        this.capturedBlockTypes = capturedBlockTypesFor(targetDimension);
        // The packet accumulator is the authoritative source for every non-player entity; publish it
        // as the active capture so the connection-scoped inbound tee feeds it. Created only when entity capture is
        // on, so the tee no-ops otherwise and the accumulator never grows outside a capture.
        Minecraft minecraft = Minecraft.getInstance();
        SendRangeSampler sampler = new SendRangeSampler(System::nanoTime,
                minecraft.getCameraEntity() != minecraft.player);
        this.packetCapture = config.captureEntities()
                ? new EntityPacketCapture(config.dumpReceivedFrames(), sendRange, sampler)
                : null;
        if (this.packetCapture != null) {
            EntityPacketCapture.activate(this.packetCapture);
        }
        this.interactionCapture = config.captureContainers()
                ? new InteractionCapture(adapter.containerSink(), registries,
                        config.recaptureChunks().refreshesHotChunks(),
                        this::onBookshelfSlotCaptured, this::onPlacedContainerCaptured)
                : null;
        if (this.interactionCapture != null) {
            InteractionCapture.activate(this.interactionCapture);
        }
        this.openClickTracker = config.captureContainers() ? new OpenClickTracker() : null;
        if (this.openClickTracker != null) {
            OpenClickTracker.activate(this.openClickTracker);
        }
        this.containerCapture = new ContainerCapture(adapter, registries, openClickTracker);
    }

    /** The captured-position set for {@code dimension}, created empty on first use (the per-dimension dedup). */
    private LongOpenHashSet capturedFor(ResourceKey<Level> dimension) {
        return capturedByDimension.computeIfAbsent(dimension, key -> new LongOpenHashSet());
    }

    /** The outline captured-block set for {@code dimension}, created empty on first use (the per-dimension dedup). */
    private LongOpenHashSet capturedBlockKeysFor(ResourceKey<Level> dimension) {
        return capturedBlockKeysByDimension.computeIfAbsent(dimension, key -> new LongOpenHashSet());
    }

    /** The outline bookshelf captured-slot masks for {@code dimension}, created empty on first use. */
    private Long2IntOpenHashMap bookshelfSlotsFor(ResourceKey<Level> dimension) {
        return bookshelfSlotsByDimension.computeIfAbsent(dimension, key -> new Long2IntOpenHashMap());
    }

    /** The captured block-entity type ids for {@code dimension}, created empty on first use (the staleness gate). */
    private Long2ObjectMap<String> capturedBlockTypesFor(ResourceKey<Level> dimension) {
        return capturedBlockTypesByDimension.computeIfAbsent(dimension, key -> new Long2ObjectOpenHashMap<>());
    }

    /**
     * Record an optimistically-captured bookshelf slot (the interaction recognizer's callback): OR the slot into
     * the outline's per-dimension mask and, when this insert completes every occupied slot, count the bookshelf
     * as one downloaded container, deduped by pos so re-cycling the same shelf does not double-count. The clicked
     * slot is empty pre-click, so the full occupancy is the pre-insert mask plus this slot; a bookshelf still
     * missing a slot is not counted, and {@link #tallyInteractionPositions} skips it at flush so a partly-cycled
     * shelf never counts there either.
     */
    private void onBookshelfSlotCaptured(long posKey, int slot, int occupiedBeforeInsert) {
        int capturedMask = bookshelfSlots.get(posKey) | (1 << slot);
        bookshelfSlots.put(posKey, capturedMask);
        if (OutlineClassifier.classifyBookshelf(occupiedBeforeInsert | (1 << slot), capturedMask,
                0) == OutlineClass.CAPTURED) {
            reportCounts.addContainer("i:" + posKey);
        }
    }

    /**
     * Record an optimistically-captured placed container (the interaction recognizer's callback): mark its pos
     * captured this session so the outline clears its rim the moment it is placed, the way
     * {@link #onBookshelfSlotCaptured} marks a bookshelf slot and the open-time stash marks a chest on open, and
     * record its block-entity type so Gate 2 re-rims the position if a different container later replaces it (the
     * same pairing the open-time stashes make through {@link #recordBlockType}). The flush reconcile still decides
     * whether the contents reach disk; a placement that loses its cell to a later block is no longer loaded to
     * rim, so the optimistic mark cannot mis-clear a live container.
     */
    private void onPlacedContainerCaptured(long posKey, String blockTypeId) {
        capturedBlockKeys.add(posKey);
        capturedBlockTypes.put(posKey, blockTypeId);
    }

    /** Total captured chunks across every dimension followed this session (the live and headline count). */
    private int totalCapturedChunks() {
        int total = 0;
        for (LongOpenHashSet positions : capturedByDimension.values()) {
            total += positions.size();
        }
        return total;
    }

    /** Whether this tick's encode budget still has time left; gates each chunk/entity encode. */
    private boolean hasEncodeBudget() {
        return System.nanoTime() < encodeDeadlineNanos;
    }

    /** The nearest-first capture offsets for {@code radius}, rebuilt only when the render distance changes. */
    private int[] ringOffsets(int radius) {
        int[] cached = ringOffsetsCache;
        if (cached == null || ringOffsetsRadius != radius) {
            cached = CaptureOrder.nearestFirstOffsets(radius);
            ringOffsetsCache = cached;
            ringOffsetsRadius = radius;
        }
        return cached;
    }

    @Override
    public void captureTick() {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        ClientLevel current = minecraft.level;
        if (player != null && current != null && current != level) {
            rebindDimension(current); // follow the player across a portal; capture resumes below
        }
        @Nullable
        ChunkPos hotCenter = null;
        if (player != null && minecraft.level == level) {
            hotCenter = player.chunkPosition();
            capturedThisTick.clear();
            // Gate-arm before anything samples this tick: the speed gate must see the teleport
            // displacement before the prime loop can seed against un-pruned far entities.
            EntityPacketCapture capture = this.packetCapture;
            if (capture != null) {
                double dx = player.getX() - lastTickPlayerX;
                double dz = player.getZ() - lastTickPlayerZ;
                double displacement = tickBaselineValid ? Math.sqrt(dx * dx + dz * dz) : 0.0;
                capture.sampler().gateArmTick(displacement,
                        minecraft.getCameraEntity() != player);
            }
            lastTickPlayerX = player.getX();
            lastTickPlayerZ = player.getZ();
            tickBaselineValid = true;
            int capChunks = Math.max(minecraft.options.getEffectiveRenderDistance(), 2);
            recordCoveredDisc(hotCenter, capChunks);
            if (capture != null) {
                SendRangeSampler sampler = capture.sampler();
                int sweepGen = sampler.sweepBeginGen();
                if (sweepGen != 0) {
                    // The start-window (and every re-arm's) one-shot seed sweep: window-suppressed primes
                    // registered without sampling; replay the book against the current player position.
                    // Ids gone from the live level are Respawn-race orphans and never sample.
                    String dimensionId = level.dimension().identifier().toString();
                    int boundBlocks = capChunks * 16;
                    boolean aborted = false;
                    for (int id : sampler.sweepIds()) {
                        if (sampler.suppressed()) {
                            aborted = true; // a mid-sweep re-arm defers the rest; the generation stays owed
                            break;
                        }
                        if (level.getEntity(id) == null) {
                            continue;
                        }
                        int d = sampler.seedSample(id, player.getX(), player.getZ());
                        if (d != SendRangeSampler.NO_SAMPLE && d <= boundBlocks) {
                            sendRange.observe(dimensionId, d);
                        }
                    }
                    if (!aborted) {
                        sampler.sweepComplete(sweepGen);
                    }
                }
            }
            // One shared per-tick budget (bounds the first-tick render-distance burst and the
            // fast-fly-over: chunk capture plus the on-main entity encode), but the entity pass takes a reserved
            // half FIRST: the per-tick pass is the only place an entity is savable: once removed it is
            // RemovalReason.DISCARDED, which vanilla's save path refuses, so an unloaded entity cannot be caught
            // later, and a missed one is lost, whereas terrain re-captures while still loaded and spills
            // harmlessly across ticks. The reserve gives entities a floor a heavy new-terrain tick (fast flight
            // into fresh chunks) cannot starve; a sparse tick returns at once, so
            // the unused reserve flows to the absolute terrain deadline below. Running before terrain costs only
            // one tick of latency for an entity in a chunk first-captured this tick (the privacy gate keys on
            // allCaptured, which persists).
            long budgetNanos = config.encodeBudgetMillis() * 1_000_000L;
            long tickStartNanos = System.nanoTime();
            if (config.captureEntities()) {
                encodeDeadlineNanos = tickStartNanos + budgetNanos / 2;
                // Packet path: reconstruct and buffer every non-player entity whose chunk has left the keep-hot
                // window, so the flush pump below writes it this tick. Held in the accumulator until then, so a
                // budget spill defers it safely (unlike a poll, the entity cannot unload out from under the
                // deferral). Entities already loaded before the download began are back-filled once by the prime
                // poll in captureLoadedChunks.
                int keepHot = capChunks + KEEP_HOT_MARGIN;
                promotePacketEntities(false, hotCenter.x, hotCenter.z, keepHot);
            }
            encodeDeadlineNanos = tickStartNanos + budgetNanos;
            captureLoadedChunks(minecraft, player);
            if (config.recaptureChunks().refreshesHotChunks()) {
                recaptureHotChunks(player);
            }
            if (config.captureContainers()) {
                captureOpenContainer(minecraft, player);
                compactClosedStashHolders();
            }
            // Warm + refresh the async stats counter on one guarded modulo path. captureTicks starts at 0
            // so this fires on the first guarded tick (warm-up) and every STATS_REFRESH_PERIOD_TICKS after; the
            // counter carries across portals on the same connection. Plain vanilla client API (no mixin).
            if (config.captureStatistics() && captureTicks % STATS_REFRESH_PERIOD_TICKS == 0) {
                ClientPacketListener connection = minecraft.getConnection();
                if (connection != null) {
                    connection.send(new ServerboundClientCommandPacket(
                            ServerboundClientCommandPacket.Action.REQUEST_STATS));
                }
            }
            if (openClickTracker != null) {
                openClickTracker.tick();
            }
            captureTicks++;
        }
        // The flush pump runs regardless of the guard above: when capture pauses (the
        // player is gone or in another dimension) the bounded buffer must keep draining to disk instead of
        // accumulating until finish(), or the memory bound is defeated exactly in the roam-then-leave case.
        pumpFlush(hotCenter);
    }

    /**
     * Record this tick's entity-coverage disc for the two-tone overlay: every chunk within the measured send
     * range (in chunks, Euclidean, chunk center) of the player's path is marked covered, so a saved chunk
     * outside every swept disc is entity-suspect. The radius (the estimator's single per-dimension running max
     * over the three sampler-gated feeds, clamped to the live render distance) is re-read every tick, ahead of
     * the same-chunk early return, so a change (the max growing on a new sample, or the clamp dropping with the
     * view distance) triggers one recompute over the whole trail even while the player stands still; the
     * per-center caps recorded with the trail keep that retroactive paint honest. The trail append and the disc
     * add stay gated on the player crossing into a new chunk. Keyed by the live client dimension id so it lines
     * up with the saved record-site and the overlay providers' query. While the range is still uncalibrated the
     * radius is 0 (only the center chunk), which the overlay's cold-start read hides by mirroring the saved set
     * until the range is measured. The chunk-granular boundary and the measured-yet-approximate edge are disclosed
     * in the overlay's config tooltip, not engineered around.
     */
    private void recordCoveredDisc(ChunkPos hotCenter, int capChunks) {
        String dimensionId = level.dimension().identifier().toString();
        int radius = sendRange.radiusChunks(dimensionId, capChunks);
        if (radius != lastCoveredRadius) {
            coveredIndex.recompute(dimensionId, radius); // the range changed: rebuild covered over the whole trail
            lastCoveredRadius = radius;
        }
        if (lastCoveredCenter != null && lastCoveredCenter.equals(hotCenter)) {
            return;
        }
        coveredIndex.recordTrail(dimensionId, hotCenter.x, hotCenter.z, capChunks);
        coveredIndex.addDisc(dimensionId, hotCenter.x, hotCenter.z, radius);
        lastCoveredCenter = hotCenter;
    }

    /**
     * Follow the player into a new dimension: fully flush the OLD dimension's chunk and entity buffers,
     * draining their stashes, so its data lands in its own folder before the rebind retargets the
     * writer, then advance the bound level, target dimension, and current captured-position set. The registries
     * are connection-global, so they need no rebind; the open menu closes on a dimension change, so the
     * menu-bound stashes reset on the next tick. Capture resumes this same tick in the new dimension.
     */
    private void rebindDimension(ClientLevel newLevel) {
        if (writer != null) {
            // submitChunk/submitEntity read the still-OLD targetDimension, so the drained tags land in the old
            // dimension's folder; only then does the rebind below retarget the writer to the new dimension.
            flushBuffer(writer, true, 0, 0, 0);
        }
        this.level = newLevel;
        this.targetDimension = VanillaDimensions.forType(newLevel.dimensionTypeRegistration().unwrapKey().orElse(null));
        this.allCaptured = capturedFor(targetDimension);
        this.capturedBlockKeys = capturedBlockKeysFor(targetDimension);
        this.bookshelfSlots = bookshelfSlotsFor(targetDimension);
        this.capturedBlockTypes = capturedBlockTypesFor(targetDimension);
        capturedThisTick.clear();
        floorQueue.clear(); // stale old-dimension positions; the new dimension refills it from its own buffer
        recoveryScanned.clear(); // the new dimension re-scans its own on-disk priors for recovered coverage
        lastCoveredCenter = null; // the first tick in the new dimension seeds its coverage disc under its own key
        lastCoveredRadius = 0; // the covered set is per dimension, so the new dimension recomputes from its own trail
        tickBaselineValid = false; // the cross-dimension jump is not a spurious fast tick; the Respawn already
                                  // armed the suppression window in-stream
        if (interactionCapture != null) {
            interactionCapture.clearStashes(); // old-dimension candidates must not carry into the new ChunkPos space
        }
        if (openClickTracker != null) {
            openClickTracker.reset(); // an old-dimension click must not seed a same-coordinate open in the new one
        }
    }

    /**
     * The live FULL chunk at {@code pos}, or null if none is loaded or it is a Bobby cached chunk. Bobby swaps
     * a cached {@code FakeChunk} into the {@code ClientChunkCache} slot the server left empty, and it passes
     * the {@code getLevel()} canary, so it must be excluded here; treating it as null routes it through the
     * existing "server never sent it" skip.
     */
    private @Nullable LevelChunk liveChunkAt(ClientChunkCache chunkSource, ChunkPos pos) {
        LevelChunk chunk = chunkSource.getChunk(pos.x, pos.z, ChunkStatus.FULL, false);
        return (chunk == null || bobbyFilter.isBobbyChunk(chunk)) ? null : chunk;
    }

    /**
     * Snapshot each loaded chunk in the render-distance square: a chunk not captured this session is a first
     * capture, and a chunk captured earlier and since flushed from the keep-hot buffer is re-buffered on revisit
     * when the mode overwrites revisited areas, so its terrain re-flushes current the next time it
     * leaves the keep-hot window. A still-hot chunk is left to the hot re-capture path.
     */
    private void captureLoadedChunks(Minecraft minecraft, LocalPlayer player) {
        int radius = minecraft.options.getEffectiveRenderDistance();
        int plausibleMaxBlocks = Math.max(radius, 2) * 16;
        ChunkPos center = player.chunkPosition();
        ClientChunkCache chunkSource = level.getChunkSource();
        ChunkCodec codec = adapter.chunkCodec();

        // The live client dimension id: on a Multiverse/Paper server this is the server's custom id
        // (e.g. minecraft:worlds/2b2t/2b2t_1), which is what the overlay providers query the overlay under, so
        // the overlay index keys by this rather than the vanilla-mapped disk key. Same for every chunk this call.
        String overlayDimension = level.dimension().identifier().toString();

        // Nearest-to-player first (by Chebyshev ring), so when the encode budget spills the square across ticks
        // the visible area fills first and the lag never concentrates on one side.
        RecaptureMode recaptureMode = config.recaptureChunks();
        int[] offsets = ringOffsets(radius);
        for (int i = 0; i < offsets.length; i += 2) {
            ChunkPos pos = new ChunkPos(center.x + offsets[i], center.z + offsets[i + 1]);
            long posKey = pos.toLong();
            // The cheap in-memory checks come before getChunk, so a stationary player in a captured area never
            // pays a per-tick getChunk: a still-hot chunk is left to the hot re-capture path, and a chunk captured
            // earlier and since flushed is re-buffered only on revisit, and only when the mode overwrites
            // revisited areas.
            if (captured.containsKey(pos)) {
                continue;
            }
            boolean revisit = allCaptured.contains(posKey);
            if (revisit && !recaptureMode.overwritesRevisitedChunks()) {
                continue;
            }
            LevelChunk chunk = liveChunkAt(chunkSource, pos);
            if (chunk == null) {
                continue; // not a loaded chunk at this position (or an unloaded keep-hot margin chunk)
            }
            if (!hasEncodeBudget()) {
                break; // out of budget: the rest of the square (still uncaptured) spills to a later tick
            }
            // Safety canary: capture only ever touches Minecraft.level (ClientLevel)
            // chunks, which are never persisted, so arming their unsaved flag cannot suppress a real singleplayer
            // save. The chunk comes from the bound level's own source, so this holds for a first capture and a
            // revisit re-buffer alike.
            assert chunk.getLevel() == level : "capture touched a chunk outside the bound ClientLevel";
            try {
                captured.put(pos, codec.capture(chunk, registries));
                allCaptured.add(posKey);
                overlayIndex.add(overlayDimension, posKey);
                // back-fill entities loaded before their AddEntity could be teed
                captureLoadedEntities(pos, player, plausibleMaxBlocks, overlayDimension);
                if (recaptureMode.refreshesHotChunks()) {
                    attachRecapture(chunk, pos);
                }
            } catch (RuntimeException e) {
                LOGGER.warn("failed to capture chunk {}", pos, e);
            }
        }
    }

    /**
     * Prime the entities of a freshly-captured loaded chunk, the entity analog of {@link #captureLoadedChunks}:
     * encode each non-player entity the packet accumulator does not already track, so an entity that was already
     * in range when the download started (its one-shot AddEntity fired before the inbound tee was feeding a
     * capture) is still written. The packet path owns everything that streams in or reloads afterward (tracked,
     * and held independent of unload), so this only back-fills the pre-existing set: it skips tracked and
     * already-buffered entities, and skips an entity straddling the border unless this is its home chunk. The
     * live entity is encoded directly (it is loaded, so no reconstruction is needed); its post-prime movement is
     * not packet-tracked, so a pre-existing mob that then wanders is saved at its prime-time position. The
     * captured-chunk privacy gate holds by construction: this runs only for a chunk just added to allCaptured.
     */
    private void captureLoadedEntities(ChunkPos pos, LocalPlayer player, int plausibleMaxBlocks,
            String overlayDimensionId) {
        EntityPacketCapture capture = this.packetCapture;
        if (capture == null) {
            return; // entity capture is off
        }
        AABB bounds = new AABB(pos.getMinBlockX(), level.getMinY(), pos.getMinBlockZ(), pos.getMaxBlockX() + 1,
                level.getMaxY() + 1, pos.getMaxBlockZ() + 1);
        for (Entity entity : level.getEntitiesOfClass(Entity.class, bounds)) {
            // Under the default recapture config (EVERYWHERE) a revisited chunk re-primes once it leaves the
            // hot buffer, so returning through a portal to captured terrain re-seeds; only the OFF and NEARBY
            // modes skip revisits. The prime loop can also see client-side-only entities spawned by other
            // mods, a mod-compat over-claim edge with no vanilla instance, accepted.
            capture.primeSeed(entity, player.getX(), player.getZ(), plausibleMaxBlocks, overlayDimensionId);
            if (entity instanceof Player || capture.tracks(entity.getId()) || !entity.chunkPosition().equals(pos)) {
                continue; // players are not saved as entities; a tracked entity is the packet path's; a straddling
                         // entity is buffered only by the chunk it sits in (so it is saved exactly once)
            }
            UUID uuid = entity.getUUID();
            if (entity.shouldBeSaved()) {
                reportCounts.addEntity(uuid); // dedup-by-UUID; matches the packet path's count semantics
            }
            if (entityBuffer.chunkOf(uuid) != null) {
                continue; // already buffered by an earlier prime or a packet promote; dedup
            }
            CompoundTag tag = encodeSingleEntity(entity, pos);
            if (tag != null) {
                entityBuffer.accumulate(uuid, pos, tag);
                bufferedEntitySources.put(uuid, EntitySource.PRIMED); // counted at submit, not here
            } else {
                // The sink dropped it: shouldBeSaved returned false (a nested passenger, removed entity, or
                // player-only vehicle) or save() returned false (a non-serializable type), the non-saves
                // vanilla also skips; or its encode threw. An unresolvable leash never lands here (the sink
                // strips it). Counted so the drop is visible.
                primeEncodeDrops++;
            }
        }
    }

    /**
     * Clear-then-attach: clear the chunk's construction-time {@code unsaved=true} FIRST, THEN
     * install the listener, so the immediate-fire on a still-unsaved chunk does not flag every first-captured
     * chunk dirty. After this the listener fires only on a real post-capture block-STATE change. The lambda
     * guards on {@link #dirty} being non-null so it is inert after {@link #finish()} teardown.
     */
    private void attachRecapture(LevelChunk chunk, ChunkPos pos) {
        capturedThisTick.add(pos.toLong());
        chunk.tryMarkSaved();
        chunk.setUnsavedListener(changed -> {
            LongOpenHashSet dirtySet = dirty;
            if (dirtySet != null) {
                dirtySet.add(changed.toLong());
            }
        });
    }

    /**
     * Keep the chunks near the player current as they change while recording, by re-encoding their buffered
     * tags in place. Three rungs run together: the always-fresh edit zone (the player's own nearby
     * edits, on a coarse cadence), a bounded drain of the change-driven dirty set (low-latency block-state
     * changes), and the always-on round-robin floor (the mandatory backstop for block-entity-data edits the
     * change-driven rung structurally cannot see). Each only ever replaces a still-hot chunk's
     * buffered tag: it never touches {@link #allCaptured}, never writes, and never revives a flushed chunk.
     */
    private void recaptureHotChunks(LocalPlayer player) {
        LongOpenHashSet dirtySet = dirty;
        if (dirtySet == null) {
            return; // torn down (defensive: captureTick stops before this once finish() runs)
        }
        ClientChunkCache chunkSource = level.getChunkSource();
        ChunkCodec codec = adapter.chunkCodec();
        LongOpenHashSet reencodedThisTick = new LongOpenHashSet();

        if (captureTicks % EDIT_ZONE_PERIOD_TICKS == 0) {
            recaptureEditZone(player.chunkPosition(), codec, chunkSource, reencodedThisTick);
        }
        int slice = RecapturePolicy.floorSliceSize(captured.size(), config.recaptureSeconds(), TICKS_PER_SECOND);
        drainDirtySlice(dirtySet, slice, codec, chunkSource, reencodedThisTick);
        runFloorSlice(slice, codec, chunkSource, reencodedThisTick);
    }

    /**
     * Re-encode the edit zone around {@code center} unconditionally (not dirty-gated): a
     * block-entity-data edit such as sign text sets no dirty signal, so the edit zone is the load-bearing
     * catcher for the player's own nearby block-entity-data edits. Iterates the keep-hot buffer (bounded by
     * the keep-hot square) and picks its edit-zone members; replacing a buffered value never structurally
     * modifies the key set, so iterating it directly is safe.
     */
    private void recaptureEditZone(ChunkPos center, ChunkCodec codec, ClientChunkCache chunkSource,
            LongOpenHashSet reencodedThisTick) {
        for (ChunkPos pos : captured.keySet()) {
            if (!RecapturePolicy.isInEditZone(pos.x, pos.z, center.x, center.z, EDIT_ZONE_RADIUS)) {
                continue;
            }
            if (!hasEncodeBudget()) {
                return; // the shared per-tick encode budget is spent; finish runs it unbounded
            }
            reencode(pos, codec, chunkSource, reencodedThisTick);
        }
    }

    /** Re-encode up to {@code slice} of the change-driven dirty positions; the rest wait for later ticks. */
    private void drainDirtySlice(LongOpenHashSet dirtySet, int slice, ChunkCodec codec,
            ClientChunkCache chunkSource, LongOpenHashSet reencodedThisTick) {
        if (slice <= 0 || dirtySet.isEmpty()) {
            return;
        }
        int batchSize = Math.min(slice, dirtySet.size());
        long[] batch = new long[batchSize]; // snapshot first: reencode removes from dirtySet as it goes
        LongIterator keys = dirtySet.iterator();
        for (int i = 0; i < batchSize; i++) {
            batch[i] = keys.nextLong();
        }
        for (long key : batch) {
            if (!hasEncodeBudget()) {
                return; // the shared per-tick encode budget is spent
            }
            reencode(new ChunkPos(key), codec, chunkSource, reencodedThisTick);
        }
    }

    /**
     * Re-encode up to {@code slice} hot chunks blindly, advancing the round-robin cursor and refilling it
     * from the current buffer when drained, so the whole hot set is refreshed within the configured period.
     * Budget is per cursor step, not per encode, so a step that skips an already-handled or departed chunk
     * still bounds the work; stale entries for flushed chunks are dropped as the cursor passes them.
     */
    private void runFloorSlice(int slice, ChunkCodec codec, ClientChunkCache chunkSource,
            LongOpenHashSet reencodedThisTick) {
        for (int step = 0; step < slice; step++) {
            if (!hasEncodeBudget()) {
                return; // the shared per-tick encode budget is spent
            }
            if (floorQueue.isEmpty()) {
                floorQueue.addAll(captured.keySet());
                if (floorQueue.isEmpty()) {
                    return; // nothing buffered to refresh
                }
            }
            reencode(floorQueue.remove(), codec, chunkSource, reencodedThisTick);
        }
    }

    /**
     * Replace one still-hot chunk's buffered tag with a fresh encode of its current live state, then re-arm
     * the dirty listener. Skips a chunk already re-encoded this tick or first-captured this tick,
     * and a candidate that is no longer eligible (flushed, so never revived; or its live chunk has unloaded
     * past the keep-hot margin, so the last buffered snapshot stands). A throwing capture is logged and the
     * prior buffered snapshot is kept, isolating the failure to one chunk.
     */
    private void reencode(ChunkPos pos, ChunkCodec codec, ClientChunkCache chunkSource,
            LongOpenHashSet reencodedThisTick) {
        long key = pos.toLong();
        if (reencodedThisTick.contains(key) || capturedThisTick.contains(key)) {
            return;
        }
        LevelChunk chunk = liveChunkAt(chunkSource, pos);
        if (!RecapturePolicy.shouldRecapture(captured.containsKey(pos), chunk != null)) {
            dirtyRemove(key); // a flushed chunk's stale dirty entry is dropped so the set stays bounded
            return;
        }
        if (chunk == null) {
            return; // unreachable given shouldRecapture above; the explicit check narrows nullness
        }
        // Safety canary: re-capture must only ever touch Minecraft.level
        // (ClientLevel) chunks, which are never persisted, so clearing their unsaved flag cannot suppress a
        // real singleplayer save. The chunk is fetched from the bound level's own source, so this holds.
        assert chunk.getLevel() == level : "re-capture touched a chunk outside the bound ClientLevel";
        try {
            captured.put(pos, codec.capture(chunk, registries));
            reencodedThisTick.add(key);
            dirtyRemove(key);
            chunk.tryMarkSaved(); // re-arm the listener's false->true transition for the next change
        } catch (RuntimeException e) {
            LOGGER.warn("failed to re-capture chunk {}", pos, e);
        }
    }

    private void dirtyRemove(long key) {
        LongOpenHashSet dirtySet = dirty;
        if (dirtySet != null) {
            dirtySet.remove(key);
        }
    }

    /**
     * Detach the re-capture change tracking at session teardown: drop the dirty set so the
     * {@link LevelChunk.UnsavedListener}s still attached to loaded {@link ClientLevel} chunks become inert
     * (they guard on it being non-null) and stop pinning this finished session's set until those chunks
     * unload. A later session re-installs its own listeners at its own first capture.
     */
    private void detachRecapture() {
        dirty = null;
        floorQueue.clear();
    }

    /**
     * Re-encode the still-loaded chunks holding a pending interaction candidate, just before
     * {@link #detachRecapture} drops the dirty set (the interaction staleness window). {@link #reencode}
     * no-ops an unloaded chunk, whose snapshot is already frozen at its last-loaded authoritative state, so
     * only the loaded ones refresh and the reconcile gate then reads a post-ack snapshot. Skips a chunk the
     * edit-zone burst already refreshed this tick (the shared {@code reencodedThisTick}).
     */
    private void reencodePendingInteractionChunks(ClientChunkCache chunkSource, ChunkCodec codec,
            LongOpenHashSet reencodedThisTick) {
        InteractionCapture capture = this.interactionCapture;
        if (capture == null) {
            return;
        }
        for (ChunkPos pos : capture.pendingCandidateChunks()) {
            reencode(pos, codec, chunkSource, reencodedThisTick);
        }
    }

    @Override
    public CaptureCounts counts() {
        // Containers and entities read the dedup-correct running tally (a double chest as one, the ender chest
        // once, each entity once by UUID), not the stash sums, which double-count a chest pair and never carry an
        // entity figure. Chunks stay the live captured-position total: the report tally only gains chunks at
        // finish, so it is empty here while recording.
        return new CaptureCounts(totalCapturedChunks(), reportCounts.containerCount(), reportCounts.entityCount());
    }

    @Override
    public CapturedContainers capturedContainers() {
        return new CapturedContainers(capturedBlockKeys, capturedEntityIds, enderChestStash != null, bookshelfSlots,
                capturedBlockTypes);
    }

    @Override
    public RecoveredCoverage recoveredCoverage() {
        return recoveredScan.coverage(targetDimension);
    }

    @Override
    public SaveStage saveStage() {
        return progress.stage();
    }

    @Override
    public float saveProgress() {
        return progress.fraction();
    }

    @Override
    public boolean isSaveComplete() {
        if (reported) {
            return true; // nothing captured, a setup failure, or the async result was already reported
        }
        if (writer == null) {
            return false; // finish() has not started the background write yet
        }
        AsyncSaveWriter.SaveResult result = writer.result().getNow(null);
        if (result == null) {
            return false; // the writer thread is still draining
        }
        report(result); // on the main thread (the controller polls here), so messaging the player is safe
        reported = true;
        return true;
    }

    /**
     * Capture an open container's contents. Container items arrive only while the player
     * has the container open (via {@code ClientboundContainerSetContentPacket}), never in the chunk packet,
     * so they are stashed here and merged into the matching block entity at {@link #finish()}. The guard
     * binds only to a single container block the player is looking at whose own block entity backs this
     * menu, and drops every uncertain case (ender chest, double/compound, entity-borne, command-opened GUI):
     * mis-binding would write the wrong items to a block (a corrupt archive) while an empty container is
     * correct.
     *
     * <p>The binding is decided once when the menu first appears, from the target the player clicked (see
     * {@link ContainerCapture#resolveOpenTarget}, since the live crosshair keeps drifting until the menu freezes
     * the camera), and the contents are re-captured every tick while it stays open: last-seen-wins absorbs the
     * one-tick lag before the content packet populates the slots, and any edits the player makes.
     */
    private void captureOpenContainer(Minecraft minecraft, LocalPlayer player) {
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null || menu == player.inventoryMenu) {
            association.close(); // no container open (the default inventory menu is "nothing")
            stashChangeTracker.reset();
            openContainerId = NO_MENU;
            return;
        }
        if (menu.containerId != openContainerId) {
            openContainerId = menu.containerId; // a new menu just appeared; decide its binding now
            stashChangeTracker.reset(); // the new menu must stash at least once, whatever its slots hold
            // Bind to the target the player CLICKED, not the live crosshair: the crosshair keeps tracking the view
            // during the click-to-open round trip (no screen is open yet, so the camera is not frozen), so a nudge
            // while the container opens would otherwise bind the wrong block or drop the open. Falls back to the
            // crosshair when no fresh click seeded the open (a chested animal opened with the inventory key while
            // riding fires no use event, and binds through player.getVehicle() regardless).
            ContainerCapture.OpenTarget target = containerCapture.resolveOpenTarget(minecraft);
            BlockPos block = target.block();
            Entity entity = target.entity();
            // Branch order is load-bearing: the chested-animal branch precedes the entity-vehicle branch.
            // hasContainerVehicle is menu-type-blind, so a strength-1 llama's horse menu (5
            // non-player slots) ridden alongside a hopper minecart (size 5) would otherwise be claimed by the
            // vehicle branch and mis-merge the chest into the minecart. HorseInventoryMenu is exclusive to horse
            // menus (no vehicle opens one), so peeling it off first cannot starve a vehicle capture.
            if (menu instanceof LecternMenu) {
                bindOpenedLectern(block);
            } else if (menu instanceof ChestMenu && containerCapture.isEnderChestAt(level, block)) {
                bindOpenedEnderChest(menu, block);
            } else if (containerCapture.isDoubleChestOpen(level, menu, block)) {
                bindOpenedDoubleChest(menu, player, block);
            } else if (config.captureEntities() && containerCapture.isChestedAnimalMenuOpen(menu, player, entity)) {
                bindOpenedChestedAnimal(menu, player, entity);
            } else if (config.captureEntities() && containerCapture.hasContainerVehicle(player, entity)) {
                bindOpenedEntityContainer(menu, player, entity);
            } else {
                bindOpenedContainer(menu, player, block);
            }
        }
        // Dispatch the stash by the remembered bind KIND, not the menu type: an ender chest, a chest minecart,
        // and a normal chest are all a ChestMenu, so only the kind set at bind time tells them apart.
        association.boundPos().ifPresent(posKey -> {
            int page = menu instanceof LecternMenu lectern ? lectern.getPage() : 0;
            if (!stashChangeTracker.changedSince(menu.slots, page)) {
                return; // unchanged since the last stash: last-seen-wins needs no re-serialize this tick
            }
            switch (association.boundKind()) {
                case LECTERN -> stashLecternBook((LecternMenu) menu, posKey);
                case ENDER -> stashEnderItems(menu, player);
                case ENTITY -> stashEntityContainerItems(menu, player);
                case CHESTED_ANIMAL -> stashChestedAnimalItems(menu, player);
                case DOUBLE_CHEST -> stashDoubleChestItems(menu, player);
                case CONTAINER -> stashContainerItems(menu, player, posKey);
                default -> {}
            }
        });
    }

    /** Translate the open target (the block, the menu's slot count, the block's size) into primitives. */
    private void bindOpenedContainer(AbstractContainerMenu menu, LocalPlayer player, @Nullable BlockPos target) {
        boolean atBlock = false;
        long posKey = 0L;
        int menuSlotCount = 0;
        int blockContainerSize = 0;
        if (target != null) {
            atBlock = true;
            posKey = target.asLong();
            menuSlotCount = ContainerCapture.countBlockSlots(menu, player);
            // The client builds the menu from its MenuType with a generic SimpleContainer (never the block's
            // BlockEntity, nor a CompoundContainer for a double chest), so identity can't tie the menu to the
            // block. Instead bind only when the target block has its own storage container (size > 0,
            // excludes non-container blocks and ender chests, which are not BaseContainerBlockEntity) whose
            // size matches the menu's block-slot count; the guard drops the rest (a double chest is a 54-slot
            // menu over a 27-slot half -> mismatch).
            if (level.getBlockEntity(target) instanceof BaseContainerBlockEntity blockContainer) {
                blockContainerSize = blockContainer.getContainerSize();
            }
        }
        OptionalLong bound = association.open(atBlock, posKey, menuSlotCount, blockContainerSize);
        if (bound.isPresent()) {
            reportCounts.addContainer("b:" + bound.getAsLong());
            LOGGER.debug("bound open container to {}", BlockPos.of(bound.getAsLong()));
        }
    }

    /**
     * Translate the lectern-open target into primitives for {@link ContainerAssociation#openLectern}. A
     * {@code LecternMenu} is a fixed 1-slot lectern-specific menu, so there is no slot-count subtlety: the
     * bind is confident when the open target is a lectern block. The book reaches the client only through
     * this menu, never the chunk packet.
     */
    private void bindOpenedLectern(@Nullable BlockPos target) {
        boolean atBlock = false;
        long posKey = 0L;
        boolean blockIsLectern = false;
        if (target != null) {
            atBlock = true;
            posKey = target.asLong();
            blockIsLectern = level.getBlockEntity(target) instanceof LecternBlockEntity;
        }
        OptionalLong bound = association.openLectern(atBlock, posKey, blockIsLectern);
        if (bound.isPresent()) {
            reportCounts.addContainer("l:" + bound.getAsLong());
            LOGGER.debug("bound open lectern to {}", BlockPos.of(bound.getAsLong()));
        }
    }

    /**
     * Translate the ender-chest-open signals into primitives for {@link ContainerAssociation#openEnderChest}.
     * An ender chest is a 27-slot {@code ChestMenu} like a normal single chest, so the target block being an
     * {@code EnderChestBlockEntity} is the discriminator (already checked by the dispatch, so {@code blockIsEnderChest}
     * is true at this call site; the parameter keeps the negative unit-testable). The bound contents are the
     * player's global ender inventory, merged into the player tag at finish rather than a chunk block entity.
     */
    private void bindOpenedEnderChest(AbstractContainerMenu menu, @Nullable BlockPos target) {
        boolean atBlock = false;
        long posKey = 0L;
        boolean blockIsEnderChest = false;
        if (target != null) {
            atBlock = true;
            posKey = target.asLong();
            blockIsEnderChest = level.getBlockEntity(target) instanceof EnderChestBlockEntity;
        }
        OptionalLong bound = association.openEnderChest(atBlock, posKey, menu instanceof ChestMenu, blockIsEnderChest);
        if (bound.isPresent()) {
            // One shared inventory per session: a single fixed id rides the Set dedup, so re-opening the ender
            // chest never bumps the count past one.
            reportCounts.addContainer("e:");
            LOGGER.debug("bound open ender chest to {}", BlockPos.of(bound.getAsLong()));
        }
    }

    /**
     * Translate the double-chest open signals into primitives for
     * {@link ContainerAssociation#openDoubleChest}. The double-chest analog of {@link #bindOpenedContainer}: a
     * large chest opens a 54-slot {@code ChestMenu} over two 27-slot halves, which the single-block path drops on
     * the 54-vs-27 mismatch. The bind candidate is the target half plus its connected partner (derived from
     * the target block state via {@link ChestBlock#getConnectedBlockPos}); the sum of the two halves' sizes is
     * the mis-bind guard. Which target half is the RIGHT one is the only left/right line here; the core stores
     * the two halves in menu-slot order from it. If the partner is not a loaded chest the combined size stays at
     * one half and the sum guard drops the open (empty, correct); in practice both halves are always loaded when
     * a double opens.
     */
    private void bindOpenedDoubleChest(AbstractContainerMenu menu, LocalPlayer player, @Nullable BlockPos target) {
        boolean atBlock = false;
        boolean atRightHalf = false;
        long targetPosKey = 0L;
        long partnerPosKey = 0L;
        int menuSlotCount = 0;
        int combinedContainerSize = 0;
        if (target != null) {
            BlockState state = level.getBlockState(target);
            if (level.getBlockEntity(target) instanceof ChestBlockEntity targetHalf
                    && state.hasProperty(ChestBlock.TYPE) && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
                atBlock = true;
                atRightHalf = state.getValue(ChestBlock.TYPE) == ChestType.RIGHT; // the only left/right line
                targetPosKey = target.asLong();
                BlockPos partner = ChestBlock.getConnectedBlockPos(target, state);
                partnerPosKey = partner.asLong();
                menuSlotCount = ContainerCapture.countBlockSlots(menu, player); // 54 for a real double open
                combinedContainerSize = targetHalf.getContainerSize(); // 27
                if (level.getBlockEntity(partner) instanceof ChestBlockEntity partnerBlockEntity) {
                    combinedContainerSize += partnerBlockEntity.getContainerSize(); // + 27 = 54
                }
            }
        }
        if (association.openDoubleChest(atBlock, atRightHalf, targetPosKey, partnerPosKey,
                menuSlotCount, combinedContainerSize)) {
            reportCounts.addContainer("d:" + targetPosKey); // a double chest is one container in the count
            LOGGER.debug("bound double chest at {} + {}", BlockPos.of(targetPosKey), BlockPos.of(partnerPosKey));
        }
    }

    /**
     * Translate the container-vehicle open signals into primitives for
     * {@link ContainerAssociation#openEntityContainer} and, on a confident bind, store the entity UUID the
     * finish merge keys on. The bind target is the target vehicle, or, when there is none, the container vehicle
     * the player is riding (the press-E flow: a chest boat opens its menu via {@code player.getVehicle()},
     * firing no use event). The UUID is read once here (not re-read per tick): the bind key is stable, so a
     * minecart that keeps rolling while open still captures correctly and merges into whatever chunk it ends in.
     * If the target vehicle is gone by the bind tick the open drops (empty, correct).
     */
    private void bindOpenedEntityContainer(AbstractContainerMenu menu, LocalPlayer player, @Nullable Entity target) {
        boolean atEntity = false;
        boolean entityIsVehicle = false;
        int menuSlotCount = 0;
        int entityContainerSize = 0;
        UUID uuid = null;
        Entity vehicle = target instanceof ContainerEntity ? target : player.getVehicle();
        if (vehicle instanceof ContainerEntity containerVehicle) {
            atEntity = true;
            entityIsVehicle = true;
            entityContainerSize = containerVehicle.getContainerSize();
            uuid = vehicle.getUUID();
            menuSlotCount = ContainerCapture.countBlockSlots(menu, player);
        }
        if (association.openEntityContainer(atEntity, entityIsVehicle, menuSlotCount, entityContainerSize)
                && uuid != null) {
            boundEntityUuid = uuid;
            reportCounts.addContainer("v:" + uuid);
            LOGGER.debug("bound open entity container to {}", uuid);
        }
    }

    /**
     * Translate the chested-animal open signals into primitives for
     * {@link ContainerAssociation#openChestedAnimal} and, on a confident bind, store the entity UUID the finish
     * merge keys on. The chested-animal analog of {@link #bindOpenedEntityContainer}: the bind target is the
     * target chested animal, or, when there is none, the chested animal the player is riding (a donkey/mule
     * opened with the inventory key via {@code player.getVehicle()}). The chest size is the live size
     * ({@code getInventoryColumns() * 3}; llama strength is synced), and the menu chest-slot count is read the
     * same tick, so the slot-count match drops a stale or mismatched open. The menu does not expose its animal
     * (the mount field is protected with no getter), so the entity is the open target or the vehicle, never read
     * off the menu. The UUID is read once here; a chested animal that wanders while the menu stays open still
     * merges into whatever chunk it ends in.
     */
    private void bindOpenedChestedAnimal(AbstractContainerMenu menu, LocalPlayer player, @Nullable Entity target) {
        boolean atAnimal = false;
        boolean isChestedAnimal = false;
        int menuChestSlotCount = 0;
        int entityChestSize = 0;
        UUID uuid = null;
        Entity animal = target instanceof AbstractChestedHorse ? target : player.getVehicle();
        if (animal instanceof AbstractChestedHorse chestedAnimal) {
            atAnimal = true;
            isChestedAnimal = true;
            entityChestSize = chestedAnimal.getInventoryColumns() * 3; // live size; llama strength is synced
            uuid = animal.getUUID();
            menuChestSlotCount = ContainerCapture.countChestSlots(menu, player);
        }
        if (association.openChestedAnimal(atAnimal, isChestedAnimal, menuChestSlotCount, entityChestSize)
                && uuid != null) {
            boundEntityUuid = uuid;
            reportCounts.addContainer("a:" + uuid);
            LOGGER.debug("bound open chested animal to {}", uuid);
        }
    }

    /**
     * Record the captured block-entity type at {@code pos} for both staleness gates: stamp it on the
     * drained {@code holder} as {@code wdl_block_entity_id} for the writer-thread merge gate (Gate 1) and into the
     * per-dimension type map the outline reads for the rim gate (Gate 2). A missing block entity (the open
     * menu's block already gone) leaves the holder untyped, so both gates fall back to their pre-gate behavior.
     */
    @SuppressWarnings("NullAway") // getKey is non-null for a live block entity's registered type
    private void recordBlockType(BlockPos pos, CompoundTag holder) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity != null) {
            String typeId = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType()).toString();
            holder.putString("wdl_block_entity_id", typeId);
            capturedBlockTypes.put(pos.asLong(), typeId);
        }
    }

    /** Record the block type, stash the drained holder by pos, and mark the block captured. */
    private void stashBlockHolder(Map<BlockPos, StashHolder> stash, BlockPos pos, CompoundTag holder) {
        recordBlockType(pos, holder);
        stash.put(pos, StashHolder.of(holder));
        capturedBlockKeys.add(pos.asLong());
    }

    /**
     * Serialize the bound block container's current slots (each at its container-slot index) and stash
     * them keyed by block pos, overwriting any earlier capture for the same open menu (last-seen-wins).
     */
    private void stashContainerItems(AbstractContainerMenu menu, LocalPlayer player, long posKey) {
        CompoundTag holder = containerCapture.captureBlockSlots(menu, player);
        if (holder != null) {
            stashBlockHolder(containerStash, BlockPos.of(posKey), holder);
        }
    }

    /**
     * Split a bound double-chest menu's 54 slots 27/27 and stash each half into the existing block
     * {@link #containerStash} keyed by its own block pos, so the per-chunk {@link ContainerMerge#mergeChunkStash}
     * folds each into its chest block entity unchanged (a chunk-boundary straddle works because each half is
     * keyed by its own pos and matched within its own chunk tag). The two halves are stored in menu-slot order
     * by the core, so {@link ContainerAssociation#boundPos} is the first/RIGHT half (menu slots 0..n/2) and
     * {@link ContainerAssociation#boundSecondaryPos} the second/LEFT half. Last-seen-wins, like every block stash.
     */
    private void stashDoubleChestItems(AbstractContainerMenu menu, LocalPlayer player) {
        OptionalLong first = association.boundPos(); // the first/RIGHT half pos (menu slots 0..n/2)
        OptionalLong second = association.boundSecondaryPos(); // the second/LEFT half pos (menu slots n/2..n)
        if (first.isEmpty() || second.isEmpty()) {
            return; // bound but a half pos is missing (defensive)
        }
        int half = ContainerCapture.countBlockSlots(menu, player) / 2; // 27
        CompoundTag firstHolder = containerCapture.captureHalfSlots(menu, player, 0, half);
        CompoundTag secondHolder = containerCapture.captureHalfSlots(menu, player, half, 2 * half);
        if (firstHolder != null) {
            stashBlockHolder(containerStash, BlockPos.of(first.getAsLong()), firstHolder);
        }
        if (secondHolder != null) {
            stashBlockHolder(containerStash, BlockPos.of(second.getAsLong()), secondHolder);
        }
    }

    /**
     * Serialize the open ender-chest menu's 27 synthetic block slots (the client's synced ender contents)
     * into the single {@link #enderChestStash}, last-seen-wins. Reuses the container serialize; the merge
     * into the player tag's {@code "EnderItems"} happens at {@link #finish()}, not into a chunk.
     */
    private void stashEnderItems(AbstractContainerMenu menu, LocalPlayer player) {
        CompoundTag holder = containerCapture.captureBlockSlots(menu, player);
        if (holder != null) {
            enderChestStash = holder;
        }
    }

    /**
     * Serialize the open container-vehicle menu's synthetic block slots (the client's synced vehicle contents)
     * into the {@link #entityContainerStash} keyed by the bound UUID, last-seen-wins. Reuses the container
     * serialize; the merge into the entity's tag in the {@code entities/} region happens at {@link #finish()}.
     */
    private void stashEntityContainerItems(AbstractContainerMenu menu, LocalPlayer player) {
        UUID uuid = boundEntityUuid;
        if (uuid == null) {
            return; // bound but no uuid (defensive)
        }
        CompoundTag holder = containerCapture.captureBlockSlots(menu, player);
        if (holder != null) {
            entityContainerStash.put(uuid, holder);
            capturedEntityIds.add(uuid);
        }
    }

    /**
     * Serialize the open chested-animal menu's chest slots (the client's synced chest contents) into the
     * {@link #entityContainerStash} keyed by the bound UUID, last-seen-wins. The chested-animal analog of
     * {@link #stashEntityContainerItems}; it lifts the chest slots only
     * ({@link ContainerCapture#captureChestSlots}, not the saddle/body), and the merge into the animal's tag in
     * the {@code entities/} region happens when its chunk flushes, through the same
     * {@link EntityContainerMerge#mergeEntityStash} the container vehicles use.
     */
    private void stashChestedAnimalItems(AbstractContainerMenu menu, LocalPlayer player) {
        UUID uuid = boundEntityUuid;
        if (uuid == null) {
            return; // bound but no uuid (defensive)
        }
        CompoundTag holder = containerCapture.captureChestSlots(menu, player);
        if (holder != null) {
            entityContainerStash.put(uuid, holder);
            capturedEntityIds.add(uuid);
        }
    }

    /**
     * Lift the bound lectern's slot-0 book and reading page from the open menu and stash them keyed by block
     * pos, overwriting any earlier capture for the same open menu (last-seen-wins, so a page turn re-stashes
     * the live page). An empty slot 0 removes any stash entry (mirrors {@code saveAdditional}'s
     * {@code !isEmpty()} guard, and is the take-the-book resurrection guard): client-coupled, so the empty-drop
     * branch is not exercised headless (as with {@code stashContainerItems}).
     */
    private void stashLecternBook(LecternMenu menu, long posKey) {
        ItemStack book = menu.getBook();
        BlockPos pos = BlockPos.of(posKey);
        if (book.isEmpty()) {
            lecternStash.remove(pos);
            capturedBlockKeys.remove(posKey);
            return;
        }
        CompoundTag holder = adapter.lecternSink().captureBook(book, menu.getPage(), registries);
        stashBlockHolder(lecternStash, pos, holder);
    }

    /**
     * Stream the chunks that have moved out of the keep-hot window to the background writer and drop them
     * from memory, so the buffer stays bounded as the player roams. Runs every tick (even when capture is
     * paused). When capture is paused ({@code hotCenter} is null, player gone or in another dimension) the
     * whole buffer is drained, since no new nearby chunks will be captured to keep it hot.
     */
    private void pumpFlush(@Nullable ChunkPos hotCenter) {
        if (captured.isEmpty()) {
            return;
        }
        AsyncSaveWriter activeWriter = ensureWriter();
        if (activeWriter == null) {
            return; // the world could not be opened for writing; keep buffering and report at finish()
        }
        if (hotCenter == null) {
            flushBuffer(activeWriter, true, 0, 0, 0);
            return;
        }
        int keepHot = Minecraft.getInstance().options.getEffectiveRenderDistance() + KEEP_HOT_MARGIN;
        flushBuffer(activeWriter, false, hotCenter.x, hotCenter.z, keepHot);
    }

    @Override
    public void finish() {
        // The finish drain must encode everything still loaded, so the per-tick encode budget does not apply
        // here (the burst below and the entity refresh run unbounded).
        encodeDeadlineNanos = Long.MAX_VALUE;
        // Save-time re-capture burst: refresh the player's immediate area one last time so a
        // just-placed block or edited sign is current at save, the freshness guarantee the coarse-cadence
        // edit zone leaves to here. Bounded to the edit zone (~9 chunks), a trivial main-thread cost. Run
        // before detaching so it sees the live state; skipped if the player is gone (a disconnect-flushed save).
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (config.recaptureChunks().refreshesHotChunks() && player != null && minecraft.level == level) {
            capturedThisTick.clear(); // finish() is its own moment: the burst refreshes the area unconditionally
            LongOpenHashSet reencodedThisTick = new LongOpenHashSet();
            recaptureEditZone(player.chunkPosition(), adapter.chunkCodec(), level.getChunkSource(), reencodedThisTick);
            // Close the interaction staleness window: re-encode any still-loaded pending-candidate chunk
            // outside the edit zone before the dirty set is dropped, so the reconcile gate reads a post-ack
            // snapshot rather than a stale-present one and cannot persist content the player just reverted.
            reencodePendingInteractionChunks(level.getChunkSource(), adapter.chunkCodec(), reencodedThisTick);
        }
        detachRecapture(); // teardown: release the dirty set; loaded chunks' listeners become inert
        deactivateInteractionCapture(); // stop the use-block hook feeding this session; the drain reads the instance
        deactivateOpenClickTracker(); // stop the use hooks seeding this session's open bind
        if (totalCapturedChunks() == 0) {
            if (config.showChatMessages()) {
                bridge.sendChat(ChatCopy.nothingCaptured());
            }
            completeWithoutWriter();
            return;
        }
        AsyncSaveWriter activeWriter = ensureWriter();
        if (activeWriter == null) {
            reportSaveFailure(startError);
            completeWithoutWriter();
            return;
        }
        // Filled maps are captured on-sight (the live remap table streams each one as it is first imaged): a
        // container's maps are remapped and serialized in flushBuffer just before the holder drains, and the
        // still-live sources are handled at finish: the inventory and ender chest in assembleCapturedPlayer, and
        // the packet-captured item frames / dropped items / container vehicles when their tags drain.
        // Stop the inbound tee before the finish drain so no spawn arrives mid-drain to be left unwritten and
        // uncounted; the drain and the reconciliation then see a settled accumulator.
        deactivatePacketCapture();
        // Drain the held packet accumulator: every non-player entity in a captured chunk, including the fly-past
        // tail that unloaded long ago and even after a disconnect-flush, at its last
        // known position. Fail-soft so a reconstruct throw never aborts before the level.dat finalize.
        if (config.captureEntities()) {
            try {
                promotePacketEntities(true, 0, 0, 0);
            } catch (RuntimeException e) {
                LOGGER.warn("the finish-time packet entity drain failed; saving what was reconstructed", e);
            }
        }
        flushBuffer(activeWriter, true, 0, 0, 0); // drain whatever is still buffered (chunks and entities)
        reportEntityReconciliation(); // after the flush, so the at-submit write tally is complete
        if (!entityContainerStash.isEmpty()) {
            // Only the unrecoverable remainder reaches here: an opened vehicle re-approached after its
            // chunk flushed re-accumulates and re-flushes with its contents folded in, draining its stash
            // entry before this check, so whatever survives was never folded into a saved top-level entity.
            // The user interacted with this storage and its items are absent, so surface it as a loss.
            containerVehiclesLost = entityContainerStash.size();
            LOGGER.warn("{} opened container vehicles' captured contents were not saved: the vehicle was not "
                    + "written as a top-level entity we could fold them into (its terrain was never captured, it "
                    + "saved nested as a passenger, or its reconstruct or flush failed), so the items the player "
                    + "opened are lost", entityContainerStash.size());
        }
        // Snapshot and assemble the local player for level.dat (skipped on a disconnect-flush). Fail-soft:
        // a serialize or scrub throw here, after chunks have committed, must not abort before
        // activeWriter.finish() and leave a chunks-without-level.dat unopenable world plus a leaked lock, so
        // any throw degrades to a null capturedPlayer (the openable void-world level.dat) and the save runs on.
        if (player != null && minecraft.level == level) {
            this.capturedPlayer = failSoft(() -> assembleCapturedPlayer(player, minecraft));
            this.capturedProgress = failSoft(() -> assembleCapturedProgress(player, minecraft));
        }
        // Snapshot the source server's icon on the main thread (getCurrentServer is live only while connected);
        // the writer thread reads the frozen bytes. Reading at finish, not begin, also catches an icon pushed
        // mid-session after join. Null in singleplayer or with no cached icon, so no icon file is written.
        ServerData iconServer = minecraft.getCurrentServer();
        this.reportIconBytes = iconServer != null ? iconServer.getIconBytes() : null;
        prepareReportCompletion(); // freeze the end-of-capture counts before the writer finalizes
        // end-of-stream; the writer drains, finalizes, completes its future, then the marshal pokes the
        // completion back to the game thread (off the tick, so a paused replay does not strand it).
        CompletionMarshal.scheduleCompletionPoke(activeWriter.finish(), minecraft, saveCompletePoke);
    }

    /**
     * Close out a {@link #finish()} that never started a background write (nothing was captured, or the world
     * could not be opened), once the caller has surfaced its own outcome.
     *
     * <p>The poke runs inline on the game thread and must follow {@code reported = true}: with no writer,
     * the reported short-circuit in {@link #isSaveComplete()} is the only completion it can observe.
     */
    private void completeWithoutWriter() {
        reported = true;
        deactivatePacketCapture();
        saveCompletePoke.run();
    }

    /**
     * Deactivate the packet capture so the connection-scoped inbound tee stops feeding it (a later session
     * activates its own). Called before the finish drain so no spawn arrives mid-drain to be left
     * unwritten and uncounted, and on the nothing-captured / save-failed paths that never drain. Idempotent.
     */
    private void deactivatePacketCapture() {
        EntityPacketCapture capture = this.packetCapture;
        if (capture != null) {
            EntityPacketCapture.deactivate(capture);
        }
    }

    /**
     * Deactivate the interaction recognizer so the connection-scoped use-block hook stops feeding it (a later
     * session activates its own). Called once at finish-time teardown; the finish drain still reads the instance
     * directly, so the publication can fall before the drain. Idempotent.
     */
    private void deactivateInteractionCapture() {
        InteractionCapture capture = this.interactionCapture;
        if (capture != null) {
            InteractionCapture.deactivate(capture);
        }
    }

    /**
     * Deactivate the open-click tracker so the connection-scoped use hooks stop seeding this session's open bind (a
     * later session activates its own). Called once at finish-time teardown. Idempotent.
     */
    private void deactivateOpenClickTracker() {
        OpenClickTracker tracker = this.openClickTracker;
        if (tracker != null) {
            OpenClickTracker.deactivate(tracker);
        }
    }

    /**
     * Reconcile and log the entity packet capture, after the buffer has flushed so the write tally is what
     * reached the writer. Logs the full breakdown (written roots, nested passengers, every counted drop) plus
     * the received-minus-accounted residual, which is reload / id-reuse churn, not a loss, so it is reported,
     * not alarmed. The WARN fires only on a structural loss (a whole entity-chunk flush loss or a create
     * failure), near-zero in a healthy capture. The prime path is reported separately because a primed entity
     * has no spawn packet to reconcile against.
     */
    private void reportEntityReconciliation() {
        EntityPacketCapture capture = this.packetCapture;
        if (capture == null) {
            return;
        }
        EntityReconciliation reconciliation = new EntityReconciliation(capture.spawnCount(), packetEntitiesWritten,
                nestedPassengers, droppedUncaptured, reconstructEncodeDrops, createDrops, reconstructFlushDrops);
        LOGGER.info("entity capture: received {} spawn packets; wrote {} reconstructed roots (+{} nested "
                + "passengers); dropped {} uncaptured + {} create-fail + {} encode-fail + {} flush-loss; primed "
                + "{} written ({} encode-fail, {} flush-loss); {} not written as a root (reload/id-reuse churn, "
                + "not loss)",
                reconciliation.received(), reconciliation.reconstructedWritten(), reconciliation.nestedPassengers(),
                reconciliation.droppedUncaptured(), reconciliation.createDrops(), reconciliation.encodeDrops(),
                reconciliation.flushDrops(), primedEntitiesWritten, primeEncodeDrops, primeFlushDrops,
                reconciliation.unaccounted());
        if (reconciliation.hasStructuralLoss()) {
            structuralEntitiesLost = reconciliation.createDrops() + reconciliation.flushDrops();
            LOGGER.warn("entity capture: structural loss this download, {} entities in flush-failed chunks + {} "
                    + "create failures (a healthy capture has none); a flush loss drops a whole entity-chunk, "
                    + "enable dumpReceivedFrames and diff it against the saved frames", reconciliation.flushDrops(),
                    reconciliation.createDrops());
        }
        dumpReceivedFrames(capture);
    }

    /**
     * Diagnostic only: dump the received item-frame keys to {@code <save>/wdl/received-item-frames.txt} so a
     * missing frame can be diffed against what the client actually received. A received-but-missing frame is a
     * capture bug; a missing frame absent from this dump was never sent by the server. Fail-soft.
     */
    private void dumpReceivedFrames(EntityPacketCapture capture) {
        Path root = this.reportRoot;
        if (!config.dumpReceivedFrames() || root == null) {
            return;
        }
        try {
            Path file = root.resolve(WDL_SUBFOLDER);
            Files.createDirectories(file);
            file = file.resolve("received-item-frames.txt");
            Files.write(file, new TreeSet<>(capture.receivedFrames()));
            LOGGER.info("wrote {} received item-frame keys to {}", capture.receivedFrames().size(), file);
        } catch (IOException e) {
            LOGGER.warn("could not dump received item-frame keys", e);
        }
    }

    /**
     * Assemble the immutable player finish-snapshot from the live client (main thread): serialize the
     * player, apply the strip knobs and the unconditional death-location strip, the opt-in lodestone
     * scrub, the canonical {@code "Dimension"}, and the open-time ender-chest merge, then bundle the spawn
     * position, gamemode, and difficulty. Everything in the returned {@link CapturedPlayer} is finished, so
     * it crosses to the writer thread safely. Throwing is the caller's fail-soft contract.
     */
    private CapturedPlayer assembleCapturedPlayer(LocalPlayer player, Minecraft minecraft) {
        CompoundTag raw = adapter.playerSink().capturePlayer(player, registries);
        PlayerTag.applyStripKnobs(raw, config.savePlayerInventory(), config.savePlayerEnderChest());
        PlayerTag.stripDeathLocation(raw);
        if (!config.saveLodestoneTargets()) {
            ItemLocationScrub.scrub(raw, "Inventory");
        }
        // On-sight map remap of the carried inventory (incl. the offhand, in the saved Inventory list): rewrite
        // and serialize each carried map on the captured copy, once, at finish (never on the live object).
        MapArchive archive = this.mapArchive;
        if (archive != null) {
            archive.remap(raw, "Inventory");
        }
        PlayerTag.setDimension(raw, targetDimension);
        if (config.savePlayerEnderChest()) {
            if (enderChestStash != null) {
                if (!config.saveLodestoneTargets()) {
                    ItemLocationScrub.scrub(enderChestStash, "Items");
                }
                if (archive != null) {
                    archive.remap(enderChestStash, "Items"); // the ender chest's maps, once, before the merge
                }
                PlayerTag.setEnderItems(raw, enderChestStash);
            } else if (target.mode() == DownloadMode.RESUME) {
                carryForwardPriorEnderChest(raw); // not re-opened this session, so keep the prior download's
            }
        }
        // Creative only when the world-defaults master imposes it (with its openInCreative knob on); with the
        // master off the world opens in the player's real game mode, matching cheats and time/weather falling
        // back. gameMode is non-null here (a player is present), but the field is @Nullable, so guard and fall
        // back to the survival default.
        GameType gameType = GameType.CREATIVE;
        if (!config.worldOutput().overrideWorldDefaults() || !config.worldOutput().openInCreative()) {
            MultiPlayerGameMode gameMode = minecraft.gameMode;
            gameType = gameMode != null ? gameMode.getPlayerMode() : GameType.SURVIVAL;
        }
        Difficulty difficulty = level.getLevelData().getDifficulty();
        return new CapturedPlayer(raw, player.blockPosition(), player.getYRot(), player.getXRot(),
                targetDimension, gameType, difficulty);
    }

    /**
     * Assemble the immutable progress finish-snapshot from the live client (main thread): the
     * advancement progress (client-held) and, if a stats reply has landed, the enumerated statistics, each
     * rendered to detached JSON bytes so the writer thread never touches the still-mutating live structures.
     * Gated per surface on its config toggle. Throwing is the caller's fail-soft contract.
     */
    private CapturedProgress assembleCapturedProgress(LocalPlayer player, Minecraft minecraft) {
        int dataVersion = currentDataVersion();
        byte[] advancements = null;
        if (config.captureAdvancements()) {
            // Per-surface fail-soft: an advancement-encode throw nulls only this blob, so the sibling stats
            // surface still lands (mirroring the writer's per-file isolation). The outer failSoft on the whole
            // assembly stays the backstop for the shared steps, the data version and the uuid.
            advancements = failSoft(() -> {
                ClientPacketListener connection = minecraft.getConnection();
                Map<String, AdvancementProgress> byId = connection != null
                        ? AdvancementSnapshot.byId(connection.getAdvancements())
                        : Map.of();
                return PlayerProgressSerializer.advancementsJson(byId, dataVersion);
            });
        }
        boolean captureStatistics = config.captureStatistics();
        byte[] stats = captureStatistics
                ? PlayerProgressSerializer.statsJson(player.getStats(), dataVersion)
                : null;
        if (captureStatistics && stats == null) {
            LOGGER.warn("statistics not captured: no stats reply received before finish");
        }
        return new CapturedProgress(player.getUUID(), advancements, stats);
    }

    /** The data version, read band-stably via the same vanilla stamp {@code MapDataWriter} uses. */
    private static int currentDataVersion() {
        CompoundTag probe = new CompoundTag();
        NbtUtils.addCurrentDataVersion(probe);
        return probe.getIntOr("DataVersion", 0);
    }

    /**
     * Carry the prior session's ender chest forward on a resume that did not re-open it: without this
     * the fresh player tag's empty {@code "EnderItems"} would wipe a previously-downloaded ender chest. Carries the
     * prior items when the fresh ones are empty, then applies the lodestone scrub per the current knob; the carried
     * items are already archive-remapped from the prior session, so they are not re-remapped. Fail-soft: a missing
     * or unreadable prior level.dat leaves the (empty) fresh ender chest rather than aborting the player assembly.
     */
    private void carryForwardPriorEnderChest(CompoundTag raw) {
        CompoundTag priorPlayer = readPriorPlayerTag();
        if (priorPlayer == null) {
            return;
        }
        if (PlayerTag.carryForwardEnderItems(priorPlayer, raw) && !config.saveLodestoneTargets()) {
            ItemLocationScrub.scrub(raw, "EnderItems");
        }
    }

    /**
     * The prior level.dat's {@code Data.Player} compound, or null when the folder is fresh, the file is
     * unreadable, or the level.dat carries no player (fail-soft). A plain main-thread {@link NbtIo} file read, not
     * MC-state-coupled, so the cross-queue immutability invariant holds.
     */
    private @Nullable CompoundTag readPriorPlayerTag() {
        try {
            CompoundTag data = readPriorData();
            if (data != null && data.get("Player") instanceof CompoundTag player) {
                return player;
            }
            return null;
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("failed to read the prior level.dat player data on resume", e);
            return null;
        }
    }

    /** The prior level.dat's {@code Data} compound, or null when absent; a present but unreadable file throws. */
    private @Nullable CompoundTag readPriorData() throws IOException {
        Path file = levelDatFile;
        if (file == null || !Files.exists(file)) {
            return null;
        }
        CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.uncompressedQuota());
        return root.get("Data") instanceof CompoundTag data ? data : null;
    }

    /**
     * At resume init, mark the shared player ender inventory already recovered so the outline draws no rim on any
     * ender chest without the player reopening one. Gated so the rim never claims a save this resume
     * will strip: only on a RESUME with savePlayerEnderChest on this session and a present, non-empty prior
     * {@code "EnderItems"}. If the toggle is off this session the resume drops the ender inventory, so the fact
     * must not be marked; if it was off last session the prior save has no EnderItems, so the non-empty guard
     * leaves the rims red on its own. Mirrors the non-empty guard {@link PlayerTag#carryForwardEnderItems} uses.
     */
    private void markPriorEnderRecovered() {
        if (target.mode() != DownloadMode.RESUME || !config.savePlayerEnderChest()) {
            return;
        }
        CompoundTag priorPlayer = readPriorPlayerTag();
        if (priorPlayer != null && priorPlayer.get("EnderItems") instanceof ListTag prior && !prior.isEmpty()) {
            recoveredScan.markEnderRecovered();
        }
    }

    /**
     * The {@code LevelName} to write into level.dat: a new download uses the target's resolved name, the
     * dated folder name unless the date suffix is off, while a resume preserves the existing world's name read
     * from the prior level.dat (null when absent or unreadable, letting the writer apply its default), so re-running
     * into a folder never renames the world it already produced.
     */
    private @Nullable String resolveWorldName() {
        if (target.mode() == DownloadMode.RESUME) {
            return readPriorLevelName();
        }
        return target.worldName();
    }

    /** The prior level.dat's {@code Data.LevelName}, or null when it is absent or unreadable (fail-soft). */
    private @Nullable String readPriorLevelName() {
        try {
            CompoundTag data = readPriorData();
            if (data != null) {
                return data.getString("LevelName").orElse(null);
            }
        } catch (IOException | RuntimeException e) {
            // The level.dat is present but unreadable, so the resume cannot preserve the world's name and falls
            // back to the default. Surface it rather than renaming the world silently (the read can fail on a
            // transient file lock, which the Windows gate has shown is real).
            LOGGER.warn("failed to read the prior level.dat name on resume; using the default name", e);
            if (config.showChatMessages()) {
                bridge.sendChat(ChatCopy.worldNameFallback());
            }
        }
        return null;
    }

    /**
     * Run a finish-time capture assembly and degrade a throw to a null snapshot (fail-soft): a
     * serialize or scrub bug in the player or map step then drops that step to "absent" (the player path opens
     * at the default spawn with no Player tag; the map path writes no {@code data/} file) instead of aborting
     * the save after chunks have committed and leaving a chunks-without-level.dat unopenable world. Pure and
     * package-private so the fail-soft contract is headless-testable; shared by the player and map snapshots.
     */
    static <T> @Nullable T failSoft(Supplier<T> assembly) {
        try {
            return assembly.get();
        } catch (RuntimeException e) {
            LOGGER.warn("a finish-time capture step failed; saving the world without it", e);
            return null;
        }
    }

    /**
     * The {@link MapArchive.ImageResolver}: resolve a session-local map id to its serialized inner data tag, or
     * null if the client never received its colors (a chest-only or nested map, the imageless case). The
     * imaged map is auto-locked by default so the archived image is frozen against the void-world
     * repaint. Runs on the main thread (every {@link MapArchive#archiveIdFor} call is), where the mutable
     * {@code MapItemSavedData} may be read.
     */
    private @Nullable Tag resolveMapImage(int sessionId) {
        MapItemSavedData saved = level.getMapData(new MapId(sessionId));
        if (saved == null) {
            return null; // colors never received (imageless): skipped, never fabricated
        }
        MapItemSavedData snapshot = config.lockDownloadedMaps() ? saved.locked() : saved;
        return adapter.mapSink().serializeMap(snapshot, registries);
    }

    /** Load the map-id manifest, degrading any read failure to an empty manifest so a download never stops. */
    private static MapManifest loadManifest(Path file, Path dataDirectory) {
        try {
            return MapManifest.load(file, dataDirectory);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("failed to read the map-id manifest; resuming as if every map is new", e);
            return MapManifest.empty();
        }
    }

    /**
     * The map archive for this download: on-mode wraps the loaded remap manifest; off-mode keeps the original
     * server ids and reconstructs the idcounts floor from disk (there is no manifest to persist it), seeding past
     * the highest existing data file and any prior idcounts.dat so a resume never re-issues a captured id.
     */
    private MapArchive createMapArchive(Path mapIdsFile, Path dataDirectory) {
        if (config.remapMapIds()) {
            return new MapArchive(loadManifest(mapIdsFile, dataDirectory), this::resolveMapImage,
                    this::streamMapData);
        }
        return new MapArchive(MapManifest.empty(), this::resolveMapImage, this::streamMapData, false,
                identityFloor(dataDirectory));
    }

    private static int identityFloor(Path dataDirectory) {
        return Math.max(dataFileFloor(dataDirectory), idCountsFloor(dataDirectory));
    }

    /**
     * The map-id floor from the existing {@code data/map_<n>.dat} files, or -1 if that read faults. Its own -1
     * fallback keeps a fault in this source from discarding the idcounts floor read independently below.
     */
    private static int dataFileFloor(Path dataDirectory) {
        try {
            return MapManifest.highestDataFileId(dataDirectory);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("failed to read the off-mode map id floor from the data files; ignoring that source", e);
            return -1;
        }
    }

    /**
     * The map-id floor from a prior {@code idcounts.dat}, or -1 if that read faults. Its own -1 fallback keeps a
     * fault in this source from discarding the data-file floor read independently above.
     */
    private static int idCountsFloor(Path dataDirectory) {
        try {
            return MapDataWriter.readIdCounts(dataDirectory);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("failed to read the off-mode map id floor from idcounts.dat; ignoring that source", e);
            return -1;
        }
    }

    /**
     * The on-sight map stream: hand one first-imaged map's data tag to the writer thread to land as
     * {@code data/map_<id>.dat} now rather than batching every map at finalize, so a crashed capture
     * keeps the maps it already saw. Called on the main thread from the remap paths, which all run
     * behind {@code ensureWriter}; the write runs on the writer thread, interleaved with the chunk
     * drain and behind a resume's preflight backup. The task catches its own {@link IOException} and
     * {@link RuntimeException} so a single map's failure stays a counted soft loss; the shared
     * {@code RunTask} catch would log a runtime throw without counting it.
     */
    private void streamMapData(int archiveId, Tag dataTag) {
        AsyncSaveWriter activeWriter = this.writer;
        WorldPaths paths = this.worldPaths;
        if (activeWriter == null || paths == null) {
            // Unreachable today: every remap site runs behind ensureWriter, which sets both. Counted and
            // logged so a future pre-writer remap site turns loud instead of losing a map the archive's
            // imaged gate already considers streamed.
            mapsFailed++;
            LOGGER.warn("map data {} had no writer to stream to; it is missing from the save",
                    new MapId(archiveId).key());
            return;
        }
        Path dataDirectory = paths.dataDirectory();
        String key = new MapId(archiveId).key();
        activeWriter.submit(() -> {
            try {
                MapDataWriter.write(dataDirectory, key, dataTag);
            } catch (IOException | RuntimeException e) {
                mapsFailed++;
                LOGGER.warn("failed to write map data {}; it renders blank in the reopened world", key, e);
            }
        });
    }

    /**
     * Write the finalize-time idcounts on the writer thread, after level.dat: the streamed map files
     * are already on disk, so this is the one remaining data/ write. Caught so an idcounts IO failure
     * never aborts the otherwise-complete save; the cost is that the reopened world's allocator may
     * reissue a captured id, logged as such.
     */
    private void writeIdCounts(WorldPaths paths) {
        MapArchive archive = this.mapArchive;
        if (archive == null) {
            return; // the world never opened for writing
        }
        Tag idCounts = archive.idCountsTag();
        if (idCounts == null) {
            return; // no id was referenced or seeded this session
        }
        try {
            MapDataWriter.write(paths.dataDirectory(), "idcounts", idCounts);
        } catch (IOException | RuntimeException e) {
            mapsFailed++;
            LOGGER.warn("failed to write idcounts; the reopened world may reissue captured map ids", e);
        }
    }

    /**
     * Rewrite the map-id manifest on the writer thread, after the {@code data/} files, via the
     * atomic-move save so a torn write leaves the prior manifest intact. Fail-soft: a manifest write failure is
     * logged, never thrown, so it can never abort the otherwise-complete save.
     */
    private void saveMapManifest() {
        MapArchive archive = this.mapArchive;
        Path file = this.mapIdsFile;
        if (archive == null || file == null) {
            return;
        }
        try {
            if (config.remapMapIds()) {
                archive.manifest().save(file);
            } else {
                // Off-mode writes no manifest; delete a stale one so its presence stays a truthful mode signal.
                Files.deleteIfExists(file);
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("failed to update the map-id manifest", e);
        }
    }

    /**
     * Open the world for writing once and start the background {@link AsyncSaveWriter} (the writer owns the
     * {@link LevelStorageSource.LevelStorageAccess} session lock from here, and releases it when the save
     * finishes). Lazy so a never-captured session creates nothing; idempotent so the flush pump and finish()
     * share one writer. Returns null (and records {@link #startError}) if the world cannot be opened; that
     * failure is logged once where it is surfaced (reportSaveFailure at finish), not here, so a deferred open
     * error is not dumped to the log twice.
     */
    private @Nullable AsyncSaveWriter ensureWriter() {
        if (writer != null) {
            return writer;
        }
        if (startError != null) {
            return null; // a prior open attempt failed; the failure is reported at finish()
        }
        Minecraft minecraft = Minecraft.getInstance();
        LevelStorageSource source = minecraft.getLevelSource();
        LevelStorageSource.LevelStorageAccess access;
        try {
            // Path containment: assert the resolved level root stays under the saves base BEFORE createAccess.
            // createAccess does no validation (validateAndCreateAccess only checks symlinks on this band) and it
            // creates the folder plus its session.lock, so the check must run first or an escape touches disk.
            // toRealPath canonicalizes the base so a symlinked saves directory cannot defeat the lexical check.
            Path savesBase = source.getBaseDir().toRealPath();
            Path resolved = savesBase.resolve(saveName).normalize();
            // A download folder is a single component directly under saves; requiring the parent to be exactly
            // the saves base rejects both a parent-escape and any multi-component name (whose first segment could
            // be a symlink the lexical normalize cannot see). Every saveName that reaches here is single-component
            // (the screen sanitizes separators; resume names are directory leaves).
            if (!resolved.startsWith(savesBase) || !savesBase.equals(resolved.getParent())) {
                throw new IOException("the download folder escapes the saves directory: " + saveName);
            }
            access = source.createAccess(saveName);
        } catch (IOException | RuntimeException e) {
            startError = e;
            return null;
        }
        try {
            // level.dat: a superflat VOID world derived from the client reg. The version-coupled saveDataTag
            // call lives behind LevelDataWriter.save() (its vanilla signature drifts across bands: it drops
            // RegistryAccess at 26.1.2), so this shared session stays cherry-pickable. Built here on the main
            // thread; the writer thread only writes the finished data.
            Path saveRoot = access.getDimensionPath(Level.OVERWORLD);
            WorldPaths paths = adapter.worldPaths(saveRoot);
            this.worldPaths = paths;
            this.mapIdsFile = MapManifest.pathIn(saveRoot);
            this.levelDatFile = saveRoot.resolve("level.dat"); // read on a resume to carry the ender chest forward

            // Load the map-id manifest once at world-open (empty for a fresh download; seeded past every used
            // id on a resume). The live remap table streams each map on-sight from here on.
            this.mapArchive = createMapArchive(MapManifest.pathIn(saveRoot), paths.dataDirectory());
            // Plant the scheme signal at open for a NEW download only, before any map data streams:
            // schemeMismatch reads manifest presence as the remap-on marker, and NEW takes no backup, so the
            // plant cannot corrupt one. A resume's map surfaces must not change before the preflight backup
            // snapshots them: a matched resume's manifest is already present, and an off-mode resume's stale
            // manifest is deleted at finalize (saveMapManifest below), not here. The deliberate residue: a
            // mismatch-confirmed remap-on resume of an off-mode folder plants nothing, so a crash there
            // leaves streamed archive-scheme files with no signal, an accepted best-effort residue. The
            // mirror direction is accepted too: a mismatch-confirmed off-mode resume of a remap-on folder
            // crashing before the finalize delete leaves the stale manifest beside verbatim-id files, so
            // the folder misreads as remap-on until the next completed session heals it.
            if (target.mode() == DownloadMode.NEW) {
                saveMapManifest();
            }
            beginReport(minecraft, saveRoot);
            LevelDataWriter levelDataWriter = adapter.levelDataWriter();
            LevelDataWriter.LevelData levelData = levelDataWriter.buildLevelData(registries, config.worldOutput(),
                    resolveWorldName());
            surfaceGameRuleOverrideLoss(levelData.gameRules());
            writer = new AsyncSaveWriter(
                    dimension -> new SimpleRegionStorage(paths.regionStorageInfo(dimension),
                            paths.regionDirectory(dimension), DataFixers.getDataFixer(), false, DataFixTypes.CHUNK),
                    dimension -> new SimpleRegionStorage(paths.entitiesStorageInfo(dimension),
                            paths.entitiesDirectory(dimension), DataFixers.getDataFixer(), false,
                            DataFixTypes.ENTITY_CHUNK),
                    // Pre-merge safety copy on a resume, on the writer thread before any chunk is written into the
                    // folder; a no-op for a fresh download or with zipOnResume off. saveRoot and target
                    // are settled before the writer starts, so the thunk closes over stable values.
                    () -> FinalizeOutputs.backupBeforeResume(saveRoot, target.mode(), config.zipOnResume()),
                    // Read the volatile capturedPlayer/capturedProgress LAZILY inside the thunk:
                    // ensureWriter builds this thunk at the first incremental flush, mid-capture,
                    // before finish() sets the fields, so a snapshot taken here would always be null. The thunk runs
                    // on the writer thread strictly after the chunk drain, so the fields set in finish() are visible.
                    // level.dat is written FIRST, then idcounts (the map files themselves streamed during capture),
                    // each write caught, so a map IO failure never aborts before level.dat (an unopenable save) or
                    // fails it.
                    (chunksFailed, entityChunksFailed) -> {
                        levelDataWriter.save(access, levelData, capturedPlayer);
                        PlayerProgressWriter.write(saveRoot, capturedProgress);
                        writeIdCounts(paths);
                        saveMapManifest(); // after the data/ files, so a torn write never precedes them
                        // the finish marker, just before the storages/access close; carries the writer's soft
                        // tally so the record stamps the real clean-or-partial status
                        writeReportCompletion(chunksFailed, entityChunksFailed);
                    },
                    // Finish-time output after the folder is fully written and closed: the export zip
                    // when zipOnFinish is on. The download screen reads each row's size by walking the folder.
                    () -> FinalizeOutputs.exportZip(saveRoot, config.zipOnFinish(), progress),
                    access, progress);
            // Observe each carried-forward on-disk chunk for the outline's recovered-coverage scan.
            // Self-gating: the writer reads the prior chunk only when one exists, so this is a no-op on a fresh
            // download and runs only on a resume, reusing the writer's own read rather than a second region store.
            // The entities-store sibling marks a prior-captured container entity recovered by its UUID the same way.
            writer.observeResumeReads(recoveredScan::record);
            writer.observeEntityResumeReads(recoveredScan::recordEntities);
            // The shared ender inventory is global, not per-chunk, so it is read once here at resume init rather
            // than through the chunk scan: mark it recovered when the prior download already holds it.
            markPriorEnderRecovered();
            return writer;
        } catch (RuntimeException e) {
            closeQuietly(access); // never handed to a writer, so release the session lock here
            startError = e;
            return null;
        }
    }

    /**
     * Surface the cross-band game-rule override loss to the player: a configured override whose id
     * does not exist at the running band is dropped, and because the curated safe set still applies the world
     * still looks safe, so the loss is surfaced rather than only debug-logged. Runs on the client main thread
     * (level.dat is built there), where messaging the player is safe.
     */
    private void surfaceGameRuleOverrideLoss(GameRuleResolution gameRules) {
        if (!gameRules.unknownIds().isEmpty() && config.showChatMessages()) {
            bridge.sendChat(ChatCopy.gameRuleOverridesSkipped(String.join(", ", gameRules.unknownIds())));
        }
    }

    /**
     * Seed the coverage overlay with the current dimension's prior on-disk coverage on a resumed download,
     * once per live dimension id. Gated on a resume and on a map overlay mod being present, so the header
     * scan is skipped when nothing will consume it. It runs on the writer thread in order with the drain, off the
     * render thread and never racing a write, and keys the indexes by the live client id (matching the record-site
     * write and the overlay providers' query) while reading the vanilla-type-routed region folder. The prior chunks
     * seed both the saved and the covered index, so a resumed prior draws in the covered hue rather than the
     * suspect one: the prior session's path was not observed, so marking it suspect would be a guess.
     */
    private void maybeSeedOverlayCoverage(AsyncSaveWriter activeWriter) {
        WorldPaths paths = worldPaths;
        if (!overlayActive || target.mode() != DownloadMode.RESUME || paths == null) {
            return;
        }
        String dimensionId = level.dimension().identifier().toString();
        if (!overlaySeededDimensions.add(dimensionId)) {
            return;
        }
        ResourceKey<Level> diskDimension = targetDimension;
        activeWriter.submit(() -> {
            long[] priors = RegionChunkScan.presentChunks(paths.regionDirectory(diskDimension));
            overlayIndex.addAll(dimensionId, priors);
            coveredIndex.addAll(dimensionId, priors);
        });
    }

    /**
     * Merge each eligible buffered chunk's pending container stash into its tag, hand the tag to the writer,
     * and drop it from the buffer. With {@code all} the whole buffer is flushed (the finish-time drain and
     * the capture-paused drain); otherwise only chunks farther than {@code keepHot} from the center.
     * Merge-before-flush: a container opened while the chunk was hot is folded in before the tag
     * leaves memory, and distance-gating means no new container can be opened in a chunk being flushed.
     */
    private void flushBuffer(AsyncSaveWriter activeWriter, boolean all, int centerX, int centerZ, int keepHot) {
        maybeSeedOverlayCoverage(activeWriter);
        ContainerSink containerSink = adapter.containerSink();
        LecternSink lecternSink = adapter.lecternSink();
        ChunkCodec codec = adapter.chunkCodec();
        // skipVoidChunks (default off): omit a captured chunk that carries nothing worth saving. Honored under
        // every generator (a user choice); under DEFAULT/FLAT a dropped void position regenerates as terrain, an
        // accepted trade stated in the config copy, so this is deliberately not gated on the world type. Entity
        // presence is taken from BOTH the buffered entities (promoted, awaiting flush) and the still-accumulated
        // ones (held in the packet capture, e.g. budget-deferred this tick), because dropping a chunk's
        // allCaptured position is lossless only when no entity belongs to it: allCaptured is the
        // entity privacy gate, so a void position may be removed but an entity-bearing one must not.
        boolean skipVoid = config.worldOutput().skipVoidChunks();
        Set<ChunkPos> bufferedEntityChunks = skipVoid ? entityBuffer.bufferedChunks() : Collections.emptySet();
        LongSet accumulatedEntityChunks = skipVoid && packetCapture != null ? packetCapture.chunks()
                : LongSets.EMPTY_SET;
        Set<ChunkPos> pendingInteractionChunks = skipVoid && interactionCapture != null
                ? interactionCapture.pendingCandidateChunks()
                : Collections.emptySet();
        boolean resumeDownload = target.mode() == DownloadMode.RESUME;
        Iterator<Map.Entry<ChunkPos, ChunkSnapshotSource>> entries = captured.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<ChunkPos, ChunkSnapshotSource> entry = entries.next();
            ChunkPos pos = entry.getKey();
            // On a resume, read this chunk's on-disk prior for recovered coverage while it is still in view, once
            // per chunk, rather than waiting for the flush (by when it has left the outline clamp). The
            // recovered set feeds only the outline, so the read is skipped whole when the outline is off, and each
            // axis is gated on its own capture switch (an off axis draws no rim, so its prior is never consulted).
            if (resumeDownload && config.outline().renderUnsavedOutline() && recoveryScanned.add(pos.toLong())) {
                if (config.captureContainers()) {
                    activeWriter.submitResumeScan(targetDimension, pos);
                }
                if (config.captureEntities()) {
                    activeWriter.submitEntityResumeScan(targetDimension, pos);
                }
            }
            if (!all && !FlushPolicy.shouldFlush(pos.x, pos.z, centerX, centerZ, keepHot)) {
                continue;
            }
            ChunkSnapshotSource snapshot = entry.getValue();
            if (skipVoid
                    && isVoidChunk(pos, snapshot, bufferedEntityChunks, accumulatedEntityChunks,
                            pendingInteractionChunks)) {
                // Lossless: a VOID world regenerates this position as air identically, so dropping it (and its
                // allCaptured position) keeps the count, the overlay, and resume honest.
                allCaptured.remove(pos.toLong());
                entries.remove();
                continue;
            }
            // Drain this chunk's open-time holders out of the shared stashes into a per-submit bundle the writer
            // thunk then solely owns. The main thread prepares them (scrub + map remap below) and forgets them,
            // so only immutable, detached data crosses to the writer (the thread-handoff boundary rule).
            Map<BlockPos, CompoundTag> containers = drainChunkHolders(containerStash, pos);
            Map<BlockPos, CompoundTag> lecterns = drainChunkHolders(lecternStash, pos);
            // Scrub and on-sight map remap each drained holder exactly once, here at drain time and
            // never as a whole-stash pass: the stash holds every not-yet-flushed container, which a dense storage
            // room keeps hot for a whole session, so a per-tick pass over it scales with everything opened (with
            // hundreds of shulker-filled chests, one pass made the client tick take tens of milliseconds), while
            // the drain-time prepare costs only the holders actually flushing and still precedes everything
            // writer-bound. A map in a chest whose chunk flushes mid-roam is thereby captured before it leaves
            // memory.
            prepareDrainedItems(containers);
            // Drain and reconcile this chunk's interaction-predicted candidates against the captured snapshot's
            // block-state. The confirmed "Items" (placed shulker, bookshelf books) are scrubbed and map
            // remapped like the open-time path, then folded into the container bundle behind the open-time-wins
            // precedence (an opened container at the same pos supersedes a possibly-stale place snapshot). The
            // jukebox/beehive holders carry to the writer thunk for their own field-copy merge.
            final Map<BlockPos, CompoundTag> holders;
            if (interactionCapture != null) {
                // Placed-shulker durability: drainChunk reconciles each candidate against THIS snapshot, the very
                // one the writer thunk below encodes and merges against, so a jukebox-then-shulker replacement at
                // one pos is dropped by the confirm predicate before it can merge. Keep the reconcile on the same
                // snapshot as the position merge; a live read or a different snapshot here reopens that hole.
                InteractionCapture.ChunkBundles confirmed = interactionCapture.drainChunk(pos, snapshot);
                // Drop the open-time-wins losers before the remap, since prepareDrainedItems allocates a map id
                // and writes map_<id>.dat per holder: remapping a same-pos loser would orphan that file.
                Map<BlockPos, CompoundTag> placedItems = ContainerMerge.mergePlaceCandidates(containers,
                        confirmed.items());
                prepareDrainedItems(placedItems);
                containers.putAll(placedItems);
                tallyInteractionMerges(placedItems.keySet(), confirmed.holders().keySet());
                holders = confirmed.holders();
            } else {
                holders = Map.of();
            }
            // Count the folds on main against the snapshot's block entities (the x/y/z match the writer-side fold
            // re-makes against the encoded tag), so the live HUD count stays incremental even though the fold
            // itself runs on the writer. A holder that matches a captured block entity here will match the encoded
            // tag on the writer; the rare deferred encode failure then over-counts, accepted for a cosmetic figure.
            mergedContainers += countCapturedHolders(snapshot, containers);
            mergedLecterns += countCapturedHolders(snapshot, lecterns);
            mergedContainers += countCapturedHolders(snapshot, holders);
            // Defer the heavy serialize plus the pure container/lectern fold to the writer thread:
            // the thunk closes over the detached snapshot, the drained holders, the per-band codec/sinks, and the
            // frozen registries, all immutable, so the render thread never runs SerializableChunkData.write. The
            // target dimension is read here on main (submit time), not in the thunk, so a rebind cannot misroute.
            boolean synthesizeBlending = VanillaDimensions.shouldSynthesizeBlending(config.worldOutput().worldType(),
                    targetDimension);
            // Blank any lodestone target riding a block entity's own NBT (a compass in a decorated pot or on a
            // shelf), the one item-borne surface the item-list scrub above never sees. Done here, on the main
            // thread and only for the chunks draining this pass, so the writer thunk encodes an already-scrubbed
            // snapshot: the block-entity NBT is our detached copy, and this is the block-entity analogue of the
            // per-drained-holder prepare, never a per-tick pass over the whole buffer.
            if (!config.saveLodestoneTargets()) {
                for (CompoundTag blockEntity : snapshot.blockEntities()) {
                    ItemLocationScrub.scrubBlockEntity(blockEntity);
                }
            }
            activeWriter.submitChunk(targetDimension, pos, () -> {
                CompoundTag tag = codec.encode(snapshot, registries, synthesizeBlending);
                int failed = ContainerMerge.mergeChunkStash(containerSink, tag, pos, containers).failed()
                        + ContainerMerge.mergeLecternChunkStash(lecternSink, tag, pos, lecterns).failed()
                        + ContainerMerge.mergeHolderChunkStash(tag, pos, holders).failed();
                blockContainersFailed += failed;
                return tag;
            });
            entries.remove();
        }
        if (all) {
            sweepOrphanedHolders(activeWriter);
        }
        flushEntityBuffer(activeWriter, all, centerX, centerZ, keepHot);
    }

    /**
     * Whether {@code pos}'s captured chunk is void (safe to omit): no non-air blocks, no block-entities, no
     * captured entities (buffered or accumulated), no captured containers, and no pending interaction prediction
     * (else dropping the chunk would leak its undrained stash entry). The decision is
     * taken here, against the artifact about to be written, so it cannot drift from what is thrown away.
     */
    private boolean isVoidChunk(ChunkPos pos, ChunkSnapshotSource snapshot, Set<ChunkPos> bufferedEntityChunks,
            LongSet accumulatedEntityChunks, Set<ChunkPos> pendingInteractionChunks) {
        boolean hasEntities = bufferedEntityChunks.contains(pos) || accumulatedEntityChunks.contains(pos.toLong());
        boolean hasContainers = anyHolderInChunk(containerStash, pos) || anyHolderInChunk(lecternStash, pos)
                || pendingInteractionChunks.contains(pos);
        return VoidChunkPolicy.isVoidChunk(
                hasNonAirBlocks(snapshot), !snapshot.blockEntities().isEmpty(), hasEntities, hasContainers);
    }

    /** Whether any captured section of {@code snapshot} holds a non-air block state. */
    private static boolean hasNonAirBlocks(ChunkSnapshotSource snapshot) {
        for (SerializableChunkData.SectionData section : snapshot.sections()) {
            LevelChunkSection chunkSection = section.chunkSection();
            if (chunkSection != null && !chunkSection.hasOnlyAir()) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code stash} holds any open-time container holder located in {@code pos}'s chunk. */
    private static boolean anyHolderInChunk(Map<BlockPos, ?> stash, ChunkPos pos) {
        for (BlockPos holderPos : stash.keySet()) {
            if (new ChunkPos(holderPos).equals(pos)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Drain (remove and return) the stash holders located in {@code pos}'s chunk, unpacked and bundled for
     * the writer-thread fold. Mirrors {@link ContainerMerge}'s per-chunk locator, but on the main thread, so
     * the shared stash is left holding only other chunks' still-open holders. An unpack failure drops that
     * one holder rather than aborting the per-tick flush, and un-marks the position as captured, so the
     * outline re-rims it and a re-open can recover the contents; a retry would deterministically re-fail
     * against the same packed bytes. The bind-time report count stays high by one, accepted for a
     * cannot-happen path.
     */
    private Map<BlockPos, CompoundTag> drainChunkHolders(Map<BlockPos, StashHolder> stash, ChunkPos pos) {
        Map<BlockPos, CompoundTag> bundle = new LinkedHashMap<>();
        Iterator<Map.Entry<BlockPos, StashHolder>> holders = stash.entrySet().iterator();
        while (holders.hasNext()) {
            Map.Entry<BlockPos, StashHolder> holder = holders.next();
            if (new ChunkPos(holder.getKey()).equals(pos)) {
                try {
                    bundle.put(holder.getKey(), holder.getValue().unpack());
                } catch (IOException e) {
                    long posKey = holder.getKey().asLong();
                    capturedBlockKeys.remove(posKey);
                    capturedBlockTypes.remove(posKey);
                    LOGGER.warn("failed to unpack stashed container {}; its contents are lost and its outline re-arms",
                            holder.getKey(), e);
                }
                holders.remove();
            }
        }
        return bundle;
    }

    /**
     * Sweep the container and lectern holders still stashed after a whole-buffer drain: the open-time contents of
     * a container opened in a chunk that had already left the keep-hot buffer. Its chunk is on disk but was never
     * re-buffered (the allCaptured skip in {@link #captureLoadedChunks}), so the per-chunk drain never reached its
     * holder; fold each residual holder into its on-disk chunk through a writer-thread read-modify-write, so
     * backtracking through an already-flushed base still saves what the player opened. Runs only on a whole-buffer
     * drain ({@code all}), never per tick, so it adds no per-tick whole-stash pass. Finish and the dimension rebind
     * always reach it (both call {@link #flushBuffer} directly); the capture-paused drain reaches it only alongside
     * a non-empty keep-hot buffer, since {@link #pumpFlush} returns early on an empty buffer, so finish is the
     * backstop that guarantees every residual holder is swept. The rebind drain runs it before the dimension swap
     * under the old dimension, so a residual holder never crosses a portal into another dimension's
     * {@link ChunkPos} space. The interaction-prediction candidates are deliberately not swept: their reconcile
     * gate confirms a candidate against the live captured snapshot's block-state, which an orphaned chunk no longer
     * holds, so a candidate cannot be confirmed off the on-disk chunk (and a placed shulker or beehive is not even
     * present there).
     */
    private void sweepOrphanedHolders(AsyncSaveWriter activeWriter) {
        if (containerStash.isEmpty() && lecternStash.isEmpty()) {
            return;
        }
        ContainerSink containerSink = adapter.containerSink();
        LecternSink lecternSink = adapter.lecternSink();
        ResourceKey<Level> dimension = targetDimension;
        for (ChunkPos pos : residualHolderChunks(containerStash.keySet(), lecternStash.keySet())) {
            Map<BlockPos, CompoundTag> containers = drainChunkHolders(containerStash, pos);
            Map<BlockPos, CompoundTag> lecterns = drainChunkHolders(lecternStash, pos);
            prepareDrainedItems(containers); // scrub and on-sight map remap, exactly as the buffered drain does
            activeWriter.submitChunkRewrite(dimension, pos, onDisk -> {
                MergeTally blockTally = ContainerMerge.mergeChunkStash(containerSink, onDisk, pos,
                        containers);
                MergeTally lecternTally = ContainerMerge.mergeLecternChunkStash(lecternSink, onDisk,
                        pos, lecterns);
                blockContainersFailed += blockTally.failed() + lecternTally.failed();
                return blockTally.merged() + lecternTally.merged();
            });
        }
    }

    /** The distinct chunks the given container and lectern holder positions fall in, each listed once. */
    static Set<ChunkPos> residualHolderChunks(Set<BlockPos> containerPositions, Set<BlockPos> lecternPositions) {
        Set<ChunkPos> chunks = new LinkedHashSet<>();
        for (BlockPos pos : containerPositions) {
            chunks.add(new ChunkPos(pos));
        }
        for (BlockPos pos : lecternPositions) {
            chunks.add(new ChunkPos(pos));
        }
        return chunks;
    }

    /**
     * Pack at most one closed holder per tick to its gzip bytes, oldest first, skipping the open menu's
     * bound positions (still last-seen-wins overwritten). Without this the stash retains every
     * not-yet-flushed holder as a full tag tree, which a dense storage-room session grows to hundreds of
     * megabytes of heap; one holder per tick bounds the pack cost while still outpacing any human open rate.
     */
    private void compactClosedStashHolders() {
        if (!compactOneStashHolder(containerStash)) {
            compactOneStashHolder(lecternStash);
        }
    }

    private boolean compactOneStashHolder(Map<BlockPos, StashHolder> stash) {
        for (Map.Entry<BlockPos, StashHolder> entry : stash.entrySet()) {
            StashHolder holder = entry.getValue();
            if (!holder.shouldCompact() || isBoundOpen(entry.getKey().asLong())) {
                continue;
            }
            try {
                holder.compact();
                return true;
            } catch (IOException e) {
                // Unreachable in practice: the pack writes to a memory stream. The holder keeps its live
                // tree and retires itself from packing, so this warns once per holder and the pump moves on
                // to the next candidate rather than head-of-line blocking on a permanent failure.
                LOGGER.warn("failed to pack stashed container {}; it stays live in memory", entry.getKey(), e);
            }
        }
        return false;
    }

    /** Whether {@code posKey} is a bound position of the currently-open menu (either double-chest half). */
    private boolean isBoundOpen(long posKey) {
        OptionalLong bound = association.boundPos();
        if (bound.isPresent() && bound.getAsLong() == posKey) {
            return true;
        }
        OptionalLong secondary = association.boundSecondaryPos();
        return secondary.isPresent() && secondary.getAsLong() == posKey;
    }

    /**
     * How many bundled holders match a captured block entity at the same x/y/z <em>and</em> of the recorded
     * type. The same match the writer-side fold makes against the encoded tag (which preserves the snapshot's
     * block-entity set), computed here on main so the live HUD count stays incremental. The
     * type gate mirrors {@link ContainerMerge#recordedTypeMatches} so a Gate-1 skip cannot leave the count over
     * by one on a same-position block replacement.
     */
    private static int countCapturedHolders(ChunkSnapshotSource snapshot, Map<BlockPos, CompoundTag> holders) {
        int matched = 0;
        for (Map.Entry<BlockPos, CompoundTag> holder : holders.entrySet()) {
            for (CompoundTag blockEntity : snapshot.blockEntities()) {
                if (NbtMerge.isBlockEntityAt(blockEntity, holder.getKey())
                        && ContainerMerge.recordedTypeMatches(holder.getValue(), blockEntity)) {
                    matched++;
                    break;
                }
            }
        }
        return matched;
    }

    /**
     * Stream the accumulated entities: drain each flush-eligible entity-chunk to the {@code entities/} target,
     * the entity analog of the terrain keep-hot flush, so the buffer stays bounded as the player roams. Driven
     * by flush-eligibility, not by the terrain buffer, so an entity in an already-flushed chunk still drains.
     * The {@code allCaptured} privacy gate is enforced at accumulation, so every buffered entity is in a chunk
     * whose terrain we captured.
     */
    private void flushEntityBuffer(AsyncSaveWriter activeWriter, boolean all, int centerX, int centerZ,
            int keepHot) {
        if (entityBuffer.isEmpty()) {
            return;
        }
        prepareEntityContainers(); // scrub + map-remap any new vehicle holders once, before the merge drains them
        for (ChunkPos pos : entityBuffer.bufferedChunks()) {
            if (all || FlushPolicy.shouldFlush(pos.x, pos.z, centerX, centerZ, keepHot)) {
                flushEntityChunk(activeWriter, pos);
            }
        }
    }

    /** Drain one entity-chunk: build the envelope, fold in the vehicle containers, remap framed maps, submit. */
    private void flushEntityChunk(AsyncSaveWriter activeWriter, ChunkPos pos) {
        List<CompoundTag> tags = entityBuffer.drainChunk(pos);
        if (tags.isEmpty()) {
            return;
        }
        try {
            CompoundTag envelope = adapter.entitySink().encodeChunk(tags, pos);
            if (envelope == null) {
                // A null envelope drops the whole drained chunk; log it and count the loss by source so it
                // cannot read as written.
                LOGGER.warn("Skipping {} entities for chunk {} - the entity sink returned no envelope",
                        tags.size(), pos);
                countEntityFlushDrop(tags);
                return;
            }
            MergeTally entityTally = EntityContainerMerge.mergeEntityStash(adapter.containerSink(),
                    envelope, entityContainerStash);
            mergedEntityContainers += entityTally.merged();
            entityContainersFailed += entityTally.failed();
            MapArchive archive = this.mapArchive;
            if (archive != null) {
                remapEntityItems(envelope, archive);
            }
            activeWriter.submitEntity(targetDimension, pos, envelope);
            countEntitiesSubmitted(tags); // tally writes here, at successful submit, not at buffer time
        } catch (RuntimeException e) {
            LOGGER.warn("Skipping {} entities for chunk {} - encode/merge failed", tags.size(), pos, e);
            countEntityFlushDrop(tags);
        }
    }

    /** Tally each submitted entity to its write counter by the source recorded when it was buffered. */
    private void countEntitiesSubmitted(List<CompoundTag> tags) {
        for (CompoundTag tag : tags) {
            UUID uuid = EntityMerge.readUuid(tag);
            if (uuid == null) {
                continue; // every live-encoded tag carries a UUID; defensive, matches EntityContainerMerge
            }
            if (bufferedEntitySources.remove(uuid) == EntitySource.PRIMED) {
                primedEntitiesWritten++;
            } else {
                packetEntitiesWritten++;
            }
        }
    }

    /**
     * Count a whole entity-chunk lost during flush (its encode/merge threw, or the sink returned no envelope) by
     * the source of each drained entity, so the loss shows in the reconciliation rather than over-reported as
     * written. The drained tags are already removed from the buffer; the caller logs the chunk.
     */
    private void countEntityFlushDrop(List<CompoundTag> tags) {
        for (CompoundTag tag : tags) {
            UUID uuid = EntityMerge.readUuid(tag);
            if (uuid != null && bufferedEntitySources.remove(uuid) == EntitySource.PRIMED) {
                primeFlushDrops++;
            } else {
                reconstructFlushDrops++;
            }
        }
    }

    /**
     * Scrub the lodestone targets and on-sight map-remap each captured vehicle/animal container holder,
     * exactly once per holder (tracked by identity), before {@link EntityContainerMerge} folds it into
     * its entity tag, via the shared {@link #scrubAndRemapItems} sanitization.
     */
    private void prepareEntityContainers() {
        for (Map.Entry<UUID, CompoundTag> entry : entityContainerStash.entrySet()) {
            if (preparedEntityContainers.add(entry.getValue())) {
                scrubAndRemapItems(entry.getValue(), entry.getKey());
            }
        }
    }

    /**
     * Serialize one reconstructed entity to its standalone entity tag, reusing the per-band {@link EntitySink}:
     * encode a singleton chunk and lift the one element. Returns null for an entity the sink drops (a removed
     * entity, or a passenger that saves nested under its vehicle, not standalone) or one whose encode throws.
     */
    private @Nullable CompoundTag encodeSingleEntity(Entity entity, ChunkPos pos) {
        CompoundTag envelope;
        try {
            // Per-entity failure isolation, the per-chunk discipline (captureLoadedChunks / RegionChunkWriter): an
            // entity can carry state the vanilla save codec rejects, which we cannot always pre-sanitize (the
            // sink handles an unresolvable leash; other rejects remain). Skip that one entity rather than let it
            // crash the whole download. The entity is drained once, so there is no per-tick retry to suppress.
            envelope = adapter.entitySink().encodeChunk(List.of(entity), pos, registries, config.forceMobPersistence());
        } catch (RuntimeException e) {
            LOGGER.warn("skipping entity {} - capture failed", entity.getUUID(), e);
            return null;
        }
        if (envelope == null || !(envelope.get("Entities") instanceof ListTag entities) || entities.isEmpty()) {
            return null;
        }
        return entities.get(0) instanceof CompoundTag tag ? tag : null;
    }

    /**
     * Reconstruct and buffer the accumulated entities whose chunk is ready to write. An entity is held
     * in the packet accumulator independent of unload, then taken a whole chunk at a time as that chunk leaves
     * the keep-hot window; {@code force} drains every chunk at finish, ignoring eligibility and the budget. The
     * captured-chunk privacy gate is enforced here: an entity whose terrain we have not captured is left held (it
     * may still be captured), and at finish is dropped unwritten. The budget is checked per chunk, so
     * a drained chunk is always encoded whole and a spill defers the remaining chunks safely
     * (an entity cannot unload out from under the deferral). Runs on the main thread (it builds entities against
     * the live level).
     */
    private void promotePacketEntities(boolean force, int centerX, int centerZ, int keepHot) {
        EntityPacketCapture capture = this.packetCapture;
        if (capture == null) {
            return;
        }
        LongIterator chunkKeys = capture.chunks().iterator();
        while (chunkKeys.hasNext()) {
            long chunkKey = chunkKeys.nextLong();
            ChunkPos pos = new ChunkPos(chunkKey);
            boolean captured = allCaptured.contains(chunkKey);
            if (!force) {
                if (!FlushPolicy.shouldFlush(pos.x, pos.z, centerX, centerZ, keepHot)) {
                    continue; // still near the player: hold it, it has not left the keep-hot window yet
                }
                if (!captured) {
                    // The captured-chunk privacy gate: we never write an entity in a chunk whose terrain we have
                    // not captured, so hold it (it may be captured on a later tick, allCaptured persists) and drop
                    // it unwritten only at finish. This cannot grow into an unbounded uncaptured tail: vanilla
                    // broadcasts an entity only for a chunk already in the client tracking view, the same chunks
                    // terrain is sent for (ChunkMap.updatePlayer gates on isChunkTracked), so a packet arrives for
                    // an uncaptured chunk only transiently, while capture is budget-starved on a fast flight, and
                    // that self-heals once movement slows.
                    continue;
                }
                if (!hasEncodeBudget()) {
                    break; // budget spent; the accumulator holds the rest safely for a later tick
                }
            }
            if (captured) {
                promoteChunk(pos, capture.dropChunk(chunkKey));
            } else {
                droppedUncaptured += capture.dropChunk(chunkKey).size(); // finish-time drop, uncaptured
            }
        }
    }

    /**
     * Reconstruct one drained chunk's entities, wire the relationships that need sibling entities (passengers
     * nest under their vehicle, a leash links to its holder), then encode each root entity. Passengers and leash
     * holders are resolved within this chunk's batch by their int id: the accumulator re-homes a vehicle's riders
     * to its chunk so they drain here together, and an unresolved holder leaves the link unset (the entity
     * is still saved). A wired passenger saves nested in its vehicle's tag, so it is skipped standalone and is not
     * counted (it reaches disk inside the vehicle).
     */
    private void promoteChunk(ChunkPos pos,
            List<PacketEntity<ClientboundAddEntityPacket, SynchedEntityData.DataValue<?>, EquipmentEntry>> held) {
        List<Promoted> built = new ArrayList<>();
        Map<Integer, Entity> byId = new HashMap<>();
        for (PacketEntity<ClientboundAddEntityPacket, SynchedEntityData.DataValue<?>, EquipmentEntry> frame : held) {
            Entity entity = reconstructPacketEntity(frame);
            if (entity != null) {
                built.add(new Promoted(frame, entity));
                byId.put(frame.id(), entity);
            } else {
                createDrops++; // the typed entity could not be created
            }
        }
        for (Promoted promoted : built) {
            for (int riderId : promoted.frame().passengers()) {
                Entity rider = byId.get(riderId);
                if (rider != null) {
                    rider.startRiding(promoted.entity(), true, false); // the vehicle's save then nests the rider
                }
            }
            if (promoted.frame().leashHolderId() != 0 && promoted.entity() instanceof Leashable leashable) {
                Entity holder = byId.get(promoted.frame().leashHolderId());
                if (holder != null) {
                    leashable.setLeashedTo(holder, false); // saved as the holder's UUID, or a fence knot's block pos
                }
                // A holder in a different drained chunk is not resolved here (resolution is within this batch by
                // int id), so a cross-chunk leashed mob saves unleashed, the leash sibling of the
                // cross-chunk rider edge. The mob is still saved, only the link is lost.
            }
        }
        for (Promoted promoted : built) {
            Entity entity = promoted.entity();
            if (entity.isPassenger()) {
                nestedPassengers++; // saved nested in its vehicle's tag, a received spawn that is not a written root
                continue;
            }
            if (entity.shouldBeSaved()) {
                reportCounts.addEntity(promoted.frame().uuid()); // dedup-by-UUID
            }
            CompoundTag tag = encodeSingleEntity(entity, pos);
            if (tag != null) {
                entityBuffer.accumulate(promoted.frame().uuid(), pos, tag);
                bufferedEntitySources.put(promoted.frame().uuid(), EntitySource.RECONSTRUCTED); // counted at submit
            } else {
                reconstructEncodeDrops++; // encode threw or the sink dropped it
            }
        }
    }

    /** A drained entity paired with the entity reconstructed from it, for the in-batch relationship wiring. */
    private record Promoted(
            PacketEntity<ClientboundAddEntityPacket, SynchedEntityData.DataValue<?>, EquipmentEntry> frame,
            Entity entity) {}

    /**
     * Rebuild a live entity from its accumulated packet state, the way the client does on {@code AddEntity} then
     * the post-spawn packets: create the typed entity against the live level, apply the spawn packet (the spawn
     * position, rotation, and the data int such as a hanging facing), snap it to its last known position (the
     * accumulated move/teleport/position-sync, so a mob saves where it ended), assign the merged synced values,
     * and set the merged equipment per slot. Passengers and the leash are wired by {@link #promoteChunk} once the
     * sibling entities exist. The result is a fresh, never-removed entity {@link EntitySink} saves like any
     * other. Returns null if the type cannot create.
     */
    private @Nullable Entity reconstructPacketEntity(
            PacketEntity<ClientboundAddEntityPacket, SynchedEntityData.DataValue<?>, EquipmentEntry> frame) {
        EntityType<?> type = frame.spawn().getType();
        Entity entity = type.create(level, EntitySpawnReason.LOAD);
        if (entity == null) {
            return null;
        }
        entity.recreateFromPacket(frame.spawn());
        EntityPos pos = frame.pos();
        entity.snapTo(pos.x(), pos.y(), pos.z(), pos.yRot(), pos.xRot());
        List<SynchedEntityData.DataValue<?>> synced = frame.synced();
        if (!synced.isEmpty()) {
            entity.getEntityData().assignValues(synced);
        }
        if (entity instanceof LivingEntity living) {
            for (EquipmentEntry equipment : frame.equipment()) {
                living.setItemSlot(equipment.slot(), equipment.stack());
            }
        }
        return entity;
    }

    /**
     * Scrub and map remap a drained {@code "Items"} holder bundle (the open-time containers and the confirmed
     * place/insert holders) before it joins the writer-bound submit: a holder can carry a lodestone compass or a
     * filled map, and an un-remapped map id would collide with an archive id and render the wrong map.
     * Called only on holders that will merge, never on a still-stashed one, so the non-idempotent remap runs
     * exactly once per holder.
     */
    private void prepareDrainedItems(Map<BlockPos, CompoundTag> holders) {
        for (Map.Entry<BlockPos, CompoundTag> entry : holders.entrySet()) {
            scrubAndRemapItems(entry.getValue(), entry.getKey());
        }
    }

    /**
     * Scrub the lodestone targets and on-sight {@link MapArchive#remap} a captured container holder's
     * {@code "Items"}, the shared container sanitization the open-time, placed-container, and entity-container
     * paths run. {@link ItemLocationScrub} is null-safe and total, so the scrub cannot throw; the remap is
     * per-holder fail-soft, so a serialize bug renders that one map blank rather than aborting the flush.
     * {@code identifier} labels the holder in the warning.
     */
    private void scrubAndRemapItems(CompoundTag holder, Object identifier) {
        if (!config.saveLodestoneTargets()) {
            ItemLocationScrub.scrub(holder, "Items");
        }
        MapArchive archive = this.mapArchive;
        if (archive != null) {
            try {
                archive.remap(holder, "Items");
            } catch (RuntimeException e) {
                mapsRemapFailed++;
                LOGGER.warn("map remap failed for {}; its map renders blank", identifier, e);
            }
        }
    }

    /**
     * Tally each confirmed interaction-prediction merge to the dedup-correct report counter, the way open-time
     * merges tally, keyed by pos so each container counts once. A placed shulker, a jukebox disc, and a
     * beehive count here at confirm (flush) time, so their live count lags until the chunk roams out of the hot
     * window. A bookshelf is the exception: it is counted live at full-cycle ({@link #onBookshelfSlotCaptured})
     * and skipped here, so a partly-cycled shelf never counts.
     */
    private void tallyInteractionMerges(Set<BlockPos> items, Set<BlockPos> holders) {
        tallyInteractionPositions(items);
        tallyInteractionPositions(holders);
    }

    private void tallyInteractionPositions(Set<BlockPos> positions) {
        for (BlockPos pos : positions) {
            if (bookshelfSlots.containsKey(pos.asLong())) {
                continue; // a bookshelf counts live at full-cycle, never here on the any-slot confirm
            }
            reportCounts.addContainer("i:" + pos.asLong());
        }
    }

    /**
     * Remap (and on-sight serialize) the maps of each entity's displayed single {@code "Item"} in an encoded
     * entity-chunk tag: an item frame's framed map and a dropped item entity's map. Walks the post-1.17
     * {@code "Entities"} list; entities with no {@code "Item"} are skipped. Runs inside the per-chunk try.
     */
    private void remapEntityItems(CompoundTag entityChunkTag, MapArchive archive) {
        if (!(entityChunkTag.get("Entities") instanceof ListTag entities)) {
            return;
        }
        for (int i = 0; i < entities.size(); i++) {
            if (entities.get(i) instanceof CompoundTag entity && entity.get("Item") instanceof CompoundTag item) {
                try {
                    archive.remapItem(item);
                } catch (RuntimeException e) {
                    // Per-item fail-soft, the scrubAndRemapItems discipline: a single bad
                    // framed/dropped map item renders blank rather than throwing out of flushEntityChunk
                    // and losing the whole already-drained entity-chunk.
                    mapsRemapFailed++;
                    LOGGER.warn("map remap failed for entity {}; its map renders blank", EntityMerge.readUuid(entity),
                            e);
                }
            }
        }
    }

    /** Report the background save's outcome to the player (called on the main thread, once, when it completes). */
    private void report(AsyncSaveWriter.SaveResult result) {
        if (result.failed()) {
            reportSaveFailure(result.error());
            return;
        }
        // Fallback to the writer-thread finalizer's completion write; idempotent, so at-most-once. Carries the
        // same soft tally so a fallback write stamps the same clean-or-partial status the finalizer would.
        writeReportCompletion(result.chunksFailed(), result.entityChunksFailed());
        int failed = failedWriteCount(result.chunksFailed(), result.entityChunksFailed());
        boolean partial = failed > 0;
        // The chat figures are the dedup'd counts the HUD and downloads screen show: the distinct captured-chunk
        // total, not the writer's new-plus-re-captured write tally, which double-counts a chunk written once then
        // re-flushed on a revisit. The merge fold below stays log-only diagnostics (it overcounts).
        int distinctChunks = totalCapturedChunks();
        int containers = mergedContainers + mergedEntityContainers + result.mergedContainers();
        if (config.showChatMessages()) {
            bridge.sendChat(ChatCopy.downloaded(saveName, distinctChunks,
                    reportCounts.entityCount(), reportCounts.containerCount(), Wdl.elapsedMillis()));
            if (partial) {
                bridge.sendChat(ChatCopy.downloadIncomplete(failed));
            }
            Path saveFolder = Minecraft.getInstance().getLevelSource().getBaseDir().resolve(saveName)
                    .toAbsolutePath();
            bridge.sendChat(ChatCopy.savedTo(saveName, saveFolder.toString()));
        }
        LOGGER.info("saved {} chunks ({} new, {} re-captured, {} failed), {} entity-chunks ({} failed, "
                + "{} carried forward on re-flush), {} containers, {} lecterns to {}", result.chunksWritten(),
                result.chunksNew(), result.chunksRecaptured(), result.chunksFailed(),
                result.entityChunksWritten(), result.entityChunksFailed(), result.entitiesCarriedForward(),
                containers, mergedLecterns, saveName);
        // The destination the toast names is the export zip when one was actually written (the shareable copy),
        // else the openable folder; zipFileName is null on a zip failure, so the toast never names a missing zip.
        String zipFileName = result.zipFileName();
        ToastCopy toast;
        if (partial && zipFileName != null) {
            toast = ToastCopy.partial(config.showToasts(), distinctChunks, Wdl.elapsedMillis(), zipFileName, true);
        } else if (partial) {
            toast = ToastCopy.partial(config.showToasts(), distinctChunks, Wdl.elapsedMillis(), saveName, false);
        } else if (zipFileName != null) {
            toast = ToastCopy.completionZip(config.showToasts(), distinctChunks, Wdl.elapsedMillis(), zipFileName);
        } else {
            toast = ToastCopy.completion(config.showToasts(), distinctChunks, Wdl.elapsedMillis(), saveName);
        }
        if (toast != null) {
            bridge.sendToast(toast);
        }
    }

    /** Surface a failed save in chat, the log, and the error toast, all carrying the same message. */
    private void reportSaveFailure(@Nullable Throwable error) {
        SaveFailureReason reason = SaveFailureComposer.describe(error);
        bridge.sendChat(ChatCopy.saveFailed(reason)); // an error is never suppressed by showChatMessages
        LOGGER.error("save failed", error);
        ToastCopy toast = ToastCopy.error(config.showToasts(), reason);
        if (toast != null) {
            bridge.sendToast(toast);
        }
    }

    private static void closeQuietly(AutoCloseable resource) {
        try {
            resource.close();
        } catch (Exception e) {
            LOGGER.warn("failed to close the world save access", e);
        }
    }

    /**
     * Stamp the download report's identity and settings diff into the save folder before the save
     * begins, marking the folder as wdl-managed. Runs once at world-open ({@link #ensureWriter}); the store is
     * fail-soft, so a report write failure never blocks the save.
     */
    private void beginReport(Minecraft minecraft, Path saveRoot) {
        DownloadIdentity identity = buildReportIdentity(minecraft);
        ReportEnvironment environment = buildReportEnvironment(minecraft);
        this.reportRoot = saveRoot;
        this.reportIdentity = identity;
        this.reportEnvironment = environment;
        report.begin(saveRoot, identity, environment, config.nonDefaultSettings());
    }

    /** Read the MC-side environment facts (server brand, sim distance, dimension, MC + mod version). */
    private ReportEnvironment buildReportEnvironment(Minecraft minecraft) {
        String brand = "";
        LocalPlayer player = minecraft.player;
        if (player != null && player.connection.serverBrand() != null) {
            brand = player.connection.serverBrand();
        }
        return new ReportEnvironment(brand, level.getServerSimulationDistance(),
                targetDimension.identifier().toString(), Wdl.mcVersion(), bridge.modVersion());
    }

    /** Read the few MC-side identity facts (downloader, source, loader) into the MC-free report identity. */
    private DownloadIdentity buildReportIdentity(Minecraft minecraft) {
        String downloaderName = "";
        String downloaderUuid = "";
        LocalPlayer player = minecraft.player;
        if (player != null) {
            downloaderName = player.getGameProfile().name();
            downloaderUuid = player.getGameProfile().id().toString();
        }
        String address = "";
        String sourceName = "";
        String motd = "";
        String sourceKind = "unidentified";
        ServerData server = minecraft.getCurrentServer();
        if (server != null) {
            address = server.ip;
            sourceName = server.name;
            motd = server.motd.getString();
            sourceKind = "";
        }
        String worldName = target.worldName();
        String downloadName = worldName != null ? worldName : "";
        return new DownloadIdentity(UUID.randomUUID().toString(), Instant.now().truncatedTo(ChronoUnit.SECONDS),
                downloaderName, downloaderUuid, address, sourceName, motd, bridge.loaderName(),
                bridge.loaderVersion(), downloadName, sourceKind);
    }

    /**
     * Freeze the chunk, entity, and container counts at the end-of-capture moment into {@link
     * #pendingReport}; the player count is settled later in {@link #writeReportCompletion}, since it depends on
     * the player write having succeeded. The container and entity counts were accumulated during capture; the
     * chunks are fed here from the retained position set.
     */
    private void prepareReportCompletion() {
        Path root = reportRoot;
        DownloadIdentity identity = reportIdentity;
        ReportEnvironment environment = reportEnvironment;
        if (root == null || identity == null || environment == null) {
            return; // the report never began (defensive: ensureWriter stamps it before finish reaches here)
        }
        // Build the per-dimension breakdown straight from the already-deduped position sets: each dimension
        // keeps its own ResourceKey identity and its own count, so a shared packed position in two dimensions
        // counts once in each, as it should.
        List<DimensionChunks> dimensions = new ArrayList<>();
        int chunkTotal = 0;
        for (Map.Entry<ResourceKey<Level>, LongOpenHashSet> dimension : capturedByDimension.entrySet()) {
            int chunks = dimension.getValue().size();
            dimensions.add(new DimensionChunks(dimension.getKey().identifier().toString(), chunks));
            chunkTotal += chunks;
        }
        this.pendingReport = new PendingReport(root, identity, environment,
                config.nonDefaultSettings(), Instant.now().truncatedTo(ChronoUnit.SECONDS),
                chunkTotal, reportCounts.entityCount(), reportCounts.containerCount(), dimensions);
    }

    /**
     * Write the download report's completion record once, the authoritative finish marker. Reachable from
     * the writer-thread finalizer (the clean-finish path) and again from the main-thread {@link #report}
     * fallback; {@link DownloadReportStore#complete} is idempotent and fail-soft, so exactly one record results
     * and a report write failure never corrupts the save. The player count is settled here because it depends
     * on the player tag having been written.
     */
    private void writeReportCompletion(int chunksFailed, int entityChunksFailed) {
        PendingReport pending = pendingReport;
        if (pending == null) {
            return; // nothing began, or finish() returned early before freezing the counts
        }
        WorldIconWriter.write(pending.saveRoot(), reportIconBytes); // bytes were snapshotted on the main thread
        int players = capturedPlayer != null ? 1 : 0;
        boolean clean = !isPartialSave(chunksFailed, entityChunksFailed);
        report.complete(pending.saveRoot(), pending.identity(), pending.environment(), pending.settings(),
                pending.finishedAt(), new DownloadCounts(pending.chunks(), pending.entities(), pending.containers(),
                        players, pending.dimensions()),
                clean);
    }

    /**
     * Whether this download lost anything to a soft failure, so the finish is partial rather than clean. Covers
     * the whole loss class: the writer's chunk and entity-chunk tally (from the finalize step or {@link
     * AsyncSaveWriter.SaveResult}), plus the session fields the main-thread fail-soft catches accrue (map writes
     * and remaps, block and vehicle container merges, unrecovered opened vehicles, structural entity drops). The
     * returned count sums heterogeneous units, honest only as a rough magnitude; the log carries the breakdown.
     */
    private boolean isPartialSave(int chunksFailed, int entityChunksFailed) {
        return failedWriteCount(chunksFailed, entityChunksFailed) > 0;
    }

    private int failedWriteCount(int chunksFailed, int entityChunksFailed) {
        return chunksFailed + entityChunksFailed + mapsFailed + mapsRemapFailed
                + blockContainersFailed + entityContainersFailed
                + containerVehiclesLost + structuralEntitiesLost;
    }

    /** The completion inputs frozen at end-of-capture, immutable so they cross to the writer thread safely. */
    private record PendingReport(Path saveRoot, DownloadIdentity identity, ReportEnvironment environment,
            Map<String, String> settings, Instant finishedAt, int chunks, int entities, int containers,
            List<DimensionChunks> dimensions) {}
}
