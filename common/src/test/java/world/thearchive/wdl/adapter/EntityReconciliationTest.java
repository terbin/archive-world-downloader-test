package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The headless guard for the finish reconciliation arithmetic. Every spawn
 * packet on the packet path is accounted to a terminal outcome, but the
 * received-minus-accounted residual carries a large reload / reused-id churn baseline (a fly-past re-announces and
 * supersedes thousands of transient entities), so the residual is a transparency figure, NOT a loss tripwire. The
 * tripwire is the structural drops: a whole entity-chunk flush loss or a typed-entity create failure, both
 * near-zero in a healthy capture. Pure integer accounting, Minecraft-free.
 */
class EntityReconciliationTest {
    @Test
    void aFullyWrittenCaptureReconcilesWithNoStructuralLoss() {
        EntityReconciliation reconciliation = new EntityReconciliation(10, 10, 0, 0, 0, 0, 0);

        assertEquals(10, reconciliation.accounted());
        assertEquals(0, reconciliation.unaccounted());
        assertFalse(reconciliation.hasStructuralLoss());
    }

    @Test
    void nestedPassengersAccountForTheReceivedVersusWrittenGap() {
        // Each rider gets its own AddEntity (received++), but a wired passenger saves nested in its vehicle's tag
        // and is not a written root. Subtracting them closes the arithmetic gap; with no create/flush failure
        // there is no structural loss.
        EntityReconciliation reconciliation = new EntityReconciliation(10, 7, 3, 0, 0, 0, 0);

        assertEquals(10, reconciliation.accounted());
        assertEquals(0, reconciliation.unaccounted());
        assertFalse(reconciliation.hasStructuralLoss());
    }

    @Test
    void aCreateOrFlushFailureIsStructuralEvenWhenFullyAccounted() {
        // Uncaptured drops plus encode-null are accounted but benign; a create failure or a whole-chunk flush
        // loss is structural and flags even when the arithmetic reconciles to zero.
        EntityReconciliation reconciliation = new EntityReconciliation(10, 4, 0, 2, 1, 1, 2);

        assertEquals(10, reconciliation.accounted());
        assertEquals(0, reconciliation.unaccounted());
        assertTrue(reconciliation.hasStructuralLoss(), "createDrops and flushDrops are both non-zero");
    }

    @Test
    void aLargeChurnResidualIsNotStructuralLoss() {
        // The false positive the structural-drop tripwire avoids: 200 received, 50 written, the other 150 are
        // reload / id-reuse churn (a frame diff proved zero frame loss). With no create/flush failure that residual
        // is not a structural loss, so the tripwire stays silent however large the churn.
        EntityReconciliation reconciliation = new EntityReconciliation(200, 50, 0, 0, 0, 0, 0);

        assertEquals(150, reconciliation.unaccounted());
        assertFalse(reconciliation.hasStructuralLoss());
    }

    @Test
    void aFlushLossIsStructural() {
        // A whole entity-chunk lost during flush is the most data-destructive exit and must trip,
        // however small the arithmetic residual.
        EntityReconciliation reconciliation = new EntityReconciliation(10, 8, 0, 0, 0, 0, 2);

        assertEquals(0, reconciliation.unaccounted());
        assertTrue(reconciliation.hasStructuralLoss());
    }

    @Test
    void aCreateFailureIsStructural() {
        EntityReconciliation reconciliation = new EntityReconciliation(10, 9, 0, 0, 0, 1, 0);

        assertTrue(reconciliation.hasStructuralLoss());
    }

    @Test
    void anEncodeFailAloneIsNotStructural() {
        // A reconstructed entity whose save threw is a real per-entity drop, counted and visible, but it has a
        // low non-zero healthy baseline (a leashed mob with an unloaded holder), so it is reported, not alarmed.
        EntityReconciliation reconciliation = new EntityReconciliation(10, 9, 0, 0, 1, 0, 0);

        assertFalse(reconciliation.hasStructuralLoss());
    }

    @Test
    void overAccountingFromReloadIsNotStructuralLoss() {
        // A reload or a cross-chunk duplicate can write an entity more than its single received spawn (accepted
        // ghosting), so accounted can exceed received and the residual go negative. Over-capture is never a loss.
        EntityReconciliation reconciliation = new EntityReconciliation(8, 10, 0, 0, 0, 0, 0);

        assertEquals(-2, reconciliation.unaccounted());
        assertFalse(reconciliation.hasStructuralLoss());
    }
}
