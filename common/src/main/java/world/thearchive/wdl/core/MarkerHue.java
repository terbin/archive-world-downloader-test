package world.thearchive.wdl.core;

import java.util.Arrays;
import java.util.List;

/**
 * The choosable overlay marker hues: the only meaning-bearing overlay
 * markers take a user-chosen hue, so a viewer with a colour-vision deficiency can cycle any marker to a
 * distinct alternative without a separate global theme. Each marker role cycles its own brand default
 * ({@link #RED}, {@link #VIOLET}, {@link #TEAL}) plus the four curated Okabe-Ito alternatives
 * ({@link #YELLOW}, {@link #BLUE}, {@link #REDDISH_PURPLE}, {@link #WHITE}). The full eight-hue Okabe-Ito
 * set is deliberately NOT re-expanded: its near-duplicates of the brand hues are dropped, and {@code WHITE}
 * stands in for the unusable black slot on dark overlay surfaces.
 *
 * <p>Config stores the chosen constant directly; consumers read {@link #rgb()} at the draw site, with no
 * RGB round-trip through the file. The value is RGB only ({@code 0xFF} alpha is forced when drawn).
 * Version-agnostic core: imports no {@code net.minecraft.*} type and stays Java-8-clean. The fixed brand
 * and semantic chrome lives in {@link BrandColors}.
 */
public enum MarkerHue {
    RED(0xDE0000),
    VIOLET(0x8A5CFF),
    TEAL(0x5BC0BE),
    YELLOW(0xF0E442),
    BLUE(0x0072B2),
    REDDISH_PURPLE(0xCC79A7),
    WHITE(0xFFFFFF);

    private final int rgb;

    MarkerHue(int rgb) {
        this.rgb = rgb;
    }

    /** This hue's RGB value (alpha is forced to {@code 0xFF} at the draw site). */
    public int rgb() {
        return rgb;
    }

    /**
     * The five-entry preset cycle a marker row steps: the row's own brand default first, then the four
     * curated Okabe-Ito alternatives. Deliberately not {@link #values()}: iterating the whole enum would surface
     * the other roles' brand hues ({@link #RED}/{@link #VIOLET}/{@link #TEAL}), the cross-contamination the
     * preset-only cycle rules out. Pass a role's brand default ({@code RED}, {@code VIOLET}, or {@code TEAL}).
     */
    public static List<MarkerHue> presetCycle(MarkerHue brandDefault) {
        return Arrays.asList(brandDefault, YELLOW, BLUE, REDDISH_PURPLE, WHITE);
    }
}
