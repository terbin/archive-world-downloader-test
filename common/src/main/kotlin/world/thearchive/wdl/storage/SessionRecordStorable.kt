package world.thearchive.wdl.storage

import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.capture.finalizeSessionRecord

// Drains just ahead of WorldArchiveStorable so the session record (download.jsonl
// + download.md) is written and the crash sentinel deleted before the zip walks the
// world folder. Without this the archive captured a still-active .session-active.json
// and no completion row, so extracting and resuming it would synthesize a crash row.
// The session-state owner is CaptureController, but the finalize work is idempotent and
// runs as a fallback from invokeOnCompletion on paths that never reach this storeable.
internal class SessionRecordStorable : Storable {
    override fun shouldStore() = true

    override fun store(session: LevelStorageSource.LevelStorageAccess) {
        finalizeSessionRecord()
    }
}
