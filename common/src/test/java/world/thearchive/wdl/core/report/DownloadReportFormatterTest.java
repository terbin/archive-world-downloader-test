package world.thearchive.wdl.core.report;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.ReportFixtures;

class DownloadReportFormatterTest {
    private static final Instant STARTED = Instant.parse("2026-06-22T07:14:01Z");
    private static final ZoneId UTC = ZoneId.of("UTC");

    private static ReportEnvironment environment() {
        return ReportFixtures.environment("1.0.0-SNAPSHOT");
    }

    private static DownloadSession completed(Map<String, String> settings) {
        DownloadIdentity identity = ReportFixtures.identity("a", "survival.thearchive.world",
                "Updated to 26.1.2", "");
        return new DownloadSession(identity, settings, environment(), true, true, STARTED.plusSeconds(4),
                new DownloadCounts(421, 367, 0, 1, List.of(new DimensionChunks("overworld", 421))));
    }

    @Test
    void rendersTheRichLayoutForOneCompletedDownload() {
        Map<String, String> settings = ReportFixtures.settings();

        String md = DownloadReportFormatter.render(
                Collections.singletonList(completed(settings)), true, UTC, Locale.ROOT);

        assertTrue(md.startsWith("# Download report: Survival"), "title is the server name");
        assertTrue(md.contains("<img src=\"../icon.png\""), "the icon img is emitted when present");
        assertTrue(md.contains("epoch 1782112445"), "epoch seconds of the finish instant");
        assertTrue(md.contains("- Duration: 0m 4s"));
        assertTrue(md.contains("- Status: Completed cleanly"));
        assertTrue(md.contains("## Server"));
        assertTrue(md.contains("- Server software: Paper"));
        assertTrue(md.contains("- Simulation distance: 8 chunks"));
        assertTrue(md.contains("`overworld` (421 chunks)"));
        assertTrue(md.contains("- Minecraft: 1.21.11"));
        assertTrue(md.contains("- `debug.log_saved_chunks`: true"));
        assertFalse(md.contains("Players"), "the Players line is never rendered");
        assertTrue(md.contains("github.com/thearchive-world/archive-world-downloader"));
    }

    @Test
    void omitsTheImgWhenNoIconPresent() {
        String md = DownloadReportFormatter.render(
                Collections.singletonList(completed(Collections.<String, String>emptyMap())), false, UTC,
                Locale.ROOT);
        assertFalse(md.contains("<img"), "no img line without an icon");
    }

    @Test
    void rendersDefaultsWhenNoSettingsChanged() {
        String md = DownloadReportFormatter.render(
                Collections.singletonList(completed(Collections.<String, String>emptyMap())), false, UTC,
                Locale.ROOT);
        assertTrue(md.contains("Defaults"));
    }

    @Test
    void rendersAnInterruptedDownload() {
        DownloadIdentity identity = new DownloadIdentity("i", STARTED, "Terbin", "uuid", "addr", "name",
                "motd", "NeoForge", "21.11.42", "", "");
        DownloadSession pending = new DownloadSession(identity, Collections.<String, String>emptyMap(), environment(),
                false, false, null, null);

        String md = DownloadReportFormatter.render(Collections.singletonList(pending), false, UTC, Locale.ROOT);

        assertTrue(md.contains("- Status: Interrupted"));
        assertTrue(md.contains("- Finished: Unknown"));
        assertTrue(md.contains("- Duration: Unknown"));
    }

    @Test
    void rendersTheMostRecentWhenSeveralExist() {
        DownloadSession older = completed(Collections.<String, String>emptyMap());
        DownloadIdentity newerId = new DownloadIdentity("z", Instant.parse("2026-06-22T09:00:00Z"), "Terbin",
                "uuid", "addr", "Newer", "motd", "NeoForge", "21.11.42", "", "");
        DownloadSession newer = new DownloadSession(newerId, Collections.<String, String>emptyMap(), environment(),
                true, true, Instant.parse("2026-06-22T09:00:30Z"), new DownloadCounts(9, 9, 0, 1));

        String md = DownloadReportFormatter.render(List.of(older, newer), false, UTC, Locale.ROOT);

        assertTrue(md.startsWith("# Download report: Newer"), "the most recent download is rendered");
    }

    @Test
    void rendersTheTrueDimensionCountAndPerDimensionChunks() {
        DownloadIdentity identity = ReportFixtures.identity("m", "survival.thearchive.world", "", "");
        DownloadCounts counts = new DownloadCounts(430, 12, 3, 1,
                List.of(new DimensionChunks("overworld", 400), new DimensionChunks("the_nether", 30)));
        DownloadSession session = new DownloadSession(identity, Collections.<String, String>emptyMap(),
                environment(), true, true, STARTED.plusSeconds(4), counts);

        String md = DownloadReportFormatter.render(
                Collections.singletonList(session), false, UTC, Locale.ROOT);

        assertTrue(md.contains("- Dimensions: 2"), "the true dimension count is rendered");
        assertTrue(md.contains("`overworld` (400 chunks)"));
        assertTrue(md.contains("`the_nether` (30 chunks)"));
        assertTrue(md.contains("- Chunks: 430"), "the total sums the per-dimension counts");
    }

    @Test
    void rendersThePartialStatusWhenNotClean() {
        DownloadIdentity identity = ReportFixtures.identity("p", "survival.thearchive.world", "", "");
        DownloadSession session = new DownloadSession(identity, Collections.<String, String>emptyMap(),
                environment(), true, false, STARTED.plusSeconds(4),
                new DownloadCounts(10, 1, 0, 1, List.of(new DimensionChunks("overworld", 10))));

        String md = DownloadReportFormatter.render(
                Collections.singletonList(session), false, UTC, Locale.ROOT);

        assertTrue(md.contains("- Status: Completed with errors (partial)"));
    }

    @Test
    void escapesHostileServerText() {
        DownloadIdentity hostile = new DownloadIdentity("h", STARTED, "Terbin", "uuid", "addr",
                "Name](http://x)", "Line1\nLine2", "NeoForge", "21.11.42", "", "");
        ReportEnvironment hostileEnv = new ReportEnvironment("§cPaper", 8, "overworld", "1.21.11", "1.0.0");
        DownloadSession session = new DownloadSession(hostile, Collections.<String, String>emptyMap(),
                hostileEnv, true, true, STARTED.plusSeconds(1), new DownloadCounts(1, 1, 0, 1));

        String md = DownloadReportFormatter.render(Collections.singletonList(session), false, UTC, Locale.ROOT);

        assertFalse(md.contains("§c"), "section codes are stripped from server text");
        assertFalse(md.contains("Line1\nLine2"), "a MOTD newline cannot inject extra lines");
        assertTrue(md.contains("\\]"), "the server name's bracket is escaped");
    }

    @Test
    void namesAnUnidentifiedSourceInTheTitle() {
        DownloadIdentity identity = new DownloadIdentity("u", STARTED, "Terbin", "uuid", "", "", "",
                "NeoForge", "21.11.42", "replay-2026-07-19", "unidentified");
        DownloadSession session = new DownloadSession(identity, Collections.<String, String>emptyMap(),
                environment(), true, true, STARTED.plusSeconds(4), new DownloadCounts(9, 9, 0, 1));

        String md = DownloadReportFormatter.render(
                Collections.singletonList(session), false, UTC, Locale.ROOT);

        assertTrue(md.startsWith("# Download report: Unidentified source"), "the marker names the source");
    }

    // A nameless server still falls back to its address, so the marker must not swallow that branch.
    @Test
    void anEmptyNameStillFallsBackToTheAddress() {
        DownloadIdentity identity = new DownloadIdentity("a", STARTED, "Terbin", "uuid",
                "play.example.com", "", "", "NeoForge", "21.11.42", "w", "");
        DownloadSession session = new DownloadSession(identity, Collections.<String, String>emptyMap(),
                environment(), true, true, STARTED.plusSeconds(4), new DownloadCounts(9, 9, 0, 1));

        String md = DownloadReportFormatter.render(
                Collections.singletonList(session), false, UTC, Locale.ROOT);

        assertTrue(md.startsWith("# Download report: play.example.com"), "the address branch survives");
    }
}
