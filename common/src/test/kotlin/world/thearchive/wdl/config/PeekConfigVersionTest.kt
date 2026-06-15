package world.thearchive.wdl.config

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import world.thearchive.wdl.TestFixtures
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PeekConfigVersionTest {
    @Test
    fun `missing file returns null`(
        @TempDir directory: Path,
    ) {
        assertNull(peekConfigVersion(directory.resolve("absent.json")))
    }

    @Test
    fun `empty file returns null`(
        @TempDir directory: Path,
    ) {
        val path = directory.resolve(TestFixtures.CONFIG_FILE_NAME)
        Files.createFile(path)
        assertNull(peekConfigVersion(path))
    }

    @Test
    fun `JsonNull root returns 0`(
        @TempDir directory: Path,
    ) {
        val path = directory.resolve(TestFixtures.CONFIG_FILE_NAME)
        Files.writeString(path, "null")
        assertEquals(0, peekConfigVersion(path))
    }

    @Test
    fun `non-object root returns 0`(
        @TempDir directory: Path,
    ) {
        val path = directory.resolve(TestFixtures.CONFIG_FILE_NAME)
        Files.writeString(path, "[1, 2, 3]")
        assertEquals(0, peekConfigVersion(path))
    }

    @Test
    fun `object without config_version returns 0`(
        @TempDir directory: Path,
    ) {
        val path = directory.resolve(TestFixtures.CONFIG_FILE_NAME)
        Files.writeString(path, """{"capture": {}}""")
        assertEquals(0, peekConfigVersion(path))
    }

    @Test
    fun `config_version JsonNull value returns 0`(
        @TempDir directory: Path,
    ) {
        val path = directory.resolve(TestFixtures.CONFIG_FILE_NAME)
        Files.writeString(path, """{"config_version": null}""")
        assertEquals(0, peekConfigVersion(path))
    }

    @Test
    fun `config_version 1 returns 1`(
        @TempDir directory: Path,
    ) {
        val path = directory.resolve(TestFixtures.CONFIG_FILE_NAME)
        Files.writeString(path, """{"config_version": ${TestFixtures.CONFIG_VERSION}}""")
        assertEquals(TestFixtures.CONFIG_VERSION, peekConfigVersion(path))
    }

    @Test
    fun `corrupt JSON returns null`(
        @TempDir directory: Path,
    ) {
        val path = directory.resolve(TestFixtures.CONFIG_FILE_NAME)
        Files.writeString(path, "{not json")
        assertNull(peekConfigVersion(path))
    }

    @Test
    fun `non-numeric config_version returns null`(
        @TempDir directory: Path,
    ) {
        val path = directory.resolve(TestFixtures.CONFIG_FILE_NAME)
        Files.writeString(path, """{"config_version": "abc"}""")
        assertNull(peekConfigVersion(path))
    }

    @Test
    fun `boolean config_version returns null`(
        @TempDir directory: Path,
    ) {
        val path = directory.resolve(TestFixtures.CONFIG_FILE_NAME)
        Files.writeString(path, """{"config_version": true}""")
        assertNull(peekConfigVersion(path))
    }

    @Test
    fun `object config_version returns null`(
        @TempDir directory: Path,
    ) {
        val path = directory.resolve(TestFixtures.CONFIG_FILE_NAME)
        Files.writeString(path, """{"config_version": {}}""")
        assertNull(peekConfigVersion(path))
    }
}
