package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * The job-done toast copy is MC-free and unit-tested headless: the title and two-line body are wdl.toast
 * translation keys resolved here against the shipped en_us lang file, with the folder and zip destination
 * variants, the amber-over-default completion tint, the wholly-rust error tint, and the showToasts gate.
 */
class ToastCopyTest {
    private static final Map<String, String> LANG = loadLang();

    @Test
    void completionComposesTheTwoLineFolderBody() {
        ToastCopy toast = ToastCopy.completion(true, 12345, 247_000, "base_20260702");

        assertNotNull(toast);
        assertEquals("Download complete", requireKey(toast.titleKey()));
        assertEquals("chunks 12345 / 4:07\nSaved to base_20260702/", resolve(toast));
    }

    @Test
    void completionTintsOnlyTheInsertedArgumentsAmber() {
        ToastCopy toast = ToastCopy.completion(true, 12345, 247_000, "base_20260702");

        assertNotNull(toast);
        assertEquals(List.of("12345", "4:07", "base_20260702"), tintedTexts(toast, BrandColors.AMBER));
        assertEquals(3, tintedCount(toast), "the template text around the arguments stays default");
    }

    @Test
    void completionChunkCountReadsAsLabelThenNumber() {
        assertEquals("chunks 1 / 0:07\nSaved to w/", resolve(requireCompletion(1, 7_000)));
        assertEquals("chunks 2 / 0:07\nSaved to w/", resolve(requireCompletion(2, 7_000)));
        assertEquals("chunks 12345 / 0:07\nSaved to w/", resolve(requireCompletion(12345, 7_000)));
    }

    @Test
    void completionElapsedClampsNegativeToZero() {
        assertEquals("chunks 1 / 0:00\nSaved to w/", resolve(requireCompletion(1, -1)));
    }

    @Test
    void completionZipComposesSavedAsWithoutTheFolderSlash() {
        ToastCopy toast = ToastCopy.completionZip(true, 1, 7_000, "base.zip");

        assertNotNull(toast);
        assertEquals("Download complete", requireKey(toast.titleKey()));
        assertEquals("chunks 1 / 0:07\nSaved as base.zip", resolve(toast));
        assertEquals(List.of("1", "0:07", "base.zip"), tintedTexts(toast, BrandColors.AMBER));
    }

    @Test
    void partialComposesTheAmberIncompleteFolderToast() {
        ToastCopy toast = ToastCopy.partial(true, 343, 125_000, "base_20260702", false);

        assertNotNull(toast);
        assertEquals("Download incomplete", requireKey(toast.titleKey()));
        assertEquals("chunks 343 / 2:05\nSaved to base_20260702/", resolve(toast));
        assertEquals(OptionalInt.of(BrandColors.AMBER), toast.bodyColor());
    }

    @Test
    void partialUsesTheZipBodyWhenTheDownloadLandedAsZip() {
        ToastCopy toast = ToastCopy.partial(true, 343, 125_000, "base.zip", true);

        assertNotNull(toast);
        assertEquals("chunks 343 / 2:05\nSaved as base.zip", resolve(toast));
        assertEquals(OptionalInt.of(BrandColors.AMBER), toast.bodyColor());
    }

    @Test
    void partialGatedOffByShowToasts() {
        assertNull(ToastCopy.partial(false, 1, 7_000, "w", false));
    }

    @Test
    void errorBodyIsTheReasonRecoloredRustWhole() {
        ToastCopy toast = ToastCopy.error(true, SaveFailureReason.literal("disk full"));

        assertNotNull(toast);
        assertEquals("Download error", requireKey(toast.titleKey()));
        assertEquals("Save failed: disk full", resolve(toast));
        assertEquals(OptionalInt.of(BrandColors.RUST), toast.bodyColor());
        assertEquals(1, toast.arguments().size(), "the error body carries the reason and nothing else");
        assertEquals(OptionalInt.empty(), toast.arguments().get(0).color(), "the reason inherits the rust");
    }

    @Test
    void errorBodyKeysTheFilesystemCategoryReason() {
        ToastCopy toast = ToastCopy.error(true, SaveFailureReason.keyed("wdl.reason.access_denied"));

        assertNotNull(toast);
        assertEquals("Save failed: access denied", resolve(toast));
    }

    @Test
    void refuseTaintedResolvesTitleAndWhollyRustBody() {
        ToastCopy toast = ToastCopy.refuseTainted();

        assertNotNull(toast);
        assertEquals("Can't resume", requireKey(toast.titleKey()));
        assertEquals("This world was opened in singleplayer and may be contaminated. "
                + "Start a fresh download instead of resuming.", resolve(toast));
        assertEquals(OptionalInt.of(BrandColors.RUST), toast.bodyColor());
        assertEquals(List.of(), toast.arguments());
    }

    @Test
    void showToastsOffYieldsNothingToEnqueue() {
        assertNull(ToastCopy.completion(false, 1, 7_000, "w"));
        assertNull(ToastCopy.completionZip(false, 1, 7_000, "w.zip"));
        assertNull(ToastCopy.error(false, SaveFailureReason.literal("disk full")));
    }

    private static ToastCopy requireCompletion(int chunks, long elapsedMillis) {
        ToastCopy toast = ToastCopy.completion(true, chunks, elapsedMillis, "w");
        assertNotNull(toast);
        return toast;
    }

    /** Resolves a composed toast body to its en_us copy, failing on any key the lang file does not carry. */
    private static String resolve(ToastCopy toast) {
        Object[] resolvedArguments = new Object[toast.arguments().size()];
        int slot = 0;
        for (ToastCopy.Argument argument : toast.arguments()) {
            if (argument.translationKey() == null) {
                resolvedArguments[slot++] = argument.text();
            } else {
                String pattern = requireKey(argument.translationKey());
                resolvedArguments[slot++] = argument.text().isEmpty()
                        ? pattern
                        : String.format(Locale.ROOT, pattern, argument.text());
            }
        }
        return String.format(Locale.ROOT, requireKey(toast.bodyKey()), resolvedArguments);
    }

    private static String requireKey(String key) {
        String pattern = LANG.get(key);
        assertNotNull(pattern, "en_us.json is missing " + key);
        return pattern;
    }

    private static Map<String, String> loadLang() {
        InputStream stream = ToastCopyTest.class.getResourceAsStream("/assets/wdl/lang/en_us.json");
        if (stream == null) {
            throw new IllegalStateException("en_us.json not on the test classpath");
        }
        return new Gson().fromJson(new InputStreamReader(stream, StandardCharsets.UTF_8),
                new TypeToken<Map<String, String>>() {}.getType());
    }

    private static List<String> tintedTexts(ToastCopy toast, int colorRgb) {
        List<String> texts = new ArrayList<>();
        for (ToastCopy.Argument argument : toast.arguments()) {
            if (argument.color().isPresent() && argument.color().getAsInt() == colorRgb) {
                texts.add(argument.text());
            }
        }
        return texts;
    }

    private static int tintedCount(ToastCopy toast) {
        int count = 0;
        for (ToastCopy.Argument argument : toast.arguments()) {
            if (argument.color().isPresent()) {
                count++;
            }
        }
        return count;
    }
}
