package world.thearchive.wdl.storage

import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.capture.Notifier
import world.thearchive.wdl.capture.SessionStatistics
import world.thearchive.wdl.config
import world.thearchive.wdl.storage.FolderZipper
import world.thearchive.wdl.storage.Storable
import world.thearchive.wdl.storage.StoragePipeline
import java.io.IOException
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal class WorldArchiveStorable(
    // mc.levelSource.baseDir snapshot, captured on the render thread at
    // stop() so store() on IO does not reach mc.* for the zip path.
    private val savesDirectory: Path,
) : Storable,
    HudStorable {
    private var capturedZipName: String? = null

    override fun shouldStore() = config.download.output.archiveAsZip

    override val category: String = "wdl.hud.stage.compressing"

    override fun store(session: LevelStorageSource.LevelStorageAccess) {
        val base =
            if (config.download.output.appendZipTimestampSuffix) {
                "${CaptureController.currentLevelName}-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("HHmm"))}"
            } else {
                CaptureController.currentLevelName
            }
        val rootPath = session.getLevelPath(LevelResource.ROOT)

        try {
            capturedZipName = FolderZipper.resolveUniqueZipName(base)
            val zipPath = savesDirectory.resolve(capturedZipName!!)
            FolderZipper.zipFolder(
                rootPath,
                zipPath,
                StoragePipeline::recordWithinFraction,
                config.debug.logCompressionProgress,
            )
            Notifier.sendDownloadDone(
                name = CaptureController.currentLevelName,
                chunks = SessionStatistics.chunks.values.sumOf { it.size },
                entities = SessionStatistics.entities.size,
                containers = SessionStatistics.containers.get(),
                dimensions = SessionStatistics.dimensions,
                elapsed = SessionStatistics.duration,
            )
            Notifier.sendSavedZip(capturedZipName!!, savesDirectory.toFile())
            Notifier.sendCompressedToast(
                chunks = SessionStatistics.chunks.values.sumOf { it.size },
                elapsed = SessionStatistics.duration,
                zipName = capturedZipName!!,
            )
        } catch (e: IOException) {
            Notifier.sendError("wdl.log.error.failed_to_zip", rootPath, e.localizedMessage)
        }
    }
}
