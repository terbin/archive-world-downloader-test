// Phase-named seam: file holds the stop-time snapshot + drain emit sequence,
// with StopSnapshot as one transport ingredient. Detekt's
// MatchingDeclarationName would otherwise demand StopSnapshot.kt.
@file:Suppress("MatchingDeclarationName")

package world.thearchive.wdl.capture

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.server.IntegratedServer
import net.minecraft.world.Container
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.level.saveddata.maps.MapItemSavedData
import world.thearchive.wdl.storage.AdvancementsStorable
import world.thearchive.wdl.storage.DownloadDoneStorable
import world.thearchive.wdl.storage.LevelDataStorable
import world.thearchive.wdl.storage.MapDataStorable
import world.thearchive.wdl.storage.MapIndexStorable
import world.thearchive.wdl.storage.SessionRecordStorable
import world.thearchive.wdl.storage.StoragePipeline
import world.thearchive.wdl.storage.WorldArchiveStorable
import world.thearchive.wdl.storage.cache.SessionCache
import world.thearchive.wdl.storage.cache.collectMapIDsFromCapturedItems
import world.thearchive.wdl.storage.report.ServerEntry

// Inputs to the stop-time drain emit sequence, all read on the render
// thread before MC's disconnect cleanup can null mc.player / mc.world /
// mc.server. Lives only between the helpers below and emitStopStorables.
internal data class StopSnapshot(
    val player: LocalPlayer?,
    val networkHandler: ClientPacketListener?,
    val world: ClientLevel?,
    val integratedServer: IntegratedServer?,
    val isSP: Boolean,
)

// Snapshot client state on the calling (render) thread before MC's
// disconnect cleanup can null mc.player / mc.world / mc.server.
// captureStartPlayer is a last-resort fallback for the rare case where
// mc.player is already null at stop() entry.
internal fun snapshotClientStateForStop(): StopSnapshot {
    val player = CaptureController.gateway.player ?: CaptureController.captureStartPlayer
    val networkHandler = player?.connection
    val world: ClientLevel? = CaptureController.gateway.level ?: (player?.level() as? ClientLevel)
    return StopSnapshot(
        player = player,
        networkHandler = networkHandler,
        world = world,
        integratedServer = CaptureController.gateway.singleplayerServer,
        isSP = CaptureController.gateway.isLocalServer,
    )
}

// Snapshot live server state for invokeOnCompletion's row assembly. Done
// on the calling thread (render thread) so we beat MC's disconnect cleanup
// nulling mc.networkHandler / mc.world. The address comes from start-time
// snapshot (serverAddressSnapshot) because serverInfo may have lost its
// address by stop time. View/sim distance are reachable here thanks to the
// access widener (serverChunkRadius) and the public getServerSimulationDistance
// accessor.
internal fun snapshotServerStateForStop(snapshot: StopSnapshot): ServerEntry? {
    if (snapshot.isSP || snapshot.networkHandler == null) return null
    val handler = snapshot.networkHandler
    val serverData = handler.serverData
    return ServerEntry(
        address = CaptureController.serverAddressSnapshot ?: serverData?.ip ?: "(unknown)",
        brand = handler.serverBrand(),
        motd = serverData?.motd?.string.orEmpty(),
        version = serverData?.version?.string ?: "(unknown)",
        viewDistance = handler.serverChunkRadius,
        simulationDistance = snapshot.world?.serverSimulationDistance,
    )
}

// The fixed-order drain emit sequence: cached chunks, cached players,
// then the six terminator storeables. Runs on the render thread so the
// heavy constructor reads (PlayerStorable.captureSnapshot's mc.player.* reads,
// LevelDataStorable's GameRules / enabledFeatures, AdvancementsStorable's
// ClientPacketListener.advancements) all snapshot before the IO drain
// reaches store(). RegistryAccess on a ClientLevel is structurally stable
// for the session, and mc.levelSource.baseDir is set once at MC init, so
// both derive cleanly from the snapshot.
internal fun emitStopStorables(
    snapshot: StopSnapshot,
    mapStatesSnapshot: Map<MapId, MapItemSavedData>,
) {
    val registriesSnapshot = snapshot.world?.registryAccess()
    val savesDirectory = CaptureController.gateway.levelSource.baseDir

    SessionCache.chunks.values.forEach { perDimension ->
        perDimension.values.forEach { chunk ->
            StoragePipeline.emit(chunk) // will also write entities in the chunks
        }
    }

    // PlayerStorable.captureSnapshot reads mc.player.* state on the calling
    // (render) thread so the IO drain reads only the snapshot, never the live
    // Player ref the network/render threads keep mutating.
    SessionCache.players.forEach { cachedPlayer ->
        cachedPlayer.captureSnapshot()
        StoragePipeline.emit(cachedPlayer)
    }

    seedMapIDsFromCapturedItems()
    StoragePipeline.emit(MapDataStorable(registriesSnapshot, mapStatesSnapshot))
    // Must follow MapDataStorable: shares the SessionCache.mapIDs filter, and
    // a missing idcounts.dat lets SP's next map allocation overwrite map_0.dat.
    StoragePipeline.emit(MapIndexStorable(registriesSnapshot, mapStatesSnapshot))
    StoragePipeline.emit(LevelDataStorable(snapshot.player, snapshot.networkHandler, snapshot.integratedServer))
    StoragePipeline.emit(AdvancementsStorable(snapshot.player))
    StoragePipeline.emit(SessionRecordStorable())
    StoragePipeline.emit(WorldArchiveStorable(savesDirectory))
    StoragePipeline.emit(DownloadDoneStorable())
    StoragePipeline.snapshotEmittedAtStop()
}

// Seeds SessionCache.mapIDs from every captured stack so MapDataStorable's
// filterKeys gate retains the map bitmaps the server already pushed into
// world.allMapData. Without this, frames the player never faced (and
// unrendered inventory slots) silently drop their map_<id>.dat. Render
// thread: this runs from stop() before the storeable's by-lazy resolve.
private fun seedMapIDsFromCapturedItems() {
    val entities =
        SessionCache.entities.values
            .asSequence()
            .flatMap { it.values.asSequence() } // Sequence<CHM<UUID, CachedEntity>>
            .flatMap { it.values.asSequence() } // Sequence<CachedEntity>
            .map { it.entity }
            .asIterable()
    // mc.player.inventory: HUD only renders the selected mainhand /
    // offhand slot, so an unrendered inventory slot carrying a filled
    // map would not populate mapIDs. Symmetric with PlayerStorable's
    // write of mc.player.inventory. Opened-GUI block entities seed
    // mapIDs at observe time via BlockEntity.observeOpenedGui's
    // Container.recordMapIDsInto call, so the stop-time walk only
    // covers the remaining sources.
    val containers: List<Container> =
        listOfNotNull(SessionCache.capturedEnderItems, CaptureController.gateway.player?.inventory)
    collectMapIDsFromCapturedItems(entities, containers, SessionCache.mapIDs)
}
