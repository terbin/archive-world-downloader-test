package world.thearchive.wdl.config

import com.google.gson.JsonParseException
import world.thearchive.wdl.log
import world.thearchive.wdl.mc
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal fun configFilePath(): Path =
    mc.gameDirectory
        .toPath()
        .resolve("config")
        .resolve("wdl.json")

// Singleton owner of the live WdlConfig instance. Exposes the
// instance()/defaults()/save()/load() surface the settings screen and
// WdlMigration call against. Eagerly constructed so callers reachable before
// initialize() (notably ModMenu's lazy screen factory) cannot observe an
// uninitialized handler.
internal object WdlConfigStore {
    private var live: WdlConfig = WdlConfig()
    private val default: WdlConfig = WdlConfig()

    fun instance(): WdlConfig = live

    fun defaults(): WdlConfig = default

    fun load(): Boolean = load(configFilePath())

    // Returns false when the on-disk file exists but cannot be parsed; the
    // caller (WdlMigration.loadAndMigrate) then deletes the broken file so the
    // next save writes a clean defaults snapshot. A missing or empty file is
    // not a failure: 'live' stays at the constructor defaults and the function
    // returns true. The path is a parameter rather than a configFilePath()
    // read so the parse and fallback logic stays free of client-bootstrap
    // state.
    fun load(path: Path): Boolean {
        return try {
            if (!Files.exists(path) || Files.size(path) == 0L) {
                live = WdlConfig()
                return true
            }
            val parsed = wdlConfigGson.fromJson(Files.readString(path), WdlConfig::class.java)
            if (parsed == null) {
                live = WdlConfig()
                return false
            }
            live = parsed
            true
        } catch (e: JsonParseException) {
            log.warn("Failed to parse wdl.json: ${e.message}", e)
            false
        } catch (e: IOException) {
            log.warn("Failed to read wdl.json: ${e.message}", e)
            false
        }
    }

    fun save() {
        val path = configFilePath()
        Files.createDirectories(path.parent)
        Files.writeString(path, wdlConfigGson.toJson(live))
    }
}
