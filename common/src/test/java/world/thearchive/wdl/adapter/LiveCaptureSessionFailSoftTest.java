package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * The headless guard for the fail-soft: the finish-time player
 * assembly runs after chunks have committed to disk, so an uncaught serialize or scrub throw there would
 * abort before the writer finalizes and leave a chunks-without-level.dat unopenable world plus a leaked
 * lock. {@link LiveCaptureSession#failSoft} degrades any throw to a null snapshot, which the
 * (separately tested) null-{@code CapturedPlayer} level.dat path writes as the openable void world. The
 * remaining "the writer still finalizes" half rides the {@code finish} -> writer boundary and is not
 * exercised headless.
 */
class LiveCaptureSessionFailSoftTest {
    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.frozen(); // initialise the vanilla static constants the value types touch
    }

    @Test
    void failSoftDegradesThrowingAssemblyToNull() {
        assertNull(LiveCaptureSession.failSoft(() -> {
            throw new IllegalStateException("player serialize/scrub blew up");
        }), "a throwing assembly degrades to a null capturedPlayer so the openable void-world save still runs");
    }

    @Test
    void failSoftPassesThroughSuccessfulAssembly() {
        CapturedPlayer captured = new CapturedPlayer(new CompoundTag(), BlockPos.ZERO, 0.0F, 0.0F,
                Level.OVERWORLD, GameType.CREATIVE, Difficulty.NORMAL);
        assertSame(captured, LiveCaptureSession.failSoft(() -> captured), "a successful assembly passes through");
    }
}
