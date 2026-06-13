package world.thearchive.wdl.update

// Hand-rolled semver-lite. Tolerates a leading "v"/"V", strips "+build"
// metadata, treats any "-suffix" prerelease as older than the bare release.
internal object Semver {
    fun compare(
        left: String,
        right: String,
    ): Int? {
        val parsedLeft = parse(left) ?: return null
        val parsedRight = parse(right) ?: return null
        val length = maxOf(parsedLeft.release.size, parsedRight.release.size)
        for (i in 0 until length) {
            val releaseValueLeft = parsedLeft.release.getOrElse(i) { 0 }
            val releaseValueRight = parsedRight.release.getOrElse(i) { 0 }
            if (releaseValueLeft != releaseValueRight) return releaseValueLeft.compareTo(releaseValueRight)
        }
        return when {
            parsedLeft.prerelease == null && parsedRight.prerelease == null -> 0
            parsedLeft.prerelease == null -> 1
            parsedRight.prerelease == null -> -1
            else -> parsedLeft.prerelease.compareTo(parsedRight.prerelease)
        }
    }

    fun forDisplay(raw: String): String {
        if (raw.isEmpty()) return raw
        val withoutV = if (raw.startsWith('v', ignoreCase = true)) raw.substring(1) else raw
        return withoutV.substringBefore('+')
    }

    private data class Parsed(
        val release: List<Int>,
        val prerelease: String?,
    )

    private fun parse(raw: String): Parsed? {
        if (raw.isEmpty()) return null
        val withoutV = if (raw.startsWith('v', ignoreCase = true)) raw.substring(1) else raw
        val withoutBuild = withoutV.substringBefore('+')
        val release = withoutBuild.substringBefore('-')
        val prerelease = withoutBuild.substringAfter('-', "").ifEmpty { null }
        if (release.isEmpty()) return null
        val releaseInts = release.split('.').map { it.toIntOrNull() ?: return null }
        return Parsed(releaseInts, prerelease)
    }
}
