package world.thearchive.wdl.storage

import net.minecraft.FileUtil
import world.thearchive.wdl.capture.Notifier
import world.thearchive.wdl.log
import world.thearchive.wdl.mc
import world.thearchive.wdl.toReadableByteCount
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.name

// Folder-to-zip mechanism shared by the post-capture archive
// (WorldArchiveStorable) and the pre-merge world backup (WorldBackup). It owns
// only the zip mechanism: collision-free name resolution, the walk / exclude /
// compress driver, and the per-file debug log that describes that driver.
// Progress reporting and success / error messaging are out of scope.
internal object FolderZipper {
    // Resolve a non-colliding "<base>.zip" within the saves directory via MC's own
    // FileUtil.findAvailableName, which appends " (n)" on collision and throws
    // IOException once it gives up rather than silently overwriting. The
    // previous hand-rolled loop hit a 100-collision valve that silently
    // overwrote the last candidate, letting a hostile process plant 100
    // sibling zips to steer the overwrite target onto an attacker-chosen
    // file.
    @Throws(IOException::class)
    fun resolveUniqueZipName(base: String): String = FileUtil.findAvailableName(mc.levelSource.baseDir, base, ".zip")

    // Zip every regular file under sourceRoot into destZip, reporting the running
    // fraction (0f..1f) through onProgress. session.lock, the crash sentinel, and
    // hidden files are never archived. Throws IOException if the output stream or
    // walk fails. MC does not ship a folder-to-zip helper that fits this driver
    // (per-entry exclude + progress reporting + crash-sentinel guard), so the
    // hand-roll stays deliberate; vanilla's archival paths are world-format
    // specific. logCompressionProgress is a parameter rather than a config read
    // so the zip driver stays free of client-bootstrap state.
    @Throws(IOException::class)
    fun zipFolder(
        sourceRoot: Path,
        destZip: Path,
        onProgress: (Float) -> Unit,
        logCompressionProgress: Boolean,
    ) {
        require(Files.isDirectory(sourceRoot)) { "sourceRoot must be a directory: $sourceRoot" }
        log.info("Zipping $sourceRoot to $destZip")

        val normalizedRoot = sourceRoot.normalize()

        // NOFOLLOW_LINKS keeps the symlinks visitFile skips out of the progress
        // denominator; isRegularFile would otherwise resolve a link to its target.
        val totalSize =
            Files.walk(sourceRoot).use { stream ->
                stream.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.mapToLong { Files.size(it) }.sum()
            }

        var totalZippedSize = 0L
        Files.newOutputStream(destZip).use { outStream ->
            ZipOutputStream(outStream).use { zipOut ->
                Files.walkFileTree(
                    sourceRoot,
                    object : SimpleFileVisitor<Path>() {
                        override fun visitFile(
                            file: Path,
                            attrs: BasicFileAttributes,
                        ): FileVisitResult {
                            // Never archive a symlink. The walk does not follow links (a
                            // link to a directory is not descended into and lands here as
                            // a plain visit), but Files.newInputStream would follow one,
                            // archiving its TARGET content under an in-root entry name and
                            // exposing attacker-chosen file content as if it were part of
                            // the captured world. A syntactic containment check on the
                            // entry path cannot catch this, because the walk only ever
                            // hands out root-resolved paths. MC never writes
                            // symlinks into a save directory, so a link under the capture
                            // folder is foreign content and skipping it loses nothing.
                            if (attrs.isSymbolicLink) {
                                log.warn("Skipping symlink in zip source: $file")
                                return FileVisitResult.CONTINUE
                            }
                            zipFile(file, normalizedRoot, zipOut)

                            totalZippedSize += Files.size(file)
                            val progress = totalZippedSize.toDouble() / totalSize
                            if (totalSize > 0) {
                                onProgress(progress.toFloat())
                            }
                            if (logCompressionProgress) {
                                val percentText = "%.2f".format(Locale.US, progress * 100)
                                val zipped = totalZippedSize.toReadableByteCount()
                                val total = totalSize.toReadableByteCount()
                                val fileSize = Files.size(file).toReadableByteCount()
                                log.info("$percentText% ($zipped/$total) Zipping file ${file.name} with size $fileSize")
                            }
                            return FileVisitResult.CONTINUE
                        }

                        override fun visitFileFailed(
                            file: Path,
                            exc: IOException,
                        ): FileVisitResult {
                            Notifier.sendError("wdl.log.error.failed_to_visit_file", file, exc.localizedMessage)
                            return FileVisitResult.CONTINUE
                        }
                    },
                )
            }
        }

        val zippedSize = totalZippedSize.toReadableByteCount()
        val destPath = destZip.toAbsolutePath()
        val destSize = Files.size(destZip).toReadableByteCount()
        log.info("Finished zipping $sourceRoot with size $zippedSize to $destPath with size $destSize")
    }

    @Throws(IOException::class)
    private fun zipFile(
        fileToZip: Path,
        normalizedRoot: Path,
        zipOut: ZipOutputStream,
    ) {
        // Exact-match the session.lock filter. The prior `contains("session.lock")`
        // would also skip an unrelated file named "my-session.lock-backup" and
        // could be tricked into dropping a real user file whose name happened to
        // contain the substring.
        if (fileToZip.fileName.toString() == "session.lock") return
        // Never archive the crash sentinel. On the post-capture path
        // finalizeSessionRecord() deletes it before the archive runs, so on a
        // clean finish it is already gone; this is the unconditional, platform-
        // independent guard for the path where that finalize throws before its
        // delete (relying on Files.isHidden below would skip it only where a
        // leading dot counts as hidden, i.e. not Windows).
        if (fileToZip.fileName.toString() == SessionSentinel.SENTINEL_NAME) return
        if (Files.isHidden(fileToZip)) return
        val entryName = normalizedRoot.relativize(fileToZip.normalize()).toString().replace('\\', '/')
        Files.newInputStream(fileToZip).use { inputStream ->
            zipOut.putNextEntry(ZipEntry(entryName))
            inputStream.copyTo(zipOut)
            zipOut.closeEntry()
        }
    }
}
