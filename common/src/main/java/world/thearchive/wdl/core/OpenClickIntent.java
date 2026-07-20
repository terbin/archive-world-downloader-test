package world.thearchive.wdl.core;

/**
 * Remembers the block or entity the local player last right-clicked, so a container menu that opens a beat
 * later binds to that CLICKED target rather than to the live crosshair. Between the click and the menu
 * appearing there is no open screen, so the camera is not frozen and the crosshair keeps tracking the view;
 * a player who nudges their aim while the container opens would otherwise bind the menu to whatever the
 * crosshair drifted onto, or drop it. This latches the click and hands it to the open-time bind.
 *
 * <p>MC-free by construction: it names no {@code net.minecraft.*} type and works on a packed
 * {@code BlockPos.asLong()} plus a tick, so it unit-tests with hand-fed ticks and ports across era-bands.
 * The clicked entity reference for an {@link Target#ENTITY} intent lives in the adapter, the way
 * {@link ContainerAssociation} keeps the bound entity UUID there; only the kind and freshness are decided
 * here. Two rules keep it conservative: a click older than the window is stale (the open it would have
 * seeded never arrived, so fall back to the live hit result), and {@link #resolve} consumes the click so one
 * click seeds at most one bind. A later click overwrites an earlier one, matching the one-menu-at-a-time
 * reality.
 */
public final class OpenClickIntent {
    /** Which target the pending click was on, or {@link #NONE} when there is no fresh unconsumed click. */
    public enum Target {
        NONE,
        BLOCK,
        ENTITY
    }

    private final long windowTicks;
    private Target pending = Target.NONE;
    private long blockPosKey;
    private long clickTick;

    public OpenClickIntent(long windowTicks) {
        this.windowTicks = windowTicks;
    }

    /** Record a right-click on the block at {@code blockPosKey} on {@code tick}; overwrites any earlier click. */
    public void recordBlockClick(long blockPosKey, long tick) {
        this.pending = Target.BLOCK;
        this.blockPosKey = blockPosKey;
        this.clickTick = tick;
    }

    /**
     * Record a right-click on an entity on {@code tick}, overwriting any earlier click; the clicked entity
     * itself is the adapter's.
     */
    public void recordEntityClick(long tick) {
        this.pending = Target.ENTITY;
        this.clickTick = tick;
    }

    /**
     * Take the pending click if it is fresh at {@code nowTick}, returning its kind; a stale or absent click
     * returns {@link Target#NONE}. Consumes the click either way, so a click seeds at most one open and a
     * stale one cannot resurrect. When this returns {@link Target#BLOCK}, {@link #blockPosKey} is the clicked
     * block pos.
     */
    public Target resolve(long nowTick) {
        Target resolved = pending != Target.NONE && nowTick - clickTick <= windowTicks ? pending : Target.NONE;
        pending = Target.NONE;
        return resolved;
    }

    /** The clicked block pos, meaningful only immediately after {@link #resolve} returned {@link Target#BLOCK}. */
    public long blockPosKey() {
        return blockPosKey;
    }

    /** Drop any pending click without acting on it, so a following {@link #resolve} is {@link Target#NONE}. */
    public void clear() {
        pending = Target.NONE;
    }
}
