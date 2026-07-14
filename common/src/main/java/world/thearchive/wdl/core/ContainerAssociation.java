package world.thearchive.wdl.core;

import java.util.OptionalLong;

/**
 * The container-association guard: decides which block a freshly-opened container menu
 * belongs to. The open-screen packet carries no block position, so the adapter infers the block from the
 * client's hit result at open time and feeds this guard the resulting primitives; the guard binds only on
 * a high-confidence single-block match and DROPS every uncertain case. Mis-binding is the one failure that
 * corrupts the archive (the wrong block's items), so the rule is deliberately conservative: an empty
 * container is correct, a wrong one is not.
 *
 * <p>MC-free by construction: it names no {@code net.minecraft.*} type (CI-enforced by
 * {@code :common:checkCoreImports}) and works only on a packed {@code BlockPos} long plus slot counts and a
 * flag, so it unit-tests with hand-fed events and ports byte-identically across era-bands. The live
 * extraction of these signals (the hit result, the menu's block-slot count, the block's container size) is
 * MC-typed, lives in the adapter. It is a tiny state machine: a
 * confident {@link #open} binds, a close or an uncertain open unbinds, and {@link #boundPos} reflects the
 * live binding the adapter stashes against.
 */
public final class ContainerAssociation {
    /** Which recognition axis bound the live menu, so the stash-time dispatch need not re-derive it. */
    public enum BindKind {
        CONTAINER,
        ENDER,
        LECTERN,
        ENTITY,
        CHESTED_ANIMAL,
        DOUBLE_CHEST
    }

    private boolean bound;
    private long boundPosKey;
    private long boundSecondaryPosKey;
    private BindKind boundKind = BindKind.CONTAINER;

    /**
     * Decide the binding for a freshly-opened, non-player container menu and remember it. BIND to
     * {@code blockPosKey} only when the player is looking at a block whose own single-block storage
     * container has the SAME number of slots as the menu; otherwise DROP and clear any prior binding.
     *
     * <p>Why slot counts and not container identity: the CLIENT builds a container menu from its
     * {@code MenuType} with a generic {@code SimpleContainer} (it never sees the block's real
     * {@code BlockEntity} or, for a double chest, the {@code CompoundContainer}), so the only reliable
     * client signal that the menu belongs to this one block is that its block-slot count matches the
     * block's own container size. A double chest is a 54-slot menu over a 27-slot block half -> mismatch
     * -> dropped. A block with no storage (a non-container block, or an ender chest whose contents are
     * per-player) reports {@code blockContainerSize == 0} -> dropped.
     *
     * @param lookingAtBlock     the client's hit result is a real block hit (not an entity hit or a miss).
     *                           False for chest minecarts/boats (entity hit) and for menus opened while not
     *                           aimed at a block
     * @param blockPosKey        the packed {@code BlockPos.asLong()} of that block
     * @param menuSlotCount      the menu's block-slot count (its non-player slots)
     * @param blockContainerSize the looked-at block's own container size, or 0 if it has no block storage
     * @return the bound pos key, or {@link OptionalLong#empty()} when the open is dropped
     */
    public OptionalLong open(boolean lookingAtBlock, long blockPosKey, int menuSlotCount, int blockContainerSize) {
        if (lookingAtBlock && blockContainerSize > 0 && menuSlotCount == blockContainerSize) {
            bound = true;
            boundPosKey = blockPosKey;
            boundKind = BindKind.CONTAINER;
            return OptionalLong.of(blockPosKey);
        }
        bound = false;
        return OptionalLong.empty();
    }

    /**
     * Decide the binding for a freshly-opened lectern menu and remember it. The lectern sibling of
     * {@link #open}: a {@code LecternMenu} is a fixed 1-slot lectern-specific menu (no double-lectern, no
     * {@code CompoundContainer}), so there is no slot-count subtlety: a lectern menu over a lectern block
     * the player is looking at is already a confident single-block match. BIND to {@code blockPosKey} only
     * on that confident pair; otherwise DROP and clear any prior binding.
     *
     * @param lookingAtBlock the client's hit result is a real block hit (not an entity hit or a miss)
     * @param blockPosKey    the packed {@code BlockPos.asLong()} of that block
     * @param blockIsLectern the looked-at block's block entity is a lectern
     * @return the bound pos key, or {@link OptionalLong#empty()} when the open is dropped
     */
    public OptionalLong openLectern(boolean lookingAtBlock, long blockPosKey, boolean blockIsLectern) {
        if (lookingAtBlock && blockIsLectern) {
            bound = true;
            boundPosKey = blockPosKey;
            boundKind = BindKind.LECTERN;
            return OptionalLong.of(blockPosKey);
        }
        bound = false;
        return OptionalLong.empty();
    }

    /**
     * Decide the binding for a freshly-opened ender-chest menu and remember it. The ender sibling of
     * {@link #open}: an ender chest reports {@code blockContainerSize == 0} (its block entity is not a
     * {@code BaseContainerBlockEntity}), so the size-match {@link #open} can never bind it. An ender chest
     * and a single chest are both a 27-slot chest menu, so the menu type alone is ambiguous; the looked-at
     * block's block entity being an ender chest is the discriminator. BIND to {@code blockPosKey} only on
     * that confident triple; otherwise DROP and clear any prior binding. (The bound contents are the
     * player's global ender inventory, so the pos is only the open-while-looking signal; the stash merges
     * into the player tag, not this block.)
     *
     * @param lookingAtBlock    the client's hit result is a real block hit (not an entity hit or a miss)
     * @param blockPosKey       the packed {@code BlockPos.asLong()} of that block
     * @param menuIsChest       the open menu is a (27-slot) chest menu. True at the live call site; the false
     *                          case exists only so the negative is unit-testable
     * @param blockIsEnderChest the looked-at block's block entity is an ender chest
     * @return the bound pos key, or {@link OptionalLong#empty()} when the open is dropped
     */
    public OptionalLong openEnderChest(boolean lookingAtBlock, long blockPosKey, boolean menuIsChest,
            boolean blockIsEnderChest) {
        if (lookingAtBlock && menuIsChest && blockIsEnderChest) {
            bound = true;
            boundPosKey = blockPosKey;
            boundKind = BindKind.ENDER;
            return OptionalLong.of(blockPosKey);
        }
        bound = false;
        return OptionalLong.empty();
    }

    /**
     * Decide the binding for a freshly-opened container-vehicle menu and remember it. The entity sibling of
     * {@link #open}: a chest minecart, hopper minecart, chest boat, or chest raft is recognised by the player
     * looking at a container-vehicle entity whose own container size matches the menu's block-slot count.
     * BIND only on that triple; otherwise DROP and clear any prior binding. Unlike the block siblings there is
     * no block pos: the bind target (the entity UUID) lives in the adapter, so this returns a plain
     * bound/dropped flag and {@link #boundPos} carries only the "a menu is bound" signal (its long, 0, is
     * unused for {@link BindKind#ENTITY}, as the ender pos is unused by the ender stash). The slot-count match
     * is the same mis-bind guard the block path uses (a hopper minecart is 5, the chest vehicles are 27).
     *
     * @param lookingAtEntity          the client's hit result is an entity hit (not a block hit or a miss)
     * @param entityIsContainerVehicle the looked-at entity is a container vehicle (a {@code ContainerEntity})
     * @param menuSlotCount            the menu's block-slot count (its non-player slots)
     * @param entityContainerSize      the looked-at vehicle's own container size, or 0 if none
     * @return whether the open bound to the entity; {@code false} when it is dropped
     */
    public boolean openEntityContainer(boolean lookingAtEntity, boolean entityIsContainerVehicle,
            int menuSlotCount, int entityContainerSize) {
        if (lookingAtEntity && entityIsContainerVehicle && entityContainerSize > 0
                && menuSlotCount == entityContainerSize) {
            bound = true;
            boundPosKey = 0L; // unused for ENTITY; the bind target (UUID) is the adapter's
            boundKind = BindKind.ENTITY;
            return true;
        }
        bound = false;
        return false;
    }

    /**
     * Decide the binding for a freshly-opened chested-animal (horse) menu and remember it. The chested-animal
     * sibling of {@link #openEntityContainer}: a donkey, mule, llama, or trader llama is recognised by the
     * player looking at (or riding) an {@code AbstractChestedHorse} whose own chest size matches the menu's
     * CHEST-slot count. BIND only on that quad; otherwise DROP and clear any prior binding. Like the entity
     * sibling there is no block pos: the bind target (the entity UUID) lives in the adapter, so this returns a
     * plain bound/dropped flag and {@link #boundPos} carries only the "a menu is bound" signal (its long, 0, is
     * unused for {@link BindKind#CHESTED_ANIMAL}). It earns its own kind rather than reusing
     * {@link BindKind#ENTITY} because the chest-only lift differs from the block/vehicle lift and the stash
     * dispatches by kind. The {@code menuChestSlotCount == entityChestSize} match is the same mis-bind guard the
     * block and vehicle paths use; a chestless donkey or plain horse/camel reports {@code entityChestSize == 0}
     * and drops.
     *
     * @param atAnimal              the client is looking at, or riding, an entity (the bind candidate)
     * @param entityIsChestedAnimal that entity is a chested animal (an {@code AbstractChestedHorse})
     * @param menuChestSlotCount    the open menu's chest-slot count (its non-player slots past the saddle/body)
     * @param entityChestSize       the animal's own chest size ({@code getInventoryColumns() * 3}), or 0 if none
     * @return whether the open bound to the animal; {@code false} when it is dropped
     */
    public boolean openChestedAnimal(boolean atAnimal, boolean entityIsChestedAnimal, int menuChestSlotCount,
            int entityChestSize) {
        if (atAnimal && entityIsChestedAnimal && entityChestSize > 0 && menuChestSlotCount == entityChestSize) {
            bound = true;
            boundPosKey = 0L; // unused for CHESTED_ANIMAL; the bind target (UUID) is the adapter's
            boundKind = BindKind.CHESTED_ANIMAL;
            return true;
        }
        bound = false;
        return false;
    }

    /**
     * Decide the binding for a freshly-opened, 54-slot double-chest menu and remember it. The double-chest
     * sibling of {@link #open}: a large chest opens a 54-slot menu over a {@code CompoundContainer} of two
     * 27-slot chest halves, which the single-block {@link #open} drops on the 54-vs-27 size mismatch (it would
     * mis-merge a 54 menu into a 27 block half). BIND only when the player is looking at a double-chest half,
     * the partner resolved to a chest, and the menu's block-slot count equals the SUM of both halves' container
     * sizes (the size-match guard, summed: 54 == 27 + 27); otherwise DROP and clear any prior binding.
     *
     * <p>The two halves are stored in MENU-SLOT order so the stash can split the 54 menu slots 27/27 onto the
     * right two positions. The {@code CompoundContainer} is always {@code (RIGHT, LEFT)}, so menu slots
     * {@code 0..n/2} belong to the RIGHT-typed half: {@link #boundPos} is set to the first/RIGHT half and
     * {@link #boundSecondaryPos} to the second/LEFT half, independent of which half the player looked at. The
     * adapter passes which looked-at half is the RIGHT one via {@code lookingAtRightHalf}, so the load-bearing
     * left/right ordering is decided here, MC-free and unit-testable.
     *
     * @param lookingAtBlock        the client's hit result is a real block hit (not an entity hit or a miss)
     * @param lookingAtRightHalf    the looked-at half is the RIGHT-typed chest (so it is the first half, slots
     *                              {@code 0..n/2}); false when the looked-at half is the LEFT-typed chest
     * @param lookedAtPosKey        the packed {@code BlockPos.asLong()} of the looked-at half
     * @param partnerPosKey         the packed {@code BlockPos.asLong()} of the other (connected) half
     * @param menuSlotCount         the menu's block-slot count (its non-player slots), 54 for a real double open
     * @param combinedContainerSize the sum of both halves' container sizes, or less if the partner did not
     *                              resolve to a chest
     * @return whether the open bound to the double chest; {@code false} when it is dropped
     */
    public boolean openDoubleChest(boolean lookingAtBlock, boolean lookingAtRightHalf, long lookedAtPosKey,
            long partnerPosKey, int menuSlotCount, int combinedContainerSize) {
        if (lookingAtBlock && combinedContainerSize > 0 && menuSlotCount == combinedContainerSize) {
            bound = true;
            boundPosKey = lookingAtRightHalf ? lookedAtPosKey : partnerPosKey; // first half = RIGHT
            boundSecondaryPosKey = lookingAtRightHalf ? partnerPosKey : lookedAtPosKey; // second half = LEFT
            boundKind = BindKind.DOUBLE_CHEST;
            return true;
        }
        bound = false;
        return false;
    }

    /**
     * The second-half block pos key the live double-chest menu is bound to (the LEFT-typed half, menu slots
     * {@code n/2..n}), or empty if none is open, it was dropped, or the binding is not a double chest. Only
     * meaningful for {@link BindKind#DOUBLE_CHEST}; {@link #boundPos} carries the first/RIGHT half.
     */
    public OptionalLong boundSecondaryPos() {
        return bound && boundKind == BindKind.DOUBLE_CHEST ? OptionalLong.of(boundSecondaryPosKey)
                : OptionalLong.empty();
    }

    /** The block pos key the currently-open menu is bound to, or empty if none is open / it was dropped. */
    public OptionalLong boundPos() {
        return bound ? OptionalLong.of(boundPosKey) : OptionalLong.empty();
    }

    /** Which axis bound the live menu (only meaningful while {@link #boundPos} is present). */
    public BindKind boundKind() {
        return boundKind;
    }

    /** The menu closed (or a different one is about to open): clear any binding. */
    public void close() {
        bound = false;
    }
}
