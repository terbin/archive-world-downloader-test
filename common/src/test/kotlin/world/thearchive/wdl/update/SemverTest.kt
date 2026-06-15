package world.thearchive.wdl.update

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SemverTest {
    @Test
    fun `equal releases compare equal`() {
        assertEquals(0, Semver.compare("1.0.0", "1.0.0"))
    }

    @Test
    fun `shorter and longer release strings with matching prefix compare equal`() {
        assertEquals(0, Semver.compare("1", "1.0.0"))
        assertEquals(0, Semver.compare("1.0", "1.0.0"))
    }

    @Test
    fun `major bump compares older as less than newer`() {
        assertTrue(Semver.compare("1.0.0", "2.0.0")!! < 0)
    }

    @Test
    fun `major bump compares newer as greater than older`() {
        assertTrue(Semver.compare("2.0.0", "1.0.0")!! > 0)
    }

    @Test
    fun `minor bump`() {
        assertTrue(Semver.compare("1.0.0", "1.1.0")!! < 0)
    }

    @Test
    fun `patch bump`() {
        assertTrue(Semver.compare("1.0.0", "1.0.1")!! < 0)
    }

    @Test
    fun `numeric sort for double-digit segment`() {
        assertTrue(Semver.compare("1.0.9", "1.0.10")!! < 0)
    }

    @Test
    fun `prerelease compares as less than release with the same release prefix`() {
        assertTrue(Semver.compare("1.0.0-rc.1", "1.0.0")!! < 0)
    }

    @Test
    fun `release compares as greater than prerelease with the same release prefix`() {
        assertTrue(Semver.compare("1.0.0", "1.0.0-rc.1")!! > 0)
    }

    @Test
    fun `two prerelease suffixes compare lexicographically`() {
        assertTrue(Semver.compare("1.0.0-alpha", "1.0.0-beta")!! < 0)
    }

    @Test
    fun `lowercase leading v is tolerated`() {
        assertEquals(0, Semver.compare("v1.0.0", "1.0.0"))
    }

    @Test
    fun `uppercase leading V is tolerated`() {
        assertEquals(0, Semver.compare("V1.0.0", "1.0.0"))
    }

    @Test
    fun `build metadata after plus is stripped`() {
        assertEquals(0, Semver.compare("1.0.0+abc", "1.0.0"))
        assertEquals(0, Semver.compare("1.0.0+abc", "1.0.0+xyz"))
    }

    @ParameterizedTest(name = "compare({0}, {1}) returns null")
    @CsvSource(
        "garbage, 1.0.0",
        "1.0.0,   garbage",
        "1.x.0,   1.0.0",
        "'',      1.0.0",
    )
    fun `malformed inputs return null`(
        left: String,
        right: String,
    ) {
        assertNull(Semver.compare(left, right))
    }

    @ParameterizedTest(name = "forDisplay({0}) returns {1}")
    @CsvSource(
        "v1.0.0,        1.0.0",
        "V1.0.0,        1.0.0",
        "1.0.0+abc.123, 1.0.0",
        "1.0.0-rc.1+abc, 1.0.0-rc.1",
        "'',            ''",
    )
    fun `forDisplay drops leading v and plus build`(
        input: String,
        expected: String,
    ) {
        assertEquals(expected, Semver.forDisplay(input))
    }
}
