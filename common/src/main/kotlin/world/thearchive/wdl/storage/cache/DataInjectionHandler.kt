package world.thearchive.wdl.storage.cache

import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AbstractFurnaceScreen
import net.minecraft.client.gui.screens.inventory.BrewingStandScreen
import net.minecraft.client.gui.screens.inventory.ContainerScreen
import net.minecraft.client.gui.screens.inventory.CrafterScreen
import net.minecraft.client.gui.screens.inventory.DispenserScreen
import net.minecraft.client.gui.screens.inventory.HopperScreen
import net.minecraft.client.gui.screens.inventory.HorseInventoryScreen
import net.minecraft.client.gui.screens.inventory.LecternScreen
import net.minecraft.client.gui.screens.inventory.ShulkerBoxScreen
import net.minecraft.core.Direction
import net.minecraft.tags.ItemTags
import net.minecraft.world.Container
import net.minecraft.world.SimpleContainer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.animal.horse.AbstractHorse
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.vehicle.ContainerEntity
import net.minecraft.world.entity.vehicle.MinecartHopper
import net.minecraft.world.inventory.PlayerEnderChestContainer
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.ChiseledBookShelfBlock
import net.minecraft.world.level.block.JukeboxBlock
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity
import net.minecraft.world.level.block.entity.BarrelBlockEntity
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity
import net.minecraft.world.level.block.entity.CrafterBlockEntity
import net.minecraft.world.level.block.entity.DispenserBlockEntity
import net.minecraft.world.level.block.entity.EnderChestBlockEntity
import net.minecraft.world.level.block.entity.HopperBlockEntity
import net.minecraft.world.level.block.entity.JukeboxBlockEntity
import net.minecraft.world.level.block.entity.LecternBlockEntity
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.phys.BlockHitResult
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.config
import world.thearchive.wdl.mc
import world.thearchive.wdl.mixin.WdlAbstractHorseAccessor
import world.thearchive.wdl.storage.cache.SessionCache.markScanned
import world.thearchive.wdl.storage.cache.SessionCache.observeOpenedGui

internal object DataInjectionHandler {
    // Slots in a single container (chest, ender chest, one half of a double chest).
    private const val SINGLE_CONTAINER_SLOTS = 27

    fun onScreenRemoved(screen: Screen) {
        SessionCache.lastInteractedBlockEntity?.let {
            captureBlockEntity(screen, it)
        }
        SessionCache.lastInteractedEntity?.let {
            captureEntity(screen, it)
        }
    }

    // The trailing observation call only fires when content was actually
    // mirrored. Without this gate, any unrelated screen close (inventory,
    // pause menu, crafting table) consumes a stashed lastInteractedBlockEntity
    // or lastInteractedEntity from a prior plugin-rejected interaction
    // and drops the outline on a container we never opened. Each branch
    // either runs its mirror and falls through to the trailing call, or
    // returns early via `?: return` when the safe-cast fails.
    private fun captureEntity(
        screen: Screen,
        entity: Entity,
    ) {
        when (screen) {
            is ContainerScreen -> (entity as? ContainerEntity)?.copyFromScreenSlots(screen) ?: return
            is HopperScreen -> (entity as? MinecartHopper)?.copyFromScreenSlots(screen) ?: return
            is HorseInventoryScreen -> (entity as? AbstractHorse)?.copyFromScreenSlots(screen) ?: return
            else -> return
        }

        entity.markScanned()
    }

    private fun captureBlockEntity(
        screen: Screen,
        blockEntity: BlockEntity,
    ) {
        when (screen) {
            is ContainerScreen -> {
                when (blockEntity) {
                    is ChestBlockEntity -> blockEntity.copyFromScreenSlots(screen)

                    is BarrelBlockEntity -> blockEntity.copyFromScreenSlots(screen)

                    // Server plugins routinely expose shulker contents through a generic
                    // 3x9 Bukkit inventory (Bukkit.createInventory with size 27, which
                    // wire-translates to MenuType.GENERIC_9x3 -> ContainerScreen) rather
                    // than InventoryType.SHULKER_BOX, so the live BE at the clicked pos is
                    // a ShulkerBoxBlockEntity even though the screen is the chest UI.
                    // ShulkerBoxBlockEntity is a 27-slot Container, so the generic
                    // copyFromScreenSlots extension below maps slot 0..26 1:1; the
                    // dedicated ShulkerBoxScreen branch further down still covers vanilla
                    // and any plugin that opens InventoryType.SHULKER_BOX.
                    is ShulkerBoxBlockEntity -> blockEntity.copyFromScreenSlots(screen)

                    // captureEnderChest counts the one shared ender inventory itself. Return to
                    // skip the trailing observeOpenedGui, which counts per block position and
                    // would inflate the container total by one per ender chest block opened.
                    is EnderChestBlockEntity -> return captureEnderChest(screen)

                    else -> return
                }
            }

            is DispenserScreen -> {
                (blockEntity as? DispenserBlockEntity)?.copyFromScreenSlots(screen) ?: return
            }

            is AbstractFurnaceScreen<*> -> {
                (blockEntity as? AbstractFurnaceBlockEntity)?.copyFromScreenSlots(screen) ?: return
            }

            is BrewingStandScreen -> {
                (blockEntity as? BrewingStandBlockEntity)?.copyFromScreenSlots(screen) ?: return
            }

            is HopperScreen -> {
                (blockEntity as? HopperBlockEntity)?.copyFromScreenSlots(screen) ?: return
            }

            is ShulkerBoxScreen -> {
                (blockEntity as? ShulkerBoxBlockEntity)?.copyFromScreenSlots(screen) ?: return
            }

            is LecternScreen -> {
                (blockEntity as? LecternBlockEntity)?.copyFromScreenSlots(screen) ?: return
            }

            is CrafterScreen -> {
                (blockEntity as? CrafterBlockEntity)?.copyFromScreenSlots(screen) ?: return
            }

            else -> {
                return
            }
        }

        blockEntity.observeOpenedGui()
    }

    private fun Container.copyFromScreenSlots(screen: AbstractContainerScreen<*>) {
        screen.getContainerSlots().forEach {
            setItem(it.containerSlot, it.item)
        }
    }

    // Mirror the open menu's horse-side slots back into AbstractHorse.inventory
    // (see WdlAbstractHorseAccessor for why the field is otherwise empty). Body
    // armor (horse armor, llama carpet) rides EquipmentSlot.BODY and saves on its
    // own, so only the saddle and chest need mirroring.
    //
    // The menu's body-armor slot reads horse.bodyArmorAccess, not the horse
    // inventory, and shares container slot 0 with the saddle; excluding it by
    // container identity keeps it from clobbering the saddle. Replace the field
    // wholesale rather than writing in place: the client sizes a chested horse's
    // inventory at the chestless size (getInventoryColumns reads the default
    // before DATA_ID_CHEST syncs and is never recreated), too small to index the
    // chest slots.
    private fun AbstractHorse.copyFromScreenSlots(screen: HorseInventoryScreen) {
        val bodyArmor = bodyArmorAccess
        val horseSlots = screen.menu.slots.filter { it.container !is Inventory && it.container !== bodyArmor }
        if (horseSlots.isEmpty()) return
        val inventory = SimpleContainer(horseSlots.maxOf { it.containerSlot } + 1)
        horseSlots.forEach { inventory.setItem(it.containerSlot, it.item) }
        (this as WdlAbstractHorseAccessor).setInventory(inventory)
    }

    private fun captureEnderChest(screen: ContainerScreen) {
        if (mc.isLocalServer) return
        // Opt-out: leave both the mirror and the live enderChestInventory untouched so
        // the player's saveWithoutId writes the empty post-login ender items the server
        // never synced. No NBT stripping is needed because the client container is only
        // ever populated here.
        if (!config.download.contents.enderChest) return
        val inventory = screen.menu.container as? SimpleContainer ?: return
        if (inventory.containerSize != SINGLE_CONTAINER_SLOTS) return
        // One container shared by the SessionCache mirror (outlives per-dimension LocalPlayer
        // rebuilds on handleRespawn) and the live player (keeps in-session render).
        val captured =
            PlayerEnderChestContainer().apply {
                repeat(inventory.containerSize) { i ->
                    setItem(i, inventory.getItem(i))
                }
            }
        // One ender inventory shared across every ender chest block, so count a single
        // container on first capture rather than once per block opened. capturedEnderItems
        // == null is the session first-capture signal (also the render-index gate in
        // SessionCache), so a resume-seeded mirror does not re-count contents recovered
        // from a prior session.
        val firstCapture = SessionCache.capturedEnderItems == null
        SessionCache.capturedEnderItems = captured
        mc.player?.enderChestInventory = captured
        if (firstCapture) SessionStatistics.containers.incrementAndGet()
    }

    private fun ChestBlockEntity.copyFromScreenSlots(screen: ContainerScreen) {
        val facing = blockState.getValue(ChestBlock.FACING) ?: return
        val chestType = blockState.getValue(ChestBlock.TYPE) ?: return
        val containerSlots = screen.getContainerSlots()
        val (topSlots, bottomSlots) = containerSlots.partition { it.containerSlot < SINGLE_CONTAINER_SLOTS }
        val inventories = DoubleChestSlots(top = topSlots, bottom = bottomSlots)

        when (chestType) {
            ChestType.SINGLE -> {
                containerSlots.forEach {
                    setItem(it.containerSlot, it.item)
                }
            }

            ChestType.LEFT -> {
                routeDoubleChest(facing.clockWise, firstHalfToSelf = false, inventories)
            }

            ChestType.RIGHT -> {
                routeDoubleChest(facing.counterClockWise, firstHalfToSelf = true, inventories)
            }
        }
    }

    private data class DoubleChestSlots(
        val top: List<Slot>,
        val bottom: List<Slot>,
    )

    /**
     * Splits a merged double-chest menu across its two block entities. The menu stacks
     * two 27-slot inventories: [inventories].top is raw slot 0..26, .bottom is slot 27..53;
     * modulo SINGLE_CONTAINER_SLOTS maps each back to its own chest's 0..26 index. Which
     * half belongs to this chest versus the [neighborDir] neighbor flips with the LEFT/RIGHT
     * chest type, hence [firstHalfToSelf].
     */
    private fun ChestBlockEntity.routeDoubleChest(
        neighborDir: Direction,
        firstHalfToSelf: Boolean,
        inventories: DoubleChestSlots,
    ) {
        val otherChest = level?.getBlockEntity(blockPos.relative(neighborDir))
        if (otherChest !is ChestBlockEntity) return

        val (selfSlots, otherSlots) =
            if (firstHalfToSelf) {
                inventories.top to inventories.bottom
            } else {
                inventories.bottom to inventories.top
            }

        selfSlots.forEach { setItem(it.containerSlot % SINGLE_CONTAINER_SLOTS, it.item) }
        otherSlots.forEach { otherChest.setItem(it.containerSlot % SINGLE_CONTAINER_SLOTS, it.item) }

        // The user opened one screen, so the double chest counts as one
        // container. otherChest still needs the index promotion so its red
        // outline drops, but skip the counter increment on this half.
        otherChest.observeOpenedGui(countAsContainer = false)
    }

    private fun LecternBlockEntity.copyFromScreenSlots(screen: LecternScreen) {
        book = screen.menu.book
    }

    private fun CrafterBlockEntity.copyFromScreenSlots(screen: CrafterScreen) {
        screen.getContainerSlots().forEach {
            setItem(it.containerSlot, it.item)
            setSlotState(it.containerSlot, !isSlotDisabled(it.containerSlot))
        }
    }

    private fun AbstractContainerScreen<*>.getContainerSlots() = menu.slots.filter { it.container !is Inventory }

    /**
     * HEAD-side hook: runs before the server has processed the interaction.
     * Predicts the post-interaction inventory of a chiseled bookshelf and writes
     * it to the local block entity so the chunk serializer picks it up.
     *
     * The server never sends a chiseled bookshelf's inventory to the client, so the
     * only way to recover it is to observe the player placing books slot-by-slot.
     * Books pulled from a previously-stocked shelf that the local capture never saw
     * are unrecoverable.
     *
     * Optimistic-write caveat: we write the predicted slot state at HEAD time, before
     * the server has confirmed the interaction. If the server rejects (reach distance,
     * cooldown, permissions, custom plugin guard), the local cache diverges from the
     * server's actual state until the next blockstate sync corrects it. Capture
     * fidelity depends on the player not interacting through rejected actions.
     */
    fun onChiseledBookshelfInteract(
        world: Level,
        hitResult: BlockHitResult,
        blockEntity: BlockEntity?,
        handStack: ItemStack,
    ) {
        if (blockEntity !is ChiseledBookShelfBlockEntity) return
        val state = world.getBlockState(hitResult.blockPos)
        val block = state.block as? ChiseledBookShelfBlock ?: return
        val slotOpt = block.getHitSlot(hitResult, state)
        if (slotOpt.isEmpty) return
        val slot = slotOpt.asInt
        val wasOccupied = state.getValue(ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES[slot])
        if (wasOccupied) {
            // Removal: vanilla onUse will return the existing book to the player. We
            // don't know what the server actually had there; clear whatever we
            // optimistically cached so the saved NBT matches the synced blockstate.
            blockEntity.setItem(slot, ItemStack.EMPTY)
        } else if (handStack.`is`(ItemTags.BOOKSHELF_BOOKS)) {
            // Addition: vanilla onUseWithItem decrements the hand stack by one and
            // stores a single-item copy in the slot.
            blockEntity.setItem(slot, handStack.copyWithCount(1))
        } else {
            return
        }
        // The red outline must persist while any server-occupied slot is still
        // unobserved. The predicted inventory itself doubles as the observed-slot
        // set: a non-empty stack exists if and only if we wrote it from a prior
        // interaction (the server never syncs this inventory). Mark fully scanned
        // only once every post-interaction occupied slot has a predicted book.
        val preOccupied =
            BooleanArray(ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES.size) { i ->
                state.getValue(ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES[i])
            }
        val localOccupied =
            BooleanArray(ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES.size) { i ->
                !blockEntity.getItem(i).isEmpty
            }
        if (shouldMarkChiseledBookshelfScanned(preOccupied, localOccupied, slot, wasOccupied)) {
            blockEntity.observeOpenedGui()
        }
    }

    /**
     * HEAD-side hook: runs before the server has processed the interaction.
     * Jukeboxes have no screen and the server never sends the disc through the
     * chunk packet ([JukeboxBlockEntity] overrides no
     * [BlockEntity.getUpdateTag] or [BlockEntity.getUpdatePacket]; javap-verified at MC 1.21.4 mapping hash
     * 814163857), so without this hook the captured jukebox is always empty.
     *
     * Two predict shapes mirror the vanilla single-slot interaction: insert when the
     * block reports HAS_RECORD=false and the player's hand holds a jukebox-playable;
     * eject when HAS_RECORD=true and the hand is empty. The `canPlaceItem(0, ...)`
     * check defers to vanilla's [net.minecraft.core.component.DataComponents.JUKEBOX_PLAYABLE] test so non-disc
     * items don't false-positive.
     *
     * Optimistic-write caveat (same as [onChiseledBookshelfInteract]): the predicted
     * state writes at HEAD time, before the server confirms. A rejected interaction
     * (reach, permissions, plugin guard) leaves the local cache diverged until the
     * next blockstate sync corrects it. Capture fidelity depends on the player not
     * interacting through rejected actions.
     *
     * The `ticks_since_song_started` field rides through unmodified. setSongItemWithoutPlaying
     * registers the song player at tick 0; the block-entity ticker then increments the counter every
     * client tick and saveAdditional persists it whenever getSong() is non-null. On reload
     * the integrated server's loadAdditional re-registers the song player at the saved tick,
     * the server-side tick fires spawnMusicParticles and emits note-particle packets to the
     * client, and the audio start event (1010 SOUND_PLAY_JUKEBOX_SONG) does not re-fire
     * because vanilla only sends it once at play() time. The net effect on reload matches
     * vanilla MP reconnect to an already-playing jukebox: animated note particles, no audio
     * until the player right-clicks to re-trigger play. Vanilla has no visual disc-sticking-
     * out indicator on jukeboxes (HAS_RECORD only swaps to the closed-lid model), so the
     * particles double as the "this jukebox holds a disc" affordance on the reloaded save.
     */
    fun onJukeboxInteract(
        world: Level,
        hitResult: BlockHitResult,
        blockEntity: BlockEntity?,
        handStack: ItemStack,
    ) {
        if (blockEntity !is JukeboxBlockEntity) return
        val state = world.getBlockState(hitResult.blockPos)
        if (state.block !is JukeboxBlock) return
        val hasRecord = state.getValue(JukeboxBlock.HAS_RECORD)
        val outcome =
            dispatchJukeboxInteract(
                hasRecord = hasRecord,
                canPlaceItem = blockEntity.canPlaceItem(0, handStack),
                handStack = handStack,
            )
        when (outcome) {
            is JukeboxOutcome.Insert -> {
                blockEntity.setSongItemWithoutPlaying(outcome.stack)
                blockEntity.observeOpenedGui()
            }

            // splitTheItem clears the song player too (via setTheItem(EMPTY) ->
            // jukeboxSongPlayer.stop), so getSong() is null at save time and the
            // tick field is omitted. No predicted-empty disk write. Mark
            // scanned anyway: observing an eject is a complete capture of the
            // jukebox's only interesting field (the song item), so the rim
            // must drop. Mirrors how an empty chest browsed and closed drops
            // its rim even though zero items were mirrored.
            JukeboxOutcome.Eject -> {
                blockEntity.splitTheItem(1)
                blockEntity.observeOpenedGui()
            }

            JukeboxOutcome.NoOp -> {
                Unit
            }
        }
    }
}
