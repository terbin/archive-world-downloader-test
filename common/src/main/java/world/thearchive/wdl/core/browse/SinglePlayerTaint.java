package world.thearchive.wdl.core.browse;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * Whether a wdl-managed save folder has ever been opened in singleplayer, a sticky property WDL uses to
 * refuse (or confirm) resuming into it. The integrated server writes the level's player-data directory on
 * autosave and exit; WDL never writes one (the downloader goes into level.dat's Player tag, progress into
 * advancements/ and stats/), so a non-empty player-data directory means singleplayer touched the folder.
 *
 * <p>The directory name is band-dependent, so the check tests the union of the known vanilla layouts,
 * which also covers a folder opened by a different Minecraft version than the one running this check. The
 * set tracks vanilla {@code LevelResource.PLAYER_DATA_DIR} across bands and gains an entry (plus a test)
 * when a future band moves it again. MC-free (plain java.nio) so the check runs on every band.
 *
 * <p>A present player-data directory that cannot be listed is {@link TaintState#UNKNOWN} rather than clean,
 * and {@link #decide} maps that to {@link Decision#CONFIRM}: the clobber-safety gate fails safe on a folder
 * it cannot verify, never silently allows the resume.
 */
public final class SinglePlayerTaint {
    /**
     * Relative player-data directories across bands: {@code playerdata} on 1.21.x and earlier, {@code players/data} on
     * 26.x.
     */
    private static final List<String> PLAYER_DATA_DIRS = Arrays.asList("playerdata", "players/data");

    /** The gate outcome for a resume/recover into a possibly-tainted folder. */
    public enum Decision {
        ALLOW,
        CONFIRM,
        REFUSE
    }

    /**
     * A folder's singleplayer-history verdict: {@code CLEAN} (no player data), {@code TAINTED} (a non-empty
     * player-data directory), or {@code UNKNOWN} when a present directory could not be listed.
     */
    public enum TaintState {
        CLEAN,
        TAINTED,
        UNKNOWN
    }

    /** The observed state of a candidate player-data directory; the seam that makes the unreadable branch testable. */
    interface DirectoryProbe {
        Presence presence(Path directory);
    }

    enum Presence {
        HAS_ENTRY,
        NO_ENTRY,
        UNREADABLE
    }

    private static final DirectoryProbe filesystemProbe = SinglePlayerTaint::probeFilesystem;

    private SinglePlayerTaint() {}

    /** Whether {@code saveFolder} is definitely tainted (a non-empty player-data directory of any known layout). */
    public static boolean isTainted(Path saveFolder) {
        return classify(saveFolder) == TaintState.TAINTED;
    }

    /**
     * Classify {@code saveFolder}: {@code TAINTED} on any non-empty player-data directory, {@code UNKNOWN} when a
     * present directory could not be listed (so the gate can fail safe), else {@code CLEAN}.
     */
    public static TaintState classify(Path saveFolder) {
        return classify(saveFolder, filesystemProbe);
    }

    static TaintState classify(Path saveFolder, DirectoryProbe probe) {
        boolean unreadable = false;
        for (String relative : PLAYER_DATA_DIRS) {
            Presence presence = probe.presence(saveFolder.resolve(relative));
            if (presence == Presence.HAS_ENTRY) {
                return TaintState.TAINTED;
            }
            if (presence == Presence.UNREADABLE) {
                unreadable = true;
            }
        }
        return unreadable ? TaintState.UNKNOWN : TaintState.CLEAN;
    }

    /**
     * The gate outcome: a clean folder is allowed; a tainted one is refused when blocking, else confirmed; an
     * unknown (unreadable) folder is never allowed, always confirmed, so a folder that cannot be verified clean
     * still prompts rather than clobbering silently.
     */
    public static Decision decide(TaintState state, boolean blockTaintedResume) {
        if (state == TaintState.CLEAN) {
            return Decision.ALLOW;
        }
        if (state == TaintState.UNKNOWN) {
            return Decision.CONFIRM;
        }
        return blockTaintedResume ? Decision.REFUSE : Decision.CONFIRM;
    }

    private static Presence probeFilesystem(Path directory) {
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            return entries.iterator().hasNext() ? Presence.HAS_ENTRY : Presence.NO_ENTRY;
        } catch (NoSuchFileException | NotDirectoryException e) {
            return Presence.NO_ENTRY;
        } catch (IOException | DirectoryIteratorException e) {
            return Presence.UNREADABLE;
        }
    }
}
