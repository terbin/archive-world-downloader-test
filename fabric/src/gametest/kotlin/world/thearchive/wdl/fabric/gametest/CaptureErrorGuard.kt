package world.thearchive.wdl.fabric.gametest

import org.apache.logging.log4j.Level
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.appender.AbstractAppender
import org.apache.logging.log4j.core.config.Property
import java.util.concurrent.CopyOnWriteArrayList
import org.apache.logging.log4j.core.Logger as CoreLogger

/**
 * Fails any scenario in which the WDL capture/storage pipeline logged an error. Each behavioral
 * scenario asserts specific captured data, but none of them assert that the pipeline reported no
 * errors, so a data-loss-class bug can run fully green while silently discarding capture data: a
 * storeable dropped into an already-closed drain channel, for instance, is escalated to an ERROR on
 * the "wdl" logger yet leaves every per-artifact assertion intact. This guard turns that whole class
 * of silent capture failures into an automatic scenario failure.
 *
 * A Log4j2 appender attached to the "wdl" logger records every ERROR-or-worse event; a scenario calls
 * [reset] at session start and [assertClean] after its drain barrier. Scoping to the "wdl" logger,
 * rather than the root, excludes unrelated engine errors (a headless run logs benign narrator and
 * sound-system ERRORs on the Minecraft logger). The runtime LoggerContext is synchronous, so an event
 * is recorded inline on whichever thread logs it, including the IO drain dispatcher; by the time the
 * drain barrier returns every error is already recorded, so [assertClean] needs no flush.
 */
internal object CaptureErrorGuard {
    private const val LOGGER_NAME = "wdl"

    private val captured = CopyOnWriteArrayList<String>()

    // Records only the formatted string in append(): Log4j2 pools and mutates LogEvent instances, so
    // the event itself is never retained past the call.
    private val appender =
        object : AbstractAppender("wdl-capture-error-guard", null, null, false, Property.EMPTY_ARRAY) {
            override fun append(event: LogEvent) {
                if (event.level.isMoreSpecificThan(Level.ERROR)) {
                    captured += "[${event.loggerName}] ${event.message.formattedMessage}"
                }
            }
        }

    @Volatile private var installed = false

    private fun install() {
        if (installed) return
        appender.start()
        // addAppender on the core Logger creates a LoggerConfig specific to "wdl" if none exists, so the
        // appender is scoped to the wdl logger and its children, not the root. The cast holds because
        // log4j-core backs the api at runtime.
        (LogManager.getLogger(LOGGER_NAME) as CoreLogger).addAppender(appender)
        installed = true
    }

    // Arm the guard for a scenario: install the appender once, then drop any events recorded before
    // this scenario's capture begins.
    fun reset() {
        install()
        captured.clear()
    }

    // Fail the scenario if the pipeline logged any error since the last [reset].
    fun assertClean() {
        val errors = captured.toList()
        if (errors.isNotEmpty()) {
            throw AssertionError(
                "the WDL capture pipeline logged ${errors.size} error(s) during this scenario; " +
                    "captured data was silently dropped or failed to save:\n" +
                    errors.joinToString("\n") { "  - $it" },
            )
        }
    }
}
