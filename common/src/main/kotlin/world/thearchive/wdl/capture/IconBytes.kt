package world.thearchive.wdl.capture

// PNG header magic + the per-icon size cap shared across the eager
// icon.png write path (CaptureController.writeIconAtStart -> sourceIconBytes)
// and the download screen's existing-world favicon decode path
// (DownloadScreen.readIconBytes). Lives outside CaptureController so a future
// test of PNG validation does not need to load CaptureController (with its
// lateinit config and singleton mc references) just to reach the magic.
internal object IconBytes {
    val pngMagic =
        byteArrayOf(
            0x89.toByte(),
            0x50,
            0x4E,
            0x47,
            0x0D,
            0x0A,
            0x1A,
            0x0A,
        )
    const val MAX_ICON_BYTES = 256 * 1024

    fun isValidPng(bytes: ByteArray): Boolean {
        if (bytes.size < pngMagic.size || bytes.size > MAX_ICON_BYTES) return false
        for (i in pngMagic.indices) if (bytes[i] != pngMagic[i]) return false
        return true
    }
}
