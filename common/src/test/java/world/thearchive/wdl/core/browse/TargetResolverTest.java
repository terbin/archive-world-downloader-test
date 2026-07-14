package world.thearchive.wdl.core.browse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;

class TargetResolverTest {
    private static final LocalDate DATE = LocalDate.of(2026, 6, 22);

    @Test
    void aNewTargetDatesTheFolderAndUsesItAsTheLevelDatName() {
        DownloadTarget target = TargetResolver.resolveNew("download 1", "world", DATE, true);
        assertEquals("download 1-2026-06-22", target.folderName());
        assertEquals("download 1-2026-06-22", target.worldName(), "level.dat carries the dated name");
        assertEquals(DownloadMode.NEW, target.mode());
    }

    @Test
    void theSuffixOffYieldsTheBareSanitizedNameForFolderAndLevelDatName() {
        DownloadTarget target = TargetResolver.resolveNew("download 1", "world", DATE, false);
        assertEquals("download 1", target.folderName(), "no date on the folder when the suffix is off");
        assertEquals("download 1", target.worldName(), "no date on the level.dat name when the suffix is off");
        assertEquals(DownloadMode.NEW, target.mode());
    }

    @Test
    void theSuffixOffStillFallsBackToTheBareDefaultOnAnEmptyName() {
        DownloadTarget target = TargetResolver.resolveNew("", "world", DATE, false);
        assertEquals("world", target.folderName());
        assertEquals("world", target.worldName());
    }

    @Test
    void anAlreadyDatedNameIsNotDatedTwice() {
        DownloadTarget target = TargetResolver.resolveNew("download 1-2026-06-22", "world", DATE, true);
        assertEquals("download 1-2026-06-22", target.folderName());
    }

    @Test
    void aDateNotAtTheEndOfTheNameIsStillDated() {
        DownloadTarget target = TargetResolver.resolveNew("world-2026-06-22-wing", "world", DATE, true);
        assertEquals("world-2026-06-22-wing-2026-06-22", target.folderName(),
                "the suffix is suppressed only when the date is the literal trailing token");
    }

    @Test
    void theSameBaseOnTheSameDayResolvesToTheSameFolder() {
        String first = TargetResolver.resolveNew("base", "world", DATE, true).folderName();
        String second = TargetResolver.resolveNew("base", "world", DATE, true).folderName();
        assertEquals(first, second);
        assertEquals("base-2026-06-22", first);
    }

    @Test
    void anEmptyNameFallsBackToTheDefault() {
        DownloadTarget target = TargetResolver.resolveNew("", "world", DATE, true);
        assertEquals("world-2026-06-22", target.worldName());
        assertEquals("world-2026-06-22", target.folderName());
    }

    @Test
    void aNameThatSanitizesToEmptyFallsBackToTheDefault() {
        assertEquals("world-2026-06-22", TargetResolver.resolveNew("..", "world", DATE, true).worldName());
    }

    @Test
    void theDefaultIsAlsoRunThroughTheStripPipeline() {
        assertEquals("my_server", TargetResolver.sanitize("", "my/server"),
                "a path separator in the default is scrubbed, not returned verbatim");
        assertEquals("Hypixel Skyblock", TargetResolver.sanitize("", "Hypixel: Skyblock"),
                "an illegal character in the default is stripped");
        assertEquals("", TargetResolver.sanitize("", "   "),
                "a whitespace-only default collapses through the same trim, never a raw folder name");
    }

    @Test
    void serverNameWithSeparatorResolvesToOneSafeContainedComponent(@TempDir Path saves) {
        DownloadTarget target = TargetResolver.resolveNew("", "my/server", DATE, false);
        assertEquals("my_server", target.folderName(),
                "an unsafe default name resolves to a single safe component so the download can complete");
        assertEquals(saves, saves.resolve(target.folderName()).getParent(),
                "the folder is a single child of the saves directory, not a nested path that fails the write gate");
    }

    @Test
    void pathTraversalIsContainedToTheSavesDirectory(@TempDir Path saves) {
        DownloadTarget target = TargetResolver.resolveNew("../../etc/passwd", "world", DATE, true);
        Path resolved = saves.resolve(target.folderName()).normalize();
        assertTrue(resolved.startsWith(saves.normalize()),
                "the derived folder must stay inside the saves directory");
    }

    @Test
    void aResumeTargetsTheExistingFolderVerbatim() {
        DownloadTarget target = TargetResolver.resolveResume("foo-2026-06-22");
        assertEquals("foo-2026-06-22", target.folderName());
        assertEquals("foo-2026-06-22", target.worldName());
        assertEquals(DownloadMode.RESUME, target.mode());
    }

    @Test
    void theLoadedWorldIsRecognizedByFilesystemIdentityNotPathString(@TempDir Path saves) throws IOException {
        Path world = Files.createDirectories(saves.resolve("loaded"));
        Path other = Files.createDirectories(saves.resolve("other"));
        Path sameFileDifferentString = saves.resolve("x").resolve("..").resolve("loaded");
        assertTrue(TargetResolver.isSameWorld(world, world));
        assertTrue(TargetResolver.isSameWorld(sameFileDifferentString, world),
                "a different path string for the same directory is still the same world");
        assertFalse(TargetResolver.isSameWorld(other, world));
    }

    @Test
    void noLoadedWorldMeansNothingIsRefused(@TempDir Path saves) throws IOException {
        Path world = Files.createDirectories(saves.resolve("a"));
        assertFalse(TargetResolver.isSameWorld(world, null));
    }

    @Test
    void classifyTargetReturnsNewForAnAbsentFolder(@TempDir Path saves) {
        assertEquals(TargetClassification.NEW,
                TargetResolver.classifyTarget("brand-new-2026-06-22", saves, null));
    }

    @Test
    void classifyTargetReturnsResumeExistingForAnExistingFolder(@TempDir Path saves) throws IOException {
        Files.createDirectories(saves.resolve("existing-2026-06-22"));
        assertEquals(TargetClassification.RESUME_EXISTING,
                TargetResolver.classifyTarget("existing-2026-06-22", saves, null));
    }

    @Test
    void aBareFolderFromTheSuffixOffPathStillClassifiesAsResumeExisting(@TempDir Path saves) throws IOException {
        DownloadTarget target = TargetResolver.resolveNew("museum", "world", DATE, false);
        Files.createDirectories(saves.resolve(target.folderName()));
        assertEquals(TargetClassification.RESUME_EXISTING,
                TargetResolver.classifyTarget(target.folderName(), saves, null),
                "a same-name new download with the suffix off lands on the existing bare folder and routes to the "
                        + "resume/merge confirm, so overwrite protection is unchanged by the toggle");
    }

    @Test
    void classifyTargetRefusesAnExistingFolderThatIsTheLoadedWorld(@TempDir Path saves) throws IOException {
        Path loaded = Files.createDirectories(saves.resolve("loaded-2026-06-22"));
        assertEquals(TargetClassification.REFUSE_LOADED,
                TargetResolver.classifyTarget("loaded-2026-06-22", saves, loaded),
                "the loaded-world check wins over the exists check so a resume cannot target it");
    }
}
