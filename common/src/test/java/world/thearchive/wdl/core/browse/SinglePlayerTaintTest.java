package world.thearchive.wdl.core.browse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SinglePlayerTaintTest {
    @Test
    void nonEmptyPlayerdataDirIsTainted(@TempDir Path folder) throws IOException {
        Files.createDirectories(folder.resolve("playerdata"));
        Files.createFile(folder.resolve("playerdata").resolve("00000000-0000-0000-0000-000000000000.dat"));
        assertTrue(SinglePlayerTaint.isTainted(folder));
    }

    @Test
    void nonEmptyPlayersDataDirIsTaintedOn26xLayout(@TempDir Path folder) throws IOException {
        Files.createDirectories(folder.resolve("players").resolve("data"));
        Files.createFile(folder.resolve("players").resolve("data").resolve("host.dat"));
        assertTrue(SinglePlayerTaint.isTainted(folder));
    }

    @Test
    void anyEntryTaintsNotJustDat(@TempDir Path folder) throws IOException {
        Files.createDirectories(folder.resolve("playerdata"));
        Files.createFile(folder.resolve("playerdata").resolve("stray.tmp"));
        assertTrue(SinglePlayerTaint.isTainted(folder));
    }

    @Test
    void emptyPlayerdataDirIsNotTainted(@TempDir Path folder) throws IOException {
        Files.createDirectories(folder.resolve("playerdata"));
        assertFalse(SinglePlayerTaint.isTainted(folder));
    }

    @Test
    void noPlayerDataDirIsNotTainted(@TempDir Path folder) throws IOException {
        Files.createDirectories(folder.resolve("region"));
        assertFalse(SinglePlayerTaint.isTainted(folder));
    }

    @Test
    void decideMapsTheThreeStates() {
        assertEquals(SinglePlayerTaint.Decision.ALLOW,
                SinglePlayerTaint.decide(SinglePlayerTaint.TaintState.CLEAN, true));
        assertEquals(SinglePlayerTaint.Decision.ALLOW,
                SinglePlayerTaint.decide(SinglePlayerTaint.TaintState.CLEAN, false));
        assertEquals(SinglePlayerTaint.Decision.REFUSE,
                SinglePlayerTaint.decide(SinglePlayerTaint.TaintState.TAINTED, true));
        assertEquals(SinglePlayerTaint.Decision.CONFIRM,
                SinglePlayerTaint.decide(SinglePlayerTaint.TaintState.TAINTED, false));
    }

    @Test
    void anUnreadablePlayerDataDirectoryConfirmsRatherThanAllowing(@TempDir Path folder) {
        SinglePlayerTaint.DirectoryProbe unreadable = directory -> SinglePlayerTaint.Presence.UNREADABLE;
        assertEquals(SinglePlayerTaint.TaintState.UNKNOWN, SinglePlayerTaint.classify(folder, unreadable),
                "a present but unlistable player-data directory is unknown, not clean");
        assertEquals(SinglePlayerTaint.Decision.CONFIRM,
                SinglePlayerTaint.decide(SinglePlayerTaint.classify(folder, unreadable), false),
                "the unreadable case funnels to CONFIRM, not the fail-open ALLOW");
        assertEquals(SinglePlayerTaint.Decision.CONFIRM,
                SinglePlayerTaint.decide(SinglePlayerTaint.TaintState.UNKNOWN, true),
                "an unverifiable folder confirms even when blocking, never a silent allow");
    }

    @Test
    void aDefiniteEntryOutweighsAnUnreadableSiblingRegardlessOfOrder() {
        SinglePlayerTaint.DirectoryProbe playerdataUnreadable = directory -> directory.endsWith("playerdata")
                ? SinglePlayerTaint.Presence.UNREADABLE
                : SinglePlayerTaint.Presence.HAS_ENTRY;
        SinglePlayerTaint.DirectoryProbe playerdataTainted = directory -> directory.endsWith("playerdata")
                ? SinglePlayerTaint.Presence.HAS_ENTRY
                : SinglePlayerTaint.Presence.UNREADABLE;
        assertEquals(SinglePlayerTaint.TaintState.TAINTED,
                SinglePlayerTaint.classify(Path.of("save"), playerdataUnreadable),
                "a definite entry after an unreadable directory still classifies as tainted");
        assertEquals(SinglePlayerTaint.TaintState.TAINTED,
                SinglePlayerTaint.classify(Path.of("save"), playerdataTainted),
                "a definite entry short-circuits before an unreadable directory is reached");
    }
}
