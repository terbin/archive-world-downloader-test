package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ChunkRectangleReducerTest {
    private static long at(int x, int z) {
        return ((long) x & 0xFFFFFFFFL) | ((long) z & 0xFFFFFFFFL) << 32; // ChunkPos.asLong
    }

    @Test
    void emptyReducesToNoRectangles() {
        assertEquals(0, ChunkRectangleReducer.reduce(new long[0]).length);
    }

    @Test
    void aContiguousRowReducesToOneRectangle() {
        long[] row = { at(0, 0), at(1, 0), at(2, 0) };
        int[] rects = ChunkRectangleReducer.reduce(row);
        assertEquals(4, rects.length); // one rectangle
        assertEquals(0, rects[0]); // minX
        assertEquals(0, rects[1]); // minZ
        assertEquals(2, rects[2]); // maxX
        assertEquals(0, rects[3]); // maxZ
    }

    @Test
    void aSolidSquareReducesToOneRectangle() {
        long[] square = { at(0, 0), at(1, 0), at(0, 1), at(1, 1) };
        assertEquals(4, ChunkRectangleReducer.reduce(square).length);
    }

    @Test
    void twoDisjointChunksReduceToTwoRectangles() {
        long[] disjoint = { at(0, 0), at(10, 10) };
        assertEquals(8, ChunkRectangleReducer.reduce(disjoint).length);
    }

    @Test
    void coarsenTonesStaysWithinTheCeiling() {
        long[] confetti = new long[400];
        int i = 0;
        for (int x = 0; x < 20; x++) {
            for (int z = 0; z < 20; z++) {
                confetti[i++] = at(x * 7, z * 7); // spread so each is its own fine rectangle
            }
        }
        // covered = every other, but none forms a fully-saved cell at this spread, so covered stays empty.
        ChunkRectangleReducer.ToneRects tones = ChunkRectangleReducer.coarsenTones(confetti, new long[0], 16);
        assertTrue(tones.covered.length / 4 <= 16, "covered coarse count within the ceiling");
        assertTrue(tones.suspect.length / 4 <= 16, "suspect coarse count within the ceiling");
    }

    @Test
    void coarsenTonesClassifiesFullCoveredAndSuspectCellsDisjointly() {
        // A solid 4x4 chunk block; the left half is covered, the right half suspect. With cap 4 -> perAxis 2,
        // cell = 2, so the four 2x2 cells are all fully saved: the two left cells covered, the two right suspect.
        long[] saved = new long[16];
        long[] covered = new long[8];
        int s = 0;
        int c = 0;
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                long pos = at(x, z);
                saved[s++] = pos;
                if (x < 2) {
                    covered[c++] = pos;
                }
            }
        }
        ChunkRectangleReducer.ToneRects tones = ChunkRectangleReducer.coarsenTones(saved, covered, 4);
        assertTrue(tones.covered.length > 0, "the fully-saved-and-covered cells are drawn covered");
        assertTrue(tones.suspect.length > 0, "the fully-saved-not-covered cells are drawn suspect");
        for (int a = 0; a < tones.covered.length; a += 4) {
            for (int b = 0; b < tones.suspect.length; b += 4) {
                boolean sameCell = tones.covered[a] == tones.suspect[b] && tones.covered[a + 1] == tones.suspect[b + 1];
                assertTrue(!sameCell, "covered and suspect coarse cells must be disjoint");
            }
        }
    }

    @Test
    void coarsenTonesDrawsFullySavedCoveredMajorityCellCovered() {
        // One fully-saved 4x4 cell (cap 1) with nine of sixteen chunks covered: a covered majority draws covered,
        // so a mostly-covered but fragmented cell does not flip to suspect.
        long[] saved = new long[16];
        long[] covered = new long[9];
        int s = 0;
        int c = 0;
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                long pos = at(x, z);
                saved[s++] = pos;
                if (c < 9) {
                    covered[c++] = pos;
                }
            }
        }
        ChunkRectangleReducer.ToneRects tones = ChunkRectangleReducer.coarsenTones(saved, covered, 1);
        assertTrue(tones.covered.length > 0, "a fully saved, covered-majority cell draws covered");
        assertEquals(0, tones.suspect.length, "and does not also draw suspect");
    }

    @Test
    void coarsenTonesDrawsFullySavedSuspectMajorityCellSuspect() {
        // The same cell with only seven of sixteen covered: a suspect majority draws suspect, not covered.
        long[] saved = new long[16];
        long[] covered = new long[7];
        int s = 0;
        int c = 0;
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                long pos = at(x, z);
                saved[s++] = pos;
                if (c < 7) {
                    covered[c++] = pos;
                }
            }
        }
        ChunkRectangleReducer.ToneRects tones = ChunkRectangleReducer.coarsenTones(saved, covered, 1);
        assertTrue(tones.suspect.length > 0, "a fully saved, suspect-majority cell draws suspect");
        assertEquals(0, tones.covered.length, "and does not also draw covered");
    }

    @Test
    void coarsenTonesDrawsAnEvenlySplitFullCellSuspect() {
        // Exactly eight of sixteen covered: an even split is not a covered majority, so the cell errs to suspect.
        long[] saved = new long[16];
        long[] covered = new long[8];
        int s = 0;
        int c = 0;
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                long pos = at(x, z);
                saved[s++] = pos;
                if (c < 8) {
                    covered[c++] = pos;
                }
            }
        }
        ChunkRectangleReducer.ToneRects tones = ChunkRectangleReducer.coarsenTones(saved, covered, 1);
        assertTrue(tones.suspect.length > 0, "an even split draws suspect");
        assertEquals(0, tones.covered.length, "and not covered");
    }

    @Test
    void coarsenTonesKeepsCoveredOffPartiallySavedCell() {
        // A cell missing one saved chunk (15 of 16) but a covered majority among the saved (10 covered, 5 suspect)
        // must draw suspect, never covered: the covered hue requires a full cell so it never paints the unsaved slot.
        long[] saved = new long[15];
        long[] covered = new long[10];
        int s = 0;
        int c = 0;
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                if (x == 3 && z == 3) {
                    continue; // leave one slot unsaved so the cell is not fully saved
                }
                long pos = at(x, z);
                saved[s++] = pos;
                if (c < 10) {
                    covered[c++] = pos;
                }
            }
        }
        ChunkRectangleReducer.ToneRects tones = ChunkRectangleReducer.coarsenTones(saved, covered, 1);
        assertEquals(0, tones.covered.length, "a partially-saved cell never draws covered");
        assertTrue(tones.suspect.length > 0, "its covered majority still draws suspect");
    }
}
