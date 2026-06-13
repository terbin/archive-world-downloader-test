package world.thearchive.wdl.gui

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import kotlin.test.assertEquals

class ByteFormatTest {
    @ParameterizedTest
    @CsvSource(
        "512,         '512 B'",
        "2048,        '2 KiB'",
        "1572864,     '1.5 MiB'",
        "2415919104,  '2.25 GiB'",
    )
    fun `formatBytes scales across units with ROOT locale`(
        bytes: Long,
        expected: String,
    ) {
        assertEquals(expected, formatBytes(bytes))
    }
}
