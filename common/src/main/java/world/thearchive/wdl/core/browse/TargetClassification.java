package world.thearchive.wdl.core.browse;

/**
 * How a candidate download folder relates to what is on disk, the shared decision behind the download screen's
 * primary action and the {@code /wdl start <name>} command: {@link #NEW} does not yet exist (start fresh),
 * {@link #RESUME_EXISTING} already exists (route through the merge confirm and resume), and {@link #REFUSE_LOADED}
 * is the currently-loaded single-player world (refused as a target). MC-free core, so the classification crosses
 * the capture seam on every band.
 */
public enum TargetClassification {
    NEW,
    RESUME_EXISTING,
    REFUSE_LOADED
}
