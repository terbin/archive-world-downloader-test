package world.thearchive.wdl.config

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WdlConfigStoreTest {
    @Test
    fun `missing file resets the live config to defaults and reports success`(
        @TempDir workspace: Path,
    ) {
        loadDirtyConfig(workspace)

        assertTrue(WdlConfigStore.load(workspace.resolve("absent.json")))
        assertEquals(WdlConfigStore.defaults().configVersion, WdlConfigStore.instance().configVersion)
    }

    @Test
    fun `empty file resets the live config to defaults and reports success`(
        @TempDir workspace: Path,
    ) {
        loadDirtyConfig(workspace)
        val empty = workspace.resolve("empty.json")
        Files.createFile(empty)

        assertTrue(WdlConfigStore.load(empty))
        assertEquals(WdlConfigStore.defaults().configVersion, WdlConfigStore.instance().configVersion)
    }

    @Test
    fun `valid json becomes the live config and reports success`(
        @TempDir workspace: Path,
    ) {
        val file = workspace.resolve("wdl.json")
        Files.writeString(file, """{"config_version": 7, "download": {"auto_download": true}}""")

        assertTrue(WdlConfigStore.load(file))
        assertEquals(7, WdlConfigStore.instance().configVersion)
        assertTrue(WdlConfigStore.instance().download.autoDownload)
    }

    @Test
    fun `json null literal resets the live config to defaults and reports failure`(
        @TempDir workspace: Path,
    ) {
        loadDirtyConfig(workspace)
        // Gson maps a bare null document to a null object without throwing, so
        // this exercises the parsed-is-null branch rather than the catch blocks.
        val file = workspace.resolve("wdl.json")
        Files.writeString(file, "null")

        assertFalse(WdlConfigStore.load(file))
        assertEquals(WdlConfigStore.defaults().configVersion, WdlConfigStore.instance().configVersion)
    }

    @Test
    fun `malformed json reports failure and leaves the live config untouched`(
        @TempDir workspace: Path,
    ) {
        val dirtyVersion = loadDirtyConfig(workspace)
        val file = workspace.resolve("wdl.json")
        Files.writeString(file, "{ not json")

        // The caller deletes the broken file on a false return; the
        // JsonParseException path must leave the in-memory config as it was
        // rather than resetting it, unlike the missing, empty, and parsed-null
        // paths above.
        assertFalse(WdlConfigStore.load(file))
        assertEquals(dirtyVersion, WdlConfigStore.instance().configVersion)
    }

    @Test
    fun `unknown enum value deep in the config reports failure`(
        @TempDir workspace: Path,
    ) {
        // WdlConfigGsonTest pins that the enum adapter throws at unit level;
        // this pins that the throw propagates out of a full-document parse into
        // the store's fallback instead of being swallowed along the way.
        val file = workspace.resolve("wdl.json")
        Files.writeString(file, """{"display": {"hud_position": {"anchor": "TOP_MIDDLE"}}}""")

        assertFalse(WdlConfigStore.load(file))
    }

    @Test
    fun `unreadable path reports failure and leaves the live config untouched`(
        @TempDir workspace: Path,
    ) {
        val dirtyVersion = loadDirtyConfig(workspace)
        // A directory passes the existence and non-zero-size gates but fails
        // Files.readString, reaching the IOException fallback without relying
        // on permission bits the host filesystem may not honor.
        assertFalse(WdlConfigStore.load(workspace))
        // The IOException path leaves the in-memory config untouched too.
        assertEquals(dirtyVersion, WdlConfigStore.instance().configVersion)
    }

    // WdlConfigStore is a singleton, so a defaults-reset is only observable
    // after the live config has been steered away from defaults first. Returns
    // the steered version so a caller can assert live stayed there.
    private fun loadDirtyConfig(workspace: Path): Int {
        val dirty = workspace.resolve("dirty.json")
        val dirtyVersion = WdlConfigStore.defaults().configVersion + 1
        Files.writeString(dirty, """{"config_version": $dirtyVersion}""")
        check(WdlConfigStore.load(dirty)) { "fixture config failed to load" }
        check(WdlConfigStore.instance().configVersion == dirtyVersion)
        return dirtyVersion
    }
}
