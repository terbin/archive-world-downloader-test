package world.thearchive.wdl.adapter;

/**
 * The finish-time accounting that ties every spawn packet the entity packet path received to a terminal outcome:
 * a written root, a nested passenger, or a counted drop (uncaptured, create-fail, encode-fail, flush-loss).
 * What remains, {@link #unaccounted}, is the received-minus-accounted residual, and it is NOT a loss signal:
 * {@code received} counts every spawn packet, so a fly-past that re-announces entities on reload and supersedes
 * others by server id-reuse drives the residual to a large, workload-dependent baseline. Tightening it to a
 * real loss count would need an unbounded set of every UUID seen, which the weak-hardware target rules out, so
 * the residual is reported as a transparency figure, not alarmed on.
 *
 * <p>The tripwire is instead {@link #hasStructuralLoss}: a whole entity-chunk lost to a flush throw or
 * null, or a typed entity that could not be created, both near-zero in a healthy capture and genuinely
 * destructive when not. The per-entity encode-null drops are counted and visible but not alarmed (legitimate
 * vanilla non-saves: non-serializable types and passengers saved nested; the prime's unresolvable-leash case now
 * saves unleashed instead of dropping).
 *
 * <p>All fields are the packet (reconstruct) path's, the only path with a {@code received} spawn count to
 * reconcile against. The drop counts are the packet path's drops only: a primed entity has no spawn packet, so a
 * primed-path drop is reported separately and is not part of this accounting.
 *
 * @param received             the spawn packets fed in ({@code EntityPacketAccumulator.spawnCount})
 * @param reconstructedWritten reconstructed root entities that reached the writer
 * @param nestedPassengers     reconstructed entities saved nested in a vehicle, so not a written root
 * @param droppedUncaptured    entities dropped at finish because their chunk's terrain was never captured
 * @param encodeDrops          reconstructed entities dropped because {@code entity.save} threw or the sink dropped them
 * @param createDrops          reconstructed entities dropped because the typed entity could not be created
 * @param flushDrops           reconstructed entities lost when a whole entity-chunk threw or nulled out during its
 *                             flush
 */
record EntityReconciliation(long received, int reconstructedWritten, int nestedPassengers,
        int droppedUncaptured, int encodeDrops, int createDrops, int flushDrops) {
    /** The received spawns explained by a terminal outcome: a written root, a nested passenger, or a counted drop. */
    public long accounted() {
        return (long) reconstructedWritten + nestedPassengers + droppedUncaptured + encodeDrops + createDrops
                + flushDrops;
    }

    /** Received minus accounted: the reload / id-reuse churn figure (workload-dependent, not a loss), reported only. */
    public long unaccounted() {
        return received - accounted();
    }

    /**
     * Whether a structural failure lost entities: a whole entity-chunk flush loss or a typed-entity
     * create failure, both near-zero in a healthy capture. The {@link #unaccounted} churn is not a loss and is not
     * counted here; the per-entity encode-null drops are real but low-baseline, so they are reported, not alarmed.
     */
    public boolean hasStructuralLoss() {
        return createDrops > 0 || flushDrops > 0;
    }
}
