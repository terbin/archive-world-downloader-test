package world.thearchive.wdl.storage

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FolderZipperTest {
    @Test
    fun `session lock is skipped by exact name while near-miss names are archived`(
        @TempDir workspace: Path,
    ) {
        val sourceRoot = Files.createDirectories(workspace.resolve("world"))
        Files.writeString(sourceRoot.resolve("session.lock"), "lock")
        // The skip must stay an exact match: a substring filter would also drop
        // real user files that merely contain the name.
        Files.writeString(sourceRoot.resolve("my-session.lock-backup"), "user data")

        assertEquals(listOf("my-session.lock-backup"), zipEntryNames(sourceRoot, workspace))
    }

    @Test
    fun `crash sentinel is never archived`(
        @TempDir workspace: Path,
    ) {
        val sourceRoot = Files.createDirectories(workspace.resolve("world"))
        val wdlDirectory = Files.createDirectories(sourceRoot.resolve("wdl"))
        Files.writeString(wdlDirectory.resolve(SessionSentinel.SENTINEL_NAME), "{}")
        Files.writeString(sourceRoot.resolve("keep.txt"), "keep")

        // On POSIX the leading-dot hidden skip would also exclude the sentinel;
        // the dedicated guard exists for platforms where a leading dot does not
        // count as hidden. This pins the outcome, not which check catches it.
        assertEquals(listOf("keep.txt"), zipEntryNames(sourceRoot, workspace))
    }

    @Test
    fun `hidden files are not archived`(
        @TempDir workspace: Path,
    ) {
        val sourceRoot = Files.createDirectories(workspace.resolve("world"))
        Files.writeString(sourceRoot.resolve(".hidden"), "secret")
        Files.writeString(sourceRoot.resolve("visible.txt"), "visible")

        assertEquals(listOf("visible.txt"), zipEntryNames(sourceRoot, workspace))
    }

    @Test
    fun `nested files archive under forward-slash relative entry names with content intact`(
        @TempDir workspace: Path,
    ) {
        val sourceRoot = Files.createDirectories(workspace.resolve("world"))
        Files.writeString(sourceRoot.resolve("level.dat"), "root file")
        val region = Files.createDirectories(sourceRoot.resolve("region"))
        Files.writeString(region.resolve("r.0.0.mca"), "region file")

        val destZip = workspace.resolve("out.zip")
        FolderZipper.zipFolder(sourceRoot, destZip, {}, false)

        ZipFile(destZip.toFile()).use { zip ->
            val contentByName =
                zip
                    .entries()
                    .asSequence()
                    .associate { it.name to zip.getInputStream(it).readAllBytes().decodeToString() }
            assertEquals(
                mapOf("level.dat" to "root file", "region/r.0.0.mca" to "region file"),
                contentByName,
            )
        }
    }

    @Test
    fun `progress climbs monotonically to one`(
        @TempDir workspace: Path,
    ) {
        val sourceRoot = Files.createDirectories(workspace.resolve("world"))
        Files.writeString(sourceRoot.resolve("a.txt"), "a".repeat(100))
        Files.writeString(sourceRoot.resolve("b.txt"), "b".repeat(300))

        val fractions = mutableListOf<Float>()
        FolderZipper.zipFolder(sourceRoot, workspace.resolve("out.zip"), fractions::add, false)

        assertTrue(fractions.isNotEmpty())
        assertTrue(fractions.zipWithNext().all { (previous, next) -> previous <= next })
        assertEquals(1.0f, fractions.last())
    }

    @Test
    fun `a symlink to a file outside the source root is skipped rather than followed`(
        @TempDir workspace: Path,
    ) {
        val sourceRoot = Files.createDirectories(workspace.resolve("world"))
        Files.writeString(sourceRoot.resolve("level.dat"), "world data")
        val outsideFile = Files.writeString(workspace.resolve("outside.txt"), "outside sentinel content")
        createSymbolicLinkOrSkip(sourceRoot.resolve("planted-link"), outsideFile)

        val fractions = mutableListOf<Float>()
        val destZip = workspace.resolve("out.zip")
        FolderZipper.zipFolder(sourceRoot, destZip, fractions::add, false)

        // Files.newInputStream follows symlinks, so without the skip the link
        // target's content would be archived under an in-root entry name.
        ZipFile(destZip.toFile()).use { zip ->
            val contentByName =
                zip
                    .entries()
                    .asSequence()
                    .associate { it.name to zip.getInputStream(it).readAllBytes().decodeToString() }
            assertEquals(setOf("level.dat"), contentByName.keys)
            assertTrue(contentByName.values.none { it.contains("outside sentinel content") })
        }
        // The skipped symlink stays out of the progress denominator too: counting
        // its target size while only the real file is archived would leave the
        // reported fraction short of one.
        assertEquals(1.0f, fractions.last())
    }

    @Test
    fun `a symlink to an outside directory is not descended into`(
        @TempDir workspace: Path,
    ) {
        val sourceRoot = Files.createDirectories(workspace.resolve("world"))
        Files.writeString(sourceRoot.resolve("level.dat"), "world data")
        val outsideDirectory = Files.createDirectories(workspace.resolve("outside"))
        Files.writeString(outsideDirectory.resolve("secret.txt"), "outside sentinel content")
        createSymbolicLinkOrSkip(sourceRoot.resolve("planted-directory-link"), outsideDirectory)

        val destZip = workspace.resolve("out.zip")
        FolderZipper.zipFolder(sourceRoot, destZip, {}, false)

        // Also pins that the walk runs without FOLLOW_LINKS: with it, the
        // walk would descend into the linked directory and hand visitFile its
        // regular files, which the symlink skip alone cannot catch.
        ZipFile(destZip.toFile()).use { zip ->
            val contentByName =
                zip
                    .entries()
                    .asSequence()
                    .associate { it.name to zip.getInputStream(it).readAllBytes().decodeToString() }
            assertEquals(setOf("level.dat"), contentByName.keys)
            assertTrue(contentByName.values.none { it.contains("outside sentinel content") })
        }
    }

    @Test
    fun `a plain file is rejected as source root`(
        @TempDir workspace: Path,
    ) {
        val file = workspace.resolve("not-a-directory.txt")
        Files.writeString(file, "file")
        assertFailsWith<IllegalArgumentException> {
            FolderZipper.zipFolder(file, workspace.resolve("out.zip"), {}, false)
        }
    }

    private fun createSymbolicLinkOrSkip(
        link: Path,
        target: Path,
    ): Path =
        try {
            Files.createSymbolicLink(link, target)
        } catch (e: UnsupportedOperationException) {
            Assumptions.abort("symlink creation is unsupported on this filesystem: ${e.message}")
        } catch (e: IOException) {
            Assumptions.abort("symlink creation failed on this filesystem: ${e.message}")
        }

    private fun zipEntryNames(
        sourceRoot: Path,
        workspace: Path,
    ): List<String> {
        val destZip = workspace.resolve("entry-names.zip")
        FolderZipper.zipFolder(sourceRoot, destZip, {}, false)
        return ZipFile(destZip.toFile()).use { zip ->
            zip
                .entries()
                .asSequence()
                .map { it.name }
                .sorted()
                .toList()
        }
    }
}
