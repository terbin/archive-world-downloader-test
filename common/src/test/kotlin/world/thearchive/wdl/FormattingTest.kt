package world.thearchive.wdl

import org.junit.jupiter.api.Test
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class FormattingTest {
    @Test
    fun `byte counts below the unit render without a prefix`() {
        assertEquals("999 B", 999L.toReadableByteCount())
    }

    @Test
    fun `SI byte counts use 1000-based prefixes`() {
        assertEquals("1.5 kB", 1500L.toReadableByteCount(si = true))
        assertEquals("2.0 MB", 2_000_000L.toReadableByteCount(si = true))
    }

    @Test
    fun `binary byte counts use 1024-based i-suffixed prefixes`() {
        assertEquals("1.5 KiB", 1536L.toReadableByteCount(si = false))
    }

    @Test
    fun `decimal separator stays a point under a comma-separator default locale`() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            assertEquals("1.5 kB", 1500L.toReadableByteCount())
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `elapsed time renders minutes and seconds below an hour`() {
        assertEquals("0:59", formatElapsedTime(59.seconds))
        assertEquals("1:01", formatElapsedTime(61.seconds))
    }

    @Test
    fun `elapsed time gains the hour field at one hour`() {
        assertEquals("1:01:01", formatElapsedTime(3661.seconds))
    }

    @Test
    fun `boolean encodes as NBT byte one or zero`() {
        assertEquals(1.toByte(), true.toByte())
        assertEquals(0.toByte(), false.toByte())
    }
}
