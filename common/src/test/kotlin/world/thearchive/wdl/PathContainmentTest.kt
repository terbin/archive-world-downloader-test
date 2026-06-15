package world.thearchive.wdl

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Behavioral pins for the loaded-world collision guard. The comparison must be
// filesystem identity, not path-string equality: the bug it guards against only
// reproduces on a case-insensitive filesystem, where two unequal path strings
// can name the same locked world folder.
class PathContainmentTest {
    @Test
    fun `same directory reached through an aliased path is recognized`(
        @TempDir workspace: Path,
    ) {
        val world = Files.createDirectory(workspace.resolve("world"))
        // workspace/world/../world locates the same directory but is an unequal
        // Path object, so a string-equality check would miss it.
        val aliased = workspace.resolve("world").resolve("..").resolve("world")

        assertTrue(world.isSameDirectoryAs(aliased))
    }

    @Test
    fun `distinct directories are not the same`(
        @TempDir workspace: Path,
    ) {
        val alpha = Files.createDirectory(workspace.resolve("alpha"))
        val beta = Files.createDirectory(workspace.resolve("beta"))

        assertFalse(alpha.isSameDirectoryAs(beta))
    }

    @Test
    fun `a target that does not exist is not the same`(
        @TempDir workspace: Path,
    ) {
        val world = Files.createDirectory(workspace.resolve("world"))
        val ghost = workspace.resolve("ghost")

        assertFalse(world.isSameDirectoryAs(ghost))
    }

    @Test
    fun `a null target is not the same`(
        @TempDir workspace: Path,
    ) {
        val world = Files.createDirectory(workspace.resolve("world"))

        assertFalse(world.isSameDirectoryAs(null))
    }
}
