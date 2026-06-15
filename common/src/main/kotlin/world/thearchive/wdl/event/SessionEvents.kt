@file:JvmName("SessionEvents")

package world.thearchive.wdl.event

import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.capture.Notifier
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.captureKey
import world.thearchive.wdl.config
import world.thearchive.wdl.downloadScreenKey
import world.thearchive.wdl.gui.DownloadScreen
import world.thearchive.wdl.gui.refreshMenuButton
import world.thearchive.wdl.mc
import world.thearchive.wdl.storage.CoverageScanner
import world.thearchive.wdl.storage.StoragePipeline
import world.thearchive.wdl.storage.cache.SessionCache
import world.thearchive.wdl.update.UpdateNotifier

fun onClientTickStart() {
    if (captureKey.consumeClick() && mc.level != null && mc.screen == null) {
        CaptureController.toggleCapture()
    }

    if (downloadScreenKey.consumeClick() && mc.level != null && mc.screen == null) {
        mc.setScreen(DownloadScreen)
    }

    // Must run before the !isCapturing guard: the most important refresh is
    // the true->false flip at drain end, which the guard would skip.
    refreshMenuButton()
}

fun onClientJoin() {
    StoragePipeline.doneLingerStartedAt = null
    // A prior capture's StoragePipeline drain may still be running; touching
    // SessionCache/lastStored/SessionStatistics here would zero DownloadDoneStorable's counters and
    // delete entity data in unprocessed chunks. The drain's own cleanup
    // clears SessionCache when it finishes, so the next capture starts clean.
    if (CaptureController.isCapturing) {
        // Surface the skip when autoDownload is enabled: the user opted in
        // to "capture on join" and would otherwise see no feedback.
        if (config.download.autoDownload) {
            Notifier.sendInfo("wdl.log.info.autodownload_skipped_drain_in_progress")
        }
        return
    }
    SessionCache.clear()
    SessionStatistics.reset()
    if (config.download.autoDownload) CaptureController.start()
    UpdateNotifier.maybeSendChat()
}

fun onClientDisconnect() {
    if (!CaptureController.isCapturing) return
    CaptureController.stop(CaptureController.InterruptionCause.Disconnect)
}

// Fires from ClientPacketListenerMixin at HEAD of handleRespawn, before MC
// discards the leaving dimension's ClientLevel by reference. Drains the leaving
// dimension's chunk wrappers so the capture does not depend on a loader behavior
// that may change: handleRespawn just calls Minecraft.setLevel (javap on
// 1.21.4 ClientPacketListener.handleRespawn) without invoking
// ClientChunkCache.drop / replaceWithPacketData / updateLoadDistance, which
// are today the only chunk-unload entry points for Fabric
// ClientChunkManagerMixin and NeoForge ClientChunkCache (javap on both at
// pinned versions). If either loader starts wiring an Unload from
// handleRespawn the explicit drain stays correct and the doubled emit
// simply re-writes the same chunk.
fun onPreRespawn() {
    if (!CaptureController.isCapturing) return
    val leavingDimension = mc.level?.dimension() ?: return
    SessionCache.drainLeavingDimension(leavingDimension)
}

// Fires from ClientPacketListenerMixin at RETURN of handleRespawn, after
// mc.level has swapped to the new dimension's ClientLevel. Seeds CoverageScanner
// for the new dimension so the XaeroPlus overlay shows previously downloaded
// chunks in the dimension the player just walked into. seededDimensions guards
// against double-seed when the player crosses back into a dimension seeded
// earlier this session.
//
// The seed itself walks a directory and reads region-file headers, so it
// must not run on the client thread; dispatch onto StoragePipeline's storage
// scope. The Level reference is snapshotted on the client thread before
// dispatch so the coroutine doesn't reach back into mc.*. sessionRoot is
// @Volatile on CaptureController.
fun onPostRespawn() {
    if (!CaptureController.isCapturing) return
    val sessionRoot = CaptureController.sessionRoot ?: return
    val level = mc.level ?: return
    StoragePipeline.launchOnIO { CoverageScanner.seedIfNeeded(sessionRoot, level) }
}
