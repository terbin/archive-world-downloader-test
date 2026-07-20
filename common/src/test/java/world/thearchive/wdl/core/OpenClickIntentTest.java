package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The open-click intent, unit-tested MC-free: remember the block or entity the local player just
 * right-clicked so a container menu that opens a beat later binds to that CLICKED target, not to the live
 * crosshair. The crosshair keeps tracking the camera during the click-to-open round trip (no screen is open
 * yet, so the camera is not frozen), so a player who nudges their view while a chest opens would otherwise
 * bind the menu to whatever the crosshair drifted onto, or drop it. This intent latches the click.
 *
 * <p>The decision is a freshness window plus take-once: a click older than the window is stale (the open it
 * would have seeded never arrived), and a click is consumed by the first open that resolves it (so one click
 * can seed at most one bind). A later click overwrites an earlier one (last-click-wins), matching the
 * one-menu-at-a-time reality. All inputs are primitives (a packed {@code BlockPos.asLong()} and a tick), so
 * the whole decision is verified with hand-fed ticks and no running game; the clicked entity reference for an
 * ENTITY intent lives in the adapter, the way {@link ContainerAssociation} keeps the bound entity UUID there.
 */
class OpenClickIntentTest {
    private static final long POS = 1234567L; // an opaque packed BlockPos.asLong()
    private static final long WINDOW = 40L; // the freshness window in ticks

    /** A fresh block click resolves to its pos on the same tick it was recorded. */
    @Test
    void resolvesFreshBlockClick() {
        OpenClickIntent intent = new OpenClickIntent(WINDOW);

        intent.recordBlockClick(POS, 5L);

        assertEquals(OpenClickIntent.Target.BLOCK, intent.resolve(5L), "a fresh block click resolves to BLOCK");
        assertEquals(POS, intent.blockPosKey(), "the resolved block pos is the clicked pos");
    }

    /** A fresh entity click resolves to ENTITY (the entity reference itself lives in the adapter). */
    @Test
    void resolvesFreshEntityClick() {
        OpenClickIntent intent = new OpenClickIntent(WINDOW);

        intent.recordEntityClick(5L);

        assertEquals(OpenClickIntent.Target.ENTITY, intent.resolve(5L), "a fresh entity click resolves to ENTITY");
    }

    /** A click exactly at the window edge is still fresh (the window is inclusive). */
    @Test
    void resolvesAtTheWindowEdge() {
        OpenClickIntent intent = new OpenClickIntent(WINDOW);

        intent.recordBlockClick(POS, 0L);

        assertEquals(OpenClickIntent.Target.BLOCK, intent.resolve(WINDOW), "a click WINDOW ticks old is still fresh");
    }

    /** A click one tick past the window is stale: the open it would have seeded never arrived -> NONE. */
    @Test
    void dropsStaleClickPastTheWindow() {
        OpenClickIntent intent = new OpenClickIntent(WINDOW);

        intent.recordBlockClick(POS, 0L);

        assertEquals(OpenClickIntent.Target.NONE, intent.resolve(WINDOW + 1),
                "a click older than the window is stale -> NONE");
    }

    /** A click seeds at most one bind: the second resolve of the same click is NONE (take-once). */
    @Test
    void resolveIsTakeOnce() {
        OpenClickIntent intent = new OpenClickIntent(WINDOW);
        intent.recordBlockClick(POS, 5L);

        assertEquals(OpenClickIntent.Target.BLOCK, intent.resolve(5L), "the first open resolves the click");
        assertEquals(OpenClickIntent.Target.NONE, intent.resolve(5L),
                "a consumed click must not seed a second open -> NONE");
    }

    /** With no click recorded, an open falls back (resolve is NONE, so the adapter uses the live crosshair). */
    @Test
    void resolvesToNoneWithoutClick() {
        assertEquals(OpenClickIntent.Target.NONE, new OpenClickIntent(WINDOW).resolve(0L),
                "no recent click -> NONE (the adapter falls back to the live hit result)");
    }

    /** A later click overwrites an earlier one: the newest interaction is the one an open belongs to. */
    @Test
    void laterClickOverwritesEarlier() {
        OpenClickIntent intent = new OpenClickIntent(WINDOW);

        intent.recordBlockClick(POS, 0L);
        intent.recordEntityClick(1L);

        assertEquals(OpenClickIntent.Target.ENTITY, intent.resolve(1L), "the latest click (entity) wins");
    }

    /** A later block click overwrites an earlier entity click, and its pos is the resolved one. */
    @Test
    void laterBlockClickOverwritesEarlierEntityClick() {
        OpenClickIntent intent = new OpenClickIntent(WINDOW);

        intent.recordEntityClick(0L);
        intent.recordBlockClick(POS, 1L);

        assertEquals(OpenClickIntent.Target.BLOCK, intent.resolve(1L), "the latest click (block) wins");
        assertEquals(POS, intent.blockPosKey(), "the resolved pos is the latest block click's pos");
    }

    /** A stale resolve consumes the click too, so a following resolve stays NONE (no resurrection). */
    @Test
    void staleResolveClearsTheClick() {
        OpenClickIntent intent = new OpenClickIntent(WINDOW);
        intent.recordBlockClick(POS, 0L);

        assertEquals(OpenClickIntent.Target.NONE, intent.resolve(WINDOW + 1), "the click is stale -> NONE");
        assertEquals(OpenClickIntent.Target.NONE, intent.resolve(0L),
                "a stale-resolved click is cleared and cannot resurrect on an earlier tick");
    }

    /** clear() drops a pending click without acting on it, so a following resolve is NONE (the rebind case). */
    @Test
    void clearDropsPendingClick() {
        OpenClickIntent intent = new OpenClickIntent(WINDOW);
        intent.recordBlockClick(POS, 5L);

        intent.clear();

        assertEquals(OpenClickIntent.Target.NONE, intent.resolve(5L),
                "a cleared click must not seed an open, even on the same tick it was recorded");
    }
}
