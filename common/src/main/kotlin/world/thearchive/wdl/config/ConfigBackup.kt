package world.thearchive.wdl.config

import world.thearchive.wdl.log
import world.thearchive.wdl.mc
import java.io.IOException
import java.nio.file.Files

internal object ConfigBackup {
    internal const val CONFIG_FILE_NAME = "wdl.json"

    // First-backup-wins. If wdl.backup-v$fromVersion.json already exists, do
    // not overwrite it: that file is the user's last-known state, and a
    // repeated recovery loop (broken source + failing save) would otherwise
    // overwrite it with the same broken bytes on each launch. Returns true
    // when nothing needed copying or the copy succeeded; false only when an
    // IO error stopped a needed copy.
    fun tryBackupConfigOnDisk(fromVersion: Int): Boolean {
        val configDirectory = mc.gameDirectory.toPath().resolve("config")
        val source = configDirectory.resolve(CONFIG_FILE_NAME)
        if (!Files.exists(source)) return true

        val target = configDirectory.resolve("wdl.backup-v$fromVersion.json")
        if (Files.exists(target)) {
            log.info("Skipping backup: ${target.fileName} already exists; preserving the prior snapshot.")
            return true
        }
        return try {
            Files.copy(source, target)
            log.info("Backed up pre-v$fromVersion config to ${target.fileName}")
            true
        } catch (e: IOException) {
            log.error("Failed to back up wdl.json to ${target.fileName}: ${e.message}", e)
            false
        }
    }
}
