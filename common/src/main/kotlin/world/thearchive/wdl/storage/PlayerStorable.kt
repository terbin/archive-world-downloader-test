package world.thearchive.wdl.storage

import net.minecraft.Util
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtIo
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.PlayerEnderChestContainer
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.config
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.cache.SessionCache
import world.thearchive.wdl.storage.report.PlayerEntry
import java.io.File
import java.util.UUID

internal data class PlayerStorable(
    val player: Player,
) : Storable {
    override fun shouldStore() = config.download.contents.players

    fun cache() {
        SessionCache.players.add(this)
    }

    fun flush() {
        SessionCache.players.remove(this)
    }

    // Snapshot built on the calling thread inside captureSnapshot. store() runs on
    // the IO drain thread and reads only this snapshot, never the live Player ref,
    // so we cannot walk the LocalPlayer's inventory NonNullList while the
    // render/network threads mutate it (CME on saveWithoutId's inventory walk).
    // Single render-thread writer, single IO-thread reader; the StoragePipeline
    // emit fence orders write-before-read.
    private var snapshot: Snapshot? = null

    private data class Snapshot(
        val nbt: CompoundTag,
        val uuid: UUID,
        val name: String,
        val dimensionPath: String,
    )

    // Precondition: every emit() path must call this before StoragePipeline.emit
    // so the snapshot is built on the caller's thread before the IO drain
    // consumes the instance.
    fun captureSnapshot() {
        val nbt =
            player.saveWithoutId(CompoundTag()).apply {
                remove("LastDeathLocation")
            }
        injectEnderItems(nbt, SessionCache.capturedEnderItems, player.registryAccess())
        ItemCoordinateScrub.scrubUnlessKept(nbt)
        snapshot =
            Snapshot(
                nbt = nbt,
                uuid = player.uuid,
                name = player.name.string,
                dimensionPath =
                    player
                        .level()
                        .dimension()
                        .location()
                        .path,
            )
    }

    override fun store(session: LevelStorageAccess) {
        val snapshot =
            snapshot ?: run {
                // Defense in depth; emit() always populates this before super.emit
                // hands the instance to the drain.
                log.error("Player data store reached without a snapshot for uuid={}", player.uuid)
                return
            }
        val nbtWritten = writeSnapshot(snapshot, session)
        // createPlayerStorage() is a pre-existing side-effect on the Session
        // object whose purpose is independent of this player's NBT outcome;
        // gating it on the player NBT result would be scope creep.
        session.createPlayerStorage()
        if (!nbtWritten) return

        // Set#add returns true only on the uuid's first appearance this
        // session. capturedPlayers/dimensions only mutate then, so mid-session
        // re-stores (range cycles, dimension crossings) overwrite the on-disk
        // playerdata file but leave the row's players[] one-entry-per-uuid.
        if (SessionStatistics.players.add(snapshot.uuid)) {
            SessionStatistics.capturedPlayers.putIfAbsent(
                snapshot.uuid,
                PlayerEntry(snapshot.uuid, snapshot.name),
            )
            SessionStatistics.dimensions.add(snapshot.dimensionPath)
        }
    }

    private fun writeSnapshot(
        snapshot: Snapshot,
        session: LevelStorageAccess,
    ): Boolean =
        try {
            val playerDataDirectory = session.getLevelPath(LevelResource.PLAYER_DATA_DIR).toFile()
            playerDataDirectory.mkdirs()

            val newPlayerFile = File.createTempFile(snapshot.uuid.toString() + "-", ".dat", playerDataDirectory).toPath()
            NbtIo.writeCompressed(snapshot.nbt, newPlayerFile)
            val currentFile = File(playerDataDirectory, snapshot.uuid.toString() + ".dat").toPath()
            val backupFile = File(playerDataDirectory, snapshot.uuid.toString() + ".dat_old").toPath()
            Util.safeReplaceFile(currentFile, newPlayerFile, backupFile)
            true
        } catch (e: Exception) {
            log.warn("Failed to save player data for uuid={}", snapshot.uuid, e)
            false
        }
}

// Overwrites the EnderItems key on base with the mirror's NBT when the mirror is
// non-null. Delegates to the same PlayerEnderChestContainer.createTag(HolderLookup.Provider)
// path Player.addAdditionalSaveData uses, so the bytes match vanilla. Returns base
// for caller convenience; mutation is in place.
internal fun injectEnderItems(
    base: CompoundTag,
    container: PlayerEnderChestContainer?,
    registries: HolderLookup.Provider,
): CompoundTag {
    if (container != null) {
        base.put("EnderItems", container.createTag(registries))
    }
    return base
}
