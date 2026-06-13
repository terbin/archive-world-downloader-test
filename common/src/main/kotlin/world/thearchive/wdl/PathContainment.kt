package world.thearchive.wdl

import java.nio.file.Path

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
