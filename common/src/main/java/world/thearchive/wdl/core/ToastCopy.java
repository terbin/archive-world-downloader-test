package world.thearchive.wdl.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;

/**
 * The composed copy of one job-done toast (download complete or download error): a title key plus a two-line
 * body given as a wdl translation key whose en_us pattern is the template, filled by ordered arguments. Each
 * argument is a literal value or a keyed sub-pattern with one insert, and carries its {@link BrandColors} tint
 * or empty to inherit the body's. The completion body tints its inserted values amber over the default text
 * color; the error body is wholly rust. MC-free so every decision is headless-testable, and the
 * {@code showToasts} gate returns null when nothing is to be enqueued.
 */
public final class ToastCopy {
    /**
     * One argument of the body pattern: literal text when {@code translationKey} is null, else a keyed
     * sub-pattern with {@code text} as its single insert (empty when the sub-pattern has no slot).
     */
    public static final class Argument {
        private final @Nullable String translationKey;
        private final String text;
        private final OptionalInt color;

        private Argument(@Nullable String translationKey, String text, OptionalInt color) {
            this.translationKey = translationKey;
            this.text = text;
            this.color = color;
        }

        public @Nullable String translationKey() {
            return translationKey;
        }

        public String text() {
            return text;
        }

        /** The RGB tint from {@link BrandColors}, or empty to inherit the body's template tint. */
        public OptionalInt color() {
            return color;
        }
    }

    private final String titleKey;
    private final String bodyKey;
    private final OptionalInt bodyColor;
    private final List<Argument> arguments;

    private ToastCopy(String titleKey, String bodyKey, OptionalInt bodyColor, List<Argument> arguments) {
        this.titleKey = titleKey;
        this.bodyKey = bodyKey;
        this.bodyColor = bodyColor;
        this.arguments = Collections.unmodifiableList(arguments);
    }

    public String titleKey() {
        return titleKey;
    }

    public String bodyKey() {
        return bodyKey;
    }

    /** The tint of the body's template text, or empty for the vanilla default toast text color. */
    public OptionalInt bodyColor() {
        return bodyColor;
    }

    public List<Argument> arguments() {
        return arguments;
    }

    /** The completion toast for a download saved as a world folder, or null when {@code showToasts} is off. */
    public static @Nullable ToastCopy completion(boolean showToasts, int chunks, long elapsedMillis,
            String worldFolderName) {
        if (!showToasts) {
            return null;
        }
        return new ToastCopy("wdl.toast.complete.title", "wdl.toast.complete.body_folder", OptionalInt.empty(),
                statsArguments(chunks, elapsedMillis, worldFolderName));
    }

    /** The completion toast for a download landing as a zip file, or null when {@code showToasts} is off. */
    public static @Nullable ToastCopy completionZip(boolean showToasts, int chunks, long elapsedMillis,
            String zipFileName) {
        if (!showToasts) {
            return null;
        }
        return new ToastCopy("wdl.toast.complete.title", "wdl.toast.complete.body_zip", OptionalInt.empty(),
                statsArguments(chunks, elapsedMillis, zipFileName));
    }

    /**
     * The partial-finish toast for a download saved with some writes lost, wholly amber (the recoverable-state
     * tint, not the rust error tint), or null when {@code showToasts} is off. Reuses the completion body so the
     * stats still show what landed; {@code zip} selects the zip or folder destination line.
     */
    public static @Nullable ToastCopy partial(boolean showToasts, int chunks, long elapsedMillis,
            String destination, boolean zip) {
        if (!showToasts) {
            return null;
        }
        String bodyKey = zip ? "wdl.toast.complete.body_zip" : "wdl.toast.complete.body_folder";
        return new ToastCopy("wdl.toast.partial.title", bodyKey, OptionalInt.of(BrandColors.AMBER),
                statsArguments(chunks, elapsedMillis, destination));
    }

    /**
     * The refusal toast for a resume into a singleplayer-opened download, wholly rust. Unlike the job-done
     * toasts this is not gated by {@code showToasts}: a refusal is mandatory action feedback, not an optional
     * notification, so it always shows.
     */
    public static ToastCopy refuseTainted() {
        return new ToastCopy("wdl.refuse_tainted.title", "wdl.refuse_tainted.body",
                OptionalInt.of(BrandColors.RUST), new ArrayList<>());
    }

    /** The error toast carrying the failure reason, wholly rust, or null when {@code showToasts} is off. */
    public static @Nullable ToastCopy error(boolean showToasts, SaveFailureReason reason) {
        if (!showToasts) {
            return null;
        }
        List<Argument> arguments = new ArrayList<>();
        arguments.add(new Argument(reason.translationKey(), reason.text(), OptionalInt.empty()));
        return new ToastCopy("wdl.toast.error.title", "wdl.toast.error.body", OptionalInt.of(BrandColors.RUST),
                arguments);
    }

    private static List<Argument> statsArguments(int chunks, long elapsedMillis, String destination) {
        List<Argument> arguments = new ArrayList<>();
        arguments.add(amberCount("wdl.toast.chunks", chunks));
        arguments.add(amber(CaptureStatus.completionElapsed(elapsedMillis)));
        arguments.add(amber(destination));
        return arguments;
    }

    private static Argument amber(String text) {
        return new Argument(null, text, OptionalInt.of(BrandColors.AMBER));
    }

    private static Argument amberCount(String keyBase, int count) {
        return new Argument(keyBase, Integer.toString(count), OptionalInt.of(BrandColors.AMBER));
    }
}
