package world.thearchive.wdl.core;

import org.jspecify.annotations.Nullable;

/**
 * The resolved target of a download: the save-folder name, the user-facing world name, and whether it is a
 * fresh download or a resume. The single value the entry point {@code Wdl.startDownload} carries into the
 * capture session, so the folder-name derivation lives at the entry point, not inside the session.
 * The folder name is used verbatim: a {@link DownloadMode#NEW} download passes its resolved name (the screen and
 * the keybind or command paths use the sanitized typed-or-default name, dated unless the date suffix is off; an
 * auto-download uses the server name plus a timestamp so each join is unique), and a {@link DownloadMode#RESUME}
 * passes the existing folder verbatim so the re-run lands on the same folder.
 *
 * <p>{@code worldName} is the name written into a new world's {@code level.dat}: the resolved folder name,
 * which carries the {@code -YYYY-MM-DD} suffix when it is enabled. On a resume the session preserves the existing
 * world's name rather than using this.
 *
 * <p>Version-agnostic core: imports no {@code net.minecraft.*} type, so it crosses the capture seam on every
 * band.
 */
public final class DownloadTarget {
    private final String folderName;
    private final @Nullable String worldName;
    private final DownloadMode mode;

    public DownloadTarget(String folderName, @Nullable String worldName, DownloadMode mode) {
        this.folderName = folderName;
        this.worldName = worldName;
        this.mode = mode;
    }

    /** The save-folder name under {@code saves/}, used verbatim (a resume targets an existing folder). */
    public String folderName() {
        return folderName;
    }

    /** The new download's {@code level.dat} name (its resolved folder name), or null to use the writer's default. */
    public @Nullable String worldName() {
        return worldName;
    }

    public DownloadMode mode() {
        return mode;
    }
}
