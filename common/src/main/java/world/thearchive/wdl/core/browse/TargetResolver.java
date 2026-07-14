package world.thearchive.wdl.core.browse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;

/**
 * Resolves a typed or selected name into a {@link DownloadTarget}, MC-free and headless. Owns the screen's
 * name rules: sanitize and contain to the saves directory, fall back to a default when the name source is
 * empty, disambiguate a new folder with an idempotent date suffix while keeping the friendly typed name
 * for {@code level.dat}, target an existing folder verbatim on a resume, and recognize the
 * currently-loaded world by filesystem identity so it is refused as a target.
 *
 * <p>The name model contains a name to a single path component (no separator, no parent element); the
 * world-open boundary asserts the resolved path stays under the saves base as defense in depth.
 */
public final class TargetResolver {
    private static final Pattern pathSeparators = Pattern.compile("[/\\\\]");
    private static final Pattern illegalChars = Pattern.compile("[\\x00-\\x1f<>:\"|?*]");
    private static final Pattern leadingDotsOrSpaces = Pattern.compile("^[.\\s]+");
    private static final Pattern trailingDotsOrSpaces = Pattern.compile("[.\\s]+$");

    private TargetResolver() {}

    /**
     * A fresh download: a contained folder whose name is the sanitized typed name (or the default when it is
     * empty), decorated with a {@code -YYYY-MM-DD} suffix when {@code appendDateSuffix} is set. The same
     * resolved name is written to {@code level.dat} (the screen strips any date for the row label), so with the
     * suffix off both the folder and the world name are the bare sanitized name.
     */
    public static DownloadTarget resolveNew(String typedName, String defaultName, LocalDate date,
            boolean appendDateSuffix) {
        String base = sanitize(typedName, defaultName);
        String folderName = appendDateSuffix ? appendDate(base, date) : base;
        return new DownloadTarget(folderName, folderName, DownloadMode.NEW);
    }

    /**
     * A resume: the existing folder verbatim (no new date suffix). The worldName is the folder name only for
     * the report's recorded name; the resumed world's actual level.dat name is read from disk by the session
     * (it is not renamed), so this never overwrites the existing name.
     */
    public static DownloadTarget resolveResume(String folderName) {
        return new DownloadTarget(folderName, folderName, DownloadMode.RESUME);
    }

    /** Whether {@code candidate} is the currently-loaded world, by filesystem identity rather than path string. */
    static boolean isSameWorld(Path candidate, @Nullable Path loadedWorld) {
        if (loadedWorld == null) {
            return false;
        }
        try {
            return Files.isSameFile(candidate, loadedWorld);
        } catch (IOException e) {
            return candidate.toAbsolutePath().normalize().equals(loadedWorld.toAbsolutePath().normalize());
        }
    }

    /**
     * Classify {@code folderName} under {@code savesDirectory} against what is on disk: the currently-loaded world
     * is {@link TargetClassification#REFUSE_LOADED} (checked first, so a resume can never target it), an existing
     * folder is {@link TargetClassification#RESUME_EXISTING}, and anything else is {@link TargetClassification#NEW}.
     * The screen's primary action and {@code /wdl start <name>} both branch on this.
     */
    public static TargetClassification classifyTarget(String folderName, Path savesDirectory,
            @Nullable Path loadedWorld) {
        Path candidate = savesDirectory.resolve(folderName);
        if (isSameWorld(candidate, loadedWorld)) {
            return TargetClassification.REFUSE_LOADED;
        }
        if (Files.exists(candidate)) {
            return TargetClassification.RESUME_EXISTING;
        }
        return TargetClassification.NEW;
    }

    /** Strip a name to a single safe path component; the result may be empty when nothing usable remains. */
    static String sanitize(String typedName) {
        String name = typedName.trim();
        name = pathSeparators.matcher(name).replaceAll("_");
        name = illegalChars.matcher(name).replaceAll("");
        name = name.replace("..", "");
        name = leadingDotsOrSpaces.matcher(name).replaceAll("");
        name = trailingDotsOrSpaces.matcher(name).replaceAll("");
        return name;
    }

    /** Strip a name to a single safe path component, or the default when nothing usable remains. */
    static String sanitize(String typedName, String defaultName) {
        String name = sanitize(typedName);
        return name.isEmpty() ? sanitize(defaultName) : name;
    }

    /** Append {@code -YYYY-MM-DD}, idempotently: a name already ending in a date is left verbatim. */
    static String appendDate(String base, LocalDate date) {
        if (DatedSuffix.isPresent(base)) {
            return base;
        }
        return base + "-" + date.format(DateTimeFormatter.ISO_LOCAL_DATE);
    }
}
