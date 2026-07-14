package world.thearchive.wdl.core;

/** Lifecycle of a capture run: {@code IDLE -> RECORDING -> SAVING -> IDLE}. */
public enum CaptureState {
    IDLE,
    RECORDING,
    SAVING
}
