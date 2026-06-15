package world.thearchive.wdl.capture

// The three outcomes of the start-of-capture seed dispatched onto the render
// thread once the drain's collect loop has subscribed.
internal enum class StartSeedAction {
    // Seed the live capture from current world state (the normal start).
    SEED,

    // Re-emit the done tail so a drain that was asked to stop before this
    // subscriber existed still receives a termination signal.
    SIGNAL_DONE,

    // Do nothing.
    NONE,
}

// Decides what the queued start-seed should do given the state observed when it
// finally runs on the render thread. The liveness check short-circuits ahead of
// everything else: a fast stop can let the IO drain close its channel and run
// its cleanup tail (which also resets stopRequested) before the render thread
// dequeues this seed, so neither the seed nor the done re-emit may run once the
// drain has terminated, or they land in the closed channel and escalate as
// spurious "data dropped" errors. Keying on stopRequested alone is not enough
// because onDrainComplete clears it in that same window.
internal fun startSeedAction(
    drainAlive: Boolean,
    stopRequested: Boolean,
    levelPresent: Boolean,
): StartSeedAction =
    when {
        !drainAlive -> StartSeedAction.NONE
        stopRequested || !levelPresent -> StartSeedAction.SIGNAL_DONE
        else -> StartSeedAction.SEED
    }
