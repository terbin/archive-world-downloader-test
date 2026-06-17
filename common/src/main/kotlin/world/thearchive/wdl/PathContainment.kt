package world.thearchive.wdl

import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.isSameFileAs

// Resolves name under this base directory and refuses any result that
// escapes the base (a `..` segment, an absolute path, a symlink dance). Both
// sides are normalized before the prefix check so a sanitizer regression that
// leaks "../foo" gets caught here at the write site instead of escaping the
// saves directory. Returns null when containment fails.
internal fun Path.resolveContained(name: String): Path? {
    val root = this.normalize()
    val resolved = this.resolve(name).normalize()
    return if (resolved.startsWith(root)) resolved else null
}

// True when both paths locate the same directory on disk. Compared through
// isSameFileAs (filesystem identity) rather than path-string equality so a
// case-only difference on a case-insensitive filesystem (Windows) still counts
// as one folder; that is exactly where downloading into the loaded world
// collides with the integrated server's session.lock. A null other, or one that
// does not exist, cannot be the always-present loaded world, so both answer
// false instead of throwing.
internal fun Path.isSameDirectoryAs(other: Path?): Boolean {
    if (other == null) return false
    return try {
        this.isSameFileAs(other)
    } catch (_: IOException) {
        false
    }
}
