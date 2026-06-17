package world.thearchive.wdl.config

import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import world.thearchive.wdl.log
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal const val CURRENT_CONFIG_VERSION = 1

// Loads the on-disk config with version-aware backup orchestration. Recovers
// in place when the file is broken: the prior contents are copied aside, the
// source is deleted, and the next save writes a clean defaults file. Never
// blocks startup, since wdl.json holds preferences rather than user data.
internal fun loadAndMigrate(): WdlConfig {
    val path = configFilePath()

    // Back up the user's wdl.json BEFORE the load if the file has any content
    // and is either an old schema or unparseable. Otherwise a successful load
    // followed by a same-schema save would overwrite the prior contents with
    // a no-op rewrite, losing any hand edits.
    val priorVersion = peekConfigVersion(path)
    val hasContent =
        try {
            Files.exists(path) && Files.size(path) > 0L
        } catch (e: IOException) {
            log.warn("Could not stat ${path.fileName} pre-backup; skipping copy aside.", e)
            false
        }
    if (hasContent && (priorVersion == null || priorVersion < CURRENT_CONFIG_VERSION)) {
        ConfigBackup.tryBackupConfigOnDisk(fromVersion = priorVersion ?: (CURRENT_CONFIG_VERSION - 1))
    }

    if (!WdlConfigStore.load()) {
        log.error(
            "Failed to deserialize ${path.fileName}; resetting to defaults. " +
                "Prior contents preserved at wdl.backup-v*.json if the backup step succeeded.",
        )
        try {
            Files.deleteIfExists(path)
        } catch (e: IOException) {
            log.warn("Could not delete broken ${path.fileName}; defaults will be written on the next save.", e)
        }
    }

    val config = WdlConfigStore.instance()
    if (config.configVersion < CURRENT_CONFIG_VERSION) {
        // No per-version migration logic yet. When future schema bumps need
        // field-level migration, branch on config.configVersion before stamping,
        // e.g. `if (config.configVersion < 2) migrateV1toV2(config)`.
        config.configVersion = CURRENT_CONFIG_VERSION
        // Don't block startup on save failure: the in-memory config is correct
        // for this session, and peekConfigVersion will re-detect the unwritten
        // version on the next launch and re-run this idempotent branch.
        try {
            WdlConfigStore.save()
        } catch (e: Exception) {
            log.error("Failed to persist post-migration wdl.json; will retry on next launch", e)
        }
    }
    return config
}

// Returns null when the file does not exist, is empty, or cannot be parsed.
// Returns 0 only when the file is well-formed JSON but lacks `config_version`
// (or holds a non-numeric value there): a hand-edit anomaly is recovered like
// an older-than-current schema rather than blocking startup.
internal fun peekConfigVersion(path: Path): Int? {
    if (!Files.exists(path)) return null
    return try {
        if (Files.size(path) == 0L) return null
        val root = JsonParser.parseString(Files.readString(path))
        if (!root.isJsonObject) return 0
        val versionEl = root.asJsonObject.get("config_version") ?: return 0
        if (versionEl.isJsonNull) return 0
        if (!versionEl.isJsonPrimitive || !versionEl.asJsonPrimitive.isNumber) {
            log.warn("config_version in ${path.fileName} is not a number: $versionEl. Treating as broken.")
            return null
        }
        versionEl.asInt
    } catch (e: IOException) {
        log.warn("Failed to read ${path.fileName} while peeking config_version: ${e.message}", e)
        null
    } catch (e: JsonParseException) {
        log.warn("Failed to parse ${path.fileName} while peeking config_version: ${e.message}. Treating as broken.")
        null
    }
}
