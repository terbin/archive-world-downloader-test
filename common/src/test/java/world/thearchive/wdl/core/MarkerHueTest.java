package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Pins the choosable overlay marker hues by exact hex through the enum's
 * {@code rgb()} accessor: the three brand defaults plus the curated four-hue Okabe-Ito alternative set.
 * Config stores the enum constant; consumers read {@code rgb()} at the draw site (no RGB round-trip).
 */
class MarkerHueTest {
    @Test
    void markerHuesExposeTheirRgb() {
        assertEquals(0xDE0000, MarkerHue.RED.rgb());
        assertEquals(0x8A5CFF, MarkerHue.VIOLET.rgb());
        assertEquals(0x5BC0BE, MarkerHue.TEAL.rgb());
        assertEquals(0xF0E442, MarkerHue.YELLOW.rgb());
        assertEquals(0x0072B2, MarkerHue.BLUE.rgb());
        assertEquals(0xCC79A7, MarkerHue.REDDISH_PURPLE.rgb());
        assertEquals(0xFFFFFF, MarkerHue.WHITE.rgb());
    }

    @Test
    void markerHuesAreRgbOnly() {
        for (MarkerHue hue : MarkerHue.values()) {
            assertEquals(0, hue.rgb() & ~0xFFFFFF, hue + " must store RGB only (no alpha byte)");
        }
    }

    @Test
    void theCuratedSetIsExactlySeven() {
        // Three brand defaults + four Okabe-Ito alternatives; the 8-hue set is deliberately NOT re-expanded.
        assertEquals(7, MarkerHue.values().length);
    }

    @Test
    void presetCycleIsTheBrandDefaultThenTheFourOkabeAlternatives() {
        assertEquals(Arrays.asList(MarkerHue.RED, MarkerHue.YELLOW, MarkerHue.BLUE, MarkerHue.REDDISH_PURPLE,
                MarkerHue.WHITE), MarkerHue.presetCycle(MarkerHue.RED));
        assertEquals(Arrays.asList(MarkerHue.VIOLET, MarkerHue.YELLOW, MarkerHue.BLUE, MarkerHue.REDDISH_PURPLE,
                MarkerHue.WHITE), MarkerHue.presetCycle(MarkerHue.VIOLET));
        assertEquals(Arrays.asList(MarkerHue.TEAL, MarkerHue.YELLOW, MarkerHue.BLUE, MarkerHue.REDDISH_PURPLE,
                MarkerHue.WHITE), MarkerHue.presetCycle(MarkerHue.TEAL));
    }

    @Test
    void presetCycleNeverSurfacesAnotherRolesBrandHue() {
        // A marker row steps a five-entry list, never MarkerHue.values(), so one role's cycle never
        // lands on another role's signature brand hue.
        List<MarkerHue> unscanned = MarkerHue.presetCycle(MarkerHue.RED);
        assertEquals(5, unscanned.size());
        assertFalse(unscanned.contains(MarkerHue.VIOLET), "the unscanned cycle omits the recovered brand hue");
        assertFalse(unscanned.contains(MarkerHue.TEAL), "the unscanned cycle omits the XaeroPlus brand hue");
    }
}
