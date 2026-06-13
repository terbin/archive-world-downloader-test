package world.thearchive.wdl.capture

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IsValidPngTest {
    @Test
    fun `valid magic plus plausible payload passes`() {
        val bytes = IconBytes.pngMagic + ByteArray(120) { 0x42 }
        assertTrue(IconBytes.isValidPng(bytes))
    }

    @ParameterizedTest(name = "magic byte flipped at position {0} is rejected")
    @ValueSource(ints = [0, 1, 2, 3, 4, 5, 6, 7])
    fun `magic byte flipped at any position is rejected`(position: Int) {
        val bytes = IconBytes.pngMagic.copyOf() + ByteArray(64)
        bytes[position] = (bytes[position].toInt() xor 0x01).toByte()
        assertFalse(IconBytes.isValidPng(bytes))
    }

    @Test
    fun `empty array is rejected`() {
        assertFalse(IconBytes.isValidPng(ByteArray(0)))
    }

    @Test
    fun `magic-size minus one is one short of magic and rejected`() {
        assertFalse(IconBytes.isValidPng(IconBytes.pngMagic.copyOf(IconBytes.pngMagic.size - 1)))
    }

    @Test
    fun `oversize array one past the cap is rejected`() {
        val bytes = IconBytes.pngMagic + ByteArray(IconBytes.MAX_ICON_BYTES + 1 - IconBytes.pngMagic.size)
        assertFalse(IconBytes.isValidPng(bytes))
    }

    @Test
    fun `boundary size equal to the cap is accepted`() {
        val bytes = IconBytes.pngMagic + ByteArray(IconBytes.MAX_ICON_BYTES - IconBytes.pngMagic.size)
        assertTrue(IconBytes.isValidPng(bytes))
    }

    @Test
    fun `bare magic with no payload is accepted`() {
        assertTrue(IconBytes.isValidPng(IconBytes.pngMagic.copyOf()))
    }
}
