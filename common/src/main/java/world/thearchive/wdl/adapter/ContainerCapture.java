package world.thearchive.wdl.adapter;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.HorseInventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.OpenClickIntent;

/**
 * The MC-typed recognize-and-lift for an open container menu: given the open menu, the local player, and the
 * clicked target, decide what the container is (single chest, ender chest, double chest, chested animal, or
 * container vehicle) and lift its synthetic client slots into an {@code "Items"} holder. Pure decision and
 * serialization, carrying no capture state: {@link LiveCaptureSession} owns the per-tick orchestration, the
 * {@code ContainerAssociation} bind, and the stash and outline state, and calls in here for recognition and
 * the slot lift.
 *
 * <p>Package-private, the analog of {@link MenuChangeTracker}; the {@code *Capture} siblings
 * ({@link EntityPacketCapture}, {@link InteractionCapture}) are public only because per-loader code reaches
 * them across packages, which does not apply here. Main-thread only, like the rest of capture.
 */
final class ContainerCapture {
    // The chest slots in a horse menu start at this menu index: slot 0 is the saddle and slot 1 is the
    // body-armor on every band (the AbstractMountInventoryMenu.SLOT_INVENTORY_START / 1.21.4
    // HorseInventoryMenu.SLOT_HORSE_INVENTORY_START invariant), so the chest is the non-player slots from here on.
    private static final int SLOT_INVENTORY_START = 2;

    private final VersionAdapter adapter;
    private final RegistryAccess registries;
    private final @Nullable OpenClickTracker openClickTracker;

    ContainerCapture(VersionAdapter adapter, RegistryAccess registries, @Nullable OpenClickTracker openClickTracker) {
        this.adapter = adapter;
        this.registries = registries;
        this.openClickTracker = openClickTracker;
    }

    /**
     * The target a freshly-opened container menu belongs to: the block or entity the player CLICKED if a fresh
     * click seeded this open, else the live crosshair. The clicked target is the fix for open-time drift (the
     * crosshair keeps moving until the menu freezes the camera); the crosshair fallback keeps the click-less
     * opens working (a chested animal opened with the inventory key while riding fires no use event).
     */
    OpenTarget resolveOpenTarget(Minecraft minecraft) {
        OpenClickTracker tracker = this.openClickTracker;
        if (tracker != null) {
            OpenClickIntent.Target resolved = tracker.resolve();
            if (resolved == OpenClickIntent.Target.BLOCK) {
                return new OpenTarget(BlockPos.of(tracker.resolvedBlockPosKey()), null);
            }
            if (resolved == OpenClickIntent.Target.ENTITY) {
                return new OpenTarget(null, tracker.clickedEntity());
            }
        }
        HitResult hit = minecraft.hitResult;
        if (hit instanceof BlockHitResult blockHit && blockHit.getType() == HitResult.Type.BLOCK) {
            return new OpenTarget(blockHit.getBlockPos().immutable(), null);
        }
        if (hit instanceof EntityHitResult entityHit && entityHit.getType() == HitResult.Type.ENTITY) {
            return new OpenTarget(null, entityHit.getEntity());
        }
        return new OpenTarget(null, null);
    }

    /** The block or entity a freshly-opened container menu belongs to; at most one is non-null. */
    record OpenTarget(@Nullable BlockPos block, @Nullable Entity entity) {}

    /** Whether the open target is a block whose block entity is an ender chest (the ender discriminator). */
    boolean isEnderChestAt(ClientLevel level, @Nullable BlockPos target) {
        return target != null && level.getBlockEntity(target) instanceof EnderChestBlockEntity;
    }

    /**
     * Whether this is a genuine double-chest open: a six-row (54-slot) {@link ChestMenu} opened over an open
     * target that is one half of a double chest. The double discriminator. The six-row gate is the cheap
     * "this is a 54 open" signal; it also rejects any sub-54 {@code ChestMenu} seen while the client still renders
     * a double half during a transient block-state / menu-open sync race (which the sum guard would otherwise
     * claim then drop, silently losing it) so that a 27-slot menu falls through to the single-block container
     * bind instead. The helper checks the menu type itself, so the dispatch needs no second {@code instanceof}.
     */
    boolean isDoubleChestOpen(ClientLevel level, AbstractContainerMenu menu, @Nullable BlockPos target) {
        return menu instanceof ChestMenu chestMenu && chestMenu.getRowCount() == 6
                && isDoubleChestHalfAt(level, target);
    }

    /** Whether the open target is a block that is one half of a double chest (the double discriminator). */
    private boolean isDoubleChestHalfAt(ClientLevel level, @Nullable BlockPos target) {
        if (target == null) {
            return false;
        }
        BlockState state = level.getBlockState(target);
        return level.getBlockEntity(target) instanceof ChestBlockEntity
                && state.hasProperty(ChestBlock.TYPE) && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE;
    }

    /**
     * Whether the player has a container vehicle to bind: either the open target is one (right-click a chest
     * minecart, or sneak-right-click a chest boat while aiming at it) or the player is riding one. The riding
     * case is the press-E open flow: a chest boat opens its menu through {@code player.getVehicle()} (it is a
     * {@code HasCustomInventoryScreen}, so the inventory key opens it server-side) and fires no use event, so
     * the clicked target alone misses the way most players open a chest boat.
     */
    boolean hasContainerVehicle(LocalPlayer player, @Nullable Entity target) {
        return target instanceof ContainerEntity || player.getVehicle() instanceof ContainerEntity;
    }

    /**
     * Whether the open menu is a chested animal's inventory to bind: a {@link HorseInventoryMenu} over a chested
     * animal that is the open target or the player's mount. Peeled off before the menu-type-blind vehicle branch,
     * so the horse menu never reaches {@link #hasContainerVehicle}.
     */
    boolean isChestedAnimalMenuOpen(AbstractContainerMenu menu, LocalPlayer player, @Nullable Entity target) {
        return menu instanceof HorseInventoryMenu && hasChestedAnimal(player, target);
    }

    /**
     * Whether the player has a chested animal to bind: either the open target is one (sneak-right-click a donkey,
     * mule, or llama while aiming at it) or the player is riding one (a donkey/mule opens its inventory with the
     * inventory key, via {@code player.getVehicle()}, firing no use event). The chested-animal analog of
     * {@link #hasContainerVehicle}; a llama is look-only (it is not rideable), so the ride side covers only
     * donkeys and mules.
     */
    private boolean hasChestedAnimal(LocalPlayer player, @Nullable Entity target) {
        return target instanceof AbstractChestedHorse || player.getVehicle() instanceof AbstractChestedHorse;
    }

    /**
     * Count the menu's non-player slots: the block container's slots (the client backs them with a
     * SimpleContainer).
     */
    static int countBlockSlots(AbstractContainerMenu menu, LocalPlayer player) {
        Container playerInventory = player.getInventory();
        int count = 0;
        for (Slot slot : menu.slots) {
            if (slot.container != playerInventory) {
                count++;
            }
        }
        return count;
    }

    /**
     * Count a chested animal's chest slots in the open menu: the non-player slots from
     * {@link #SLOT_INVENTORY_START} on (the saddle and body slots lead and are skipped by the index floor; the
     * player inventory is skipped by container identity). Equals the animal's own chest size, the mis-bind guard.
     */
    static int countChestSlots(AbstractContainerMenu menu, LocalPlayer player) {
        Container playerInventory = player.getInventory();
        int count = 0;
        for (int i = SLOT_INVENTORY_START; i < menu.slots.size(); i++) {
            if (menu.slots.get(i).container != playerInventory) {
                count++;
            }
        }
        return count;
    }

    /**
     * Serialize a menu's non-player block slots (each at its container-slot index) into an {@code "Items"}
     * holder via the per-band {@link ContainerSink}, or {@code null} when the menu exposes no block slots
     * this tick. Shared by the container and ender-chest stashes (both lift the same synthetic client slots).
     */
    @Nullable
    CompoundTag captureBlockSlots(AbstractContainerMenu menu, LocalPlayer player) {
        Container playerInventory = player.getInventory();
        Container blockContainer = null;
        for (Slot slot : menu.slots) {
            if (slot.container != playerInventory) {
                blockContainer = slot.container;
                break;
            }
        }
        if (blockContainer == null) {
            return null; // bound but no block slots this tick; nothing to capture
        }
        int size = blockContainer.getContainerSize();
        NonNullList<ItemStack> items = NonNullList.withSize(size, ItemStack.EMPTY);
        for (Slot slot : menu.slots) {
            if (slot.container == playerInventory) {
                continue;
            }
            int index = slot.getContainerSlot();
            if (index >= 0 && index < size) {
                items.set(index, slot.getItem());
            }
        }
        return adapter.containerSink().captureItems(items, registries);
    }

    /**
     * Serialize ONLY the chest slots of an open chested-animal menu (the non-player slots from
     * {@link #SLOT_INVENTORY_START}) into an {@code "Items"} holder via the per-band {@link ContainerSink}, or
     * {@code null} when the menu exposes no chest slots this tick (a chestless animal). Distinct from
     * {@link #captureBlockSlots}: the chest is numbered 0-based in MENU ORDER, not by
     * {@code Slot.getContainerSlot()}, which is what makes the lift band-agnostic. Kept separate on purpose.
     */
    @Nullable
    CompoundTag captureChestSlots(AbstractContainerMenu menu, LocalPlayer player) {
        Container playerInventory = player.getInventory();
        List<ItemStack> chest = new ArrayList<>();
        for (int i = SLOT_INVENTORY_START; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            if (slot.container != playerInventory) {
                // The 0-based menu-order index here, not getContainerSlot(), is the chest-relative Items slot:
                // getContainerSlot() is 0-based on 1.21.11 but 1-based on 1.21.4 (the saddle is container index
                // 0 there), so the menu-order count is what absorbs the per-band saddle offset and keeps the
                // chest from shifting by one on 1.21.4. Do not reindex by getContainerSlot() or fold this into
                // captureBlockSlots.
                chest.add(slot.getItem());
            }
        }
        if (chest.isEmpty()) {
            return null; // bound but no chest slots this tick; nothing to capture
        }
        NonNullList<ItemStack> items = NonNullList.withSize(chest.size(), ItemStack.EMPTY);
        for (int i = 0; i < chest.size(); i++) {
            items.set(i, chest.get(i));
        }
        return adapter.containerSink().captureItems(items, registries);
    }

    /**
     * Serialize the menu's non-player slots whose container index is in {@code [lo, hi)} into a 0-based
     * {@code "Items"} holder (re-based to {@code index - lo}) via the per-band {@link ContainerSink}, or
     * {@code null} when that range is empty this tick. The client's double-chest menu is one
     * {@code SimpleContainer(54)} with contiguous container indices 0..53, so {@code [0, 27)} is the RIGHT chest
     * and {@code [27, 54)} the LEFT (the {@code CompoundContainer} (RIGHT, LEFT) order). Kept separate from
     * {@link #captureChestSlots} on purpose (see the slot-index note below).
     */
    @Nullable
    CompoundTag captureHalfSlots(AbstractContainerMenu menu, LocalPlayer player, int low, int high) {
        Container playerInventory = player.getInventory();
        NonNullList<ItemStack> items = NonNullList.withSize(high - low, ItemStack.EMPTY);
        boolean any = false;
        for (Slot slot : menu.slots) {
            if (slot.container == playerInventory) {
                continue;
            }
            // getContainerSlot() is safe here, unlike in captureChestSlots: the client double-chest menu is one
            // SimpleContainer(54) with no offset, so getContainerSlot() equals menu order on every band (verified
            // 1.21.11 and 1.21.4). Do not unify this lift with captureChestSlots, whose 0-based menu-order
            // numbering absorbs the 1.21.4 saddle offset (container index 0); merging them would shift the 1.21.4
            // chest by one.
            int index = slot.getContainerSlot();
            if (index >= low && index < high) {
                items.set(index - low, slot.getItem());
                any = true;
            }
        }
        return any ? adapter.containerSink().captureItems(items, registries) : null;
    }
}
