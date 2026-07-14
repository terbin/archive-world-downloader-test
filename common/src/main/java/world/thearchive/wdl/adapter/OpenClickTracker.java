package world.thearchive.wdl.adapter;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.OpenClickIntent;

/**
 * The MC-typed, loader-agnostic observer of the local player's right-clicks, so a container menu that opens a
 * beat later binds to the block or entity the player actually CLICKED rather than to the live crosshair. The
 * open-screen packet carries no target and arrives asynchronously; until it does, no screen is open, so the
 * camera is not frozen and the crosshair keeps tracking the view. A player who nudges their aim while the
 * container opens would otherwise have the open-time bind read a drifted crosshair, mis-binding the menu or
 * dropping it. This latches the clicked target.
 *
 * <p>Mirrors {@link InteractionCapture} and {@link EntityPacketCapture}: a connection-scoped
 * {@code static volatile} publication point the per-loader use hooks resolve (the hooks have no session
 * reference), {@code null} when no download is running so the hooks no-op. The pure decision (freshness plus
 * take-once) lives in {@link OpenClickIntent}; this holds only the MC glue, the clicked entity reference the
 * bind needs and a tick clock the session advances, the way {@link ContainerAssociation} keeps the bound
 * entity UUID in the adapter. Created only when container capture is on, the same as the bind path it feeds.
 */
public final class OpenClickTracker {
    /**
     * The freshness window in ticks (about two seconds): long enough to cover a laggy open round trip, while
     * take-once in {@link OpenClickIntent} bounds any stale-click leak (a click that opened nothing) to at
     * most one later open, which the bind's own slot-count guard then drops unless the sizes coincide.
     */
    private static final long FRESH_WINDOW_TICKS = 40L;

    private static volatile @Nullable OpenClickTracker active;

    private final OpenClickIntent intent = new OpenClickIntent(FRESH_WINDOW_TICKS);
    private long currentTick;
    private @Nullable Entity clickedEntity;

    static void activate(OpenClickTracker tracker) {
        active = tracker;
    }

    static void deactivate(OpenClickTracker tracker) {
        if (active == tracker) {
            active = null;
        }
    }

    /** Observe one local-player right-click on a block, or no-op when no download is active or it is not local. */
    public static void dispatchUseBlock(Player player, Level level, BlockHitResult hit) {
        OpenClickTracker tracker = active;
        if (tracker != null && level.isClientSide() && player == Minecraft.getInstance().player) {
            tracker.intent.recordBlockClick(hit.getBlockPos().asLong(), tracker.currentTick);
        }
    }

    /** Observe one local-player right-click on an entity, or no-op when no download is active or it is not local. */
    public static void dispatchUseEntity(Player player, Level level, Entity entity) {
        OpenClickTracker tracker = active;
        if (tracker != null && level.isClientSide() && player == Minecraft.getInstance().player) {
            tracker.clickedEntity = entity;
            tracker.intent.recordEntityClick(tracker.currentTick);
        }
    }

    /** Advance the tick clock the freshness window measures against; the session calls this once per capture tick. */
    void tick() {
        currentTick++;
    }

    /**
     * Take the pending click if it is fresh: BLOCK exposes {@link #resolvedBlockPosKey}, ENTITY exposes
     * {@link #clickedEntity}.
     */
    OpenClickIntent.Target resolve() {
        return intent.resolve(currentTick);
    }

    /** The clicked block pos, meaningful only immediately after {@link #resolve} returned BLOCK. */
    long resolvedBlockPosKey() {
        return intent.blockPosKey();
    }

    /** The clicked entity, meaningful only immediately after {@link #resolve} returned ENTITY. */
    @Nullable
    Entity clickedEntity() {
        return clickedEntity;
    }

    /** Drop any pending click and clicked entity on a dimension rebind, so an old pos cannot seed a new open. */
    void reset() {
        intent.clear();
        clickedEntity = null;
    }
}
