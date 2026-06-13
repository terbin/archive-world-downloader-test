package world.thearchive.wdl.gui

import world.thearchive.wdl.storage.report.Interruption
import world.thearchive.wdl.storage.report.SessionRecord

internal enum class WorldHealth { OK, INTERRUPTED, CORRUPT }

// Pure derivation of the specification's three-state health model. isLastRecordInterrupted
// is true when the last parsed download.jsonl record's interruptedBy is ERROR
// or CRASH (DISCONNECT is excluded: a clean server-leave still drains level.dat).
// Absent or indeterminate data passes false so health degrades toward OK, never alarm.
internal fun deriveHealth(
    isLevelDatReadable: Boolean,
    isRecoverable: Boolean,
    isLastRecordInterrupted: Boolean,
): WorldHealth =
    when {
        !isLevelDatReadable && !isRecoverable -> WorldHealth.CORRUPT
        !isLevelDatReadable && isRecoverable -> WorldHealth.INTERRUPTED
        isLevelDatReadable && isLastRecordInterrupted -> WorldHealth.INTERRUPTED
        else -> WorldHealth.OK
    }

// Whether the last parsed record signals an interruption worth alarming on.
// DISCONNECT is deliberately NOT alarming: a disconnect still completes the
// drain + writes level.dat, so an intact capture must not earn the chip.
// Absent/empty history or a null cause -> false (degrade to OK).
internal fun isLastRecordInterrupted(records: List<SessionRecord>): Boolean =
    when (records.lastOrNull()?.interruptedBy) {
        Interruption.ERROR, Interruption.CRASH -> true
        else -> false
    }

// One row's right-column chip: either an action (Recover), a health
// alarm (interrupted/corrupt), the size badge on OK rows, or nothing
// when the row is OK but the async size walk has not landed yet.
// Recoverable wins regardless of the health enum so a crash that
// still wrote level.dat surfaces the clickable Recover. The sealed
// variants make clickability structural: only Chip.Recover is
// clickable, so renderers branch on `is Chip.Recover` rather than
// reading a parallel boolean.
internal sealed interface Chip {
    data object Recover : Chip

    data object Interrupted : Chip

    data object Corrupt : Chip

    data class Size(
        val text: String,
    ) : Chip

    data object None : Chip
}

internal fun chipFor(
    isRecoverable: Boolean,
    health: WorldHealth,
    sizeText: String?,
): Chip =
    when {
        isRecoverable -> Chip.Recover
        health == WorldHealth.INTERRUPTED -> Chip.Interrupted
        health == WorldHealth.CORRUPT -> Chip.Corrupt
        sizeText != null -> Chip.Size(sizeText)
        else -> Chip.None
    }
