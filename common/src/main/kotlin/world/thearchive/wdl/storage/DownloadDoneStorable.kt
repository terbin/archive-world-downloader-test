package world.thearchive.wdl.storage

import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.capture.Notifier
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.config
import world.thearchive.wdl.storage.Storable

internal class DownloadDoneStorable : Storable {
    override fun shouldStore() = true

    override fun store(session: LevelStorageSource.LevelStorageAccess) {
        if (config.download.output.archiveAsZip) return
        Notifier.sendDownloadDone(
            name = CaptureController.currentLevelName,
            chunks = SessionStatistics.chunks.values.sumOf { it.size },
            entities = SessionStatistics.entities.size,
            containers = SessionStatistics.containers.get(),
            dimensions = SessionStatistics.dimensions,
            elapsed = SessionStatistics.duration,
        )
        Notifier.sendSavedFolder(CaptureController.currentLevelName, session.getLevelPath(LevelResource.ROOT).toFile())
        Notifier.sendUncompressedToast(
            name = CaptureController.currentLevelName,
            chunks = SessionStatistics.chunks.values.sumOf { it.size },
            elapsed = SessionStatistics.duration,
        )
    }
}
