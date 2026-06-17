package world.thearchive.wdl.storage

import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtAccounter
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.Tag
import net.minecraft.world.inventory.PlayerEnderChestContainer
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.CURRENT_VERSION
import world.thearchive.wdl.MAX_NBT_READ_BYTES
import world.thearchive.wdl.config
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.cache.SessionCache
import java.nio.file.Files

/**
 * Pre-loads the captured ender chest from the prior session's level.dat at drain
 * start so a resumed save keeps its ender items even when the player never reopens
 * the chest. Stages the contents into [SessionCache.capturedEnderItems], the same
 * mirror [world.thearchive.wdl.storage.cache.DataInjectionHandler] fills on a live
 * open via captureEnderChest, so both save paths ([PlayerStorable.captureSnapshot]
 * and [LevelDataStorable] via [injectEnderItems]) re-emit them at stop.
 *
 * Without this, resuming a multiplayer save snapshots the empty post-login
 * enderChestInventory (ender items only sync server-side on chest open) and the
 * wholesale playerdata and level.dat Player-tag writes overwrite the disk's captured
 * EnderItems with an empty list. Player-side counterpart of [EntityRecoveryScanner] /
 * [BlockEntityMigrationStorable]; shares their reloadBlockEntities gate and the
 * DataVersion match the chunk-side migration uses.
 *
 * Reads level.dat's `Data.Player` tag rather than `playerdata/<uuid>.dat`: that is the
 * surface MC actually loads the host player (and so the ender chest) from on a single
 * player open. [net.minecraft.server.players.PlayerList.load] reads
 * `getWorldData().getLoadedPlayerTag()` (level.dat Player) for the singleplayer owner
 * and only falls back to the per-uuid file when that tag is null, which
 * [LevelDataStorable] always writes. level.dat is also mandatory (never absent in a
 * valid save) and built deterministically from the [net.minecraft.client.player.LocalPlayer],
 * so this needs no uuid match.
 *
 * Multiplayer only: in single player the live LocalPlayer holds the authoritative
 * (and possibly newer) ender chest, so seeding stale disk contents would clobber it.
 * The caller passes isLocalServer for the same reason captureEnderChest /
 * resetEnderChestIfNeeded no-op there.
 */
internal object PlayerEnderItemsRecovery {
    fun run(
        session: LevelStorageSource.LevelStorageAccess,
        isLocalServer: Boolean,
        registries: HolderLookup.Provider?,
    ) {
        if (!config.download.contents.reloadBlockEntities) return
        // Opt-out: do not reseed prior-session ender items on resume either, so a
        // resumed save honors the same choice a live capture would.
        if (!config.download.contents.enderChest) return
        if (isLocalServer || registries == null) return
        val file = session.getLevelPath(LevelResource.LEVEL_DATA_FILE)
        if (!Files.isRegularFile(file)) return
        val recovered =
            runCatching {
                val data = NbtIo.readCompressed(file, NbtAccounter.create(MAX_NBT_READ_BYTES)).getCompound("Data")
                // Mirror the chunk-side DataVersion gate (RegionStorage.migrationDataAt,
                // EntityRecoveryScanner): re-parsing prior-schema item NBT could load
                // confused stacks. LevelDataStorable always stamps DataVersion, so a
                // mismatch means a foreign or older save and we skip recovery.
                if (data.getInt("DataVersion") != CURRENT_VERSION) return
                containerFromPlayerNbt(data.getCompound("Player"), registries)
            }.onFailure { log.warn("Ender chest recovery: failed to read prior level.dat at {}", file, it) }
                .getOrNull() ?: return

        SessionCache.capturedEnderItems = recovered
        log.info("Ender chest recovery: restored prior-session ender chest contents for resume")
    }

    // Returns null when there is nothing worth preserving (no EnderItems key or an
    // empty list). An empty container would write an empty EnderItems list, identical
    // to leaving capturedEnderItems null, so skipping it keeps the mirror null until a
    // live open or a content-bearing recovery actually fills it.
    internal fun containerFromPlayerNbt(
        playerNbt: CompoundTag,
        registries: HolderLookup.Provider,
    ): PlayerEnderChestContainer? {
        val enderItems = playerNbt.getList("EnderItems", Tag.TAG_COMPOUND.toInt())
        if (enderItems.isEmpty()) return null
        return PlayerEnderChestContainer().apply { fromTag(enderItems, registries) }
    }
}
