package world.thearchive.wdl.storage

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals

class WorldSizeScannerTest {
    @Test
    fun `sumFolderBytes sums regular files recursively`(
        @TempDir directory: Path,
    ) {
        Files.write(directory.resolve("a.bin"), ByteArray(100))
        val sub = Files.createDirectories(directory.resolve("region"))
        Files.write(sub.resolve("r.0.0.mca"), ByteArray(900))
        assertEquals(1000L, WorldSizeScanner.sumFolderBytes(directory))
    }

    @Test
    fun `sumFolderBytes is zero for empty directory`(
        @TempDir directory: Path,
    ) {
        assertEquals(0L, WorldSizeScanner.sumFolderBytes(directory))
    }

    @Test
    fun `sumFolderBytes returns zero for a missing path rather than throwing`(
        @TempDir directory: Path,
    ) {
        assertEquals(0L, WorldSizeScanner.sumFolderBytes(directory.resolve("does-not-exist")))
    }
}
