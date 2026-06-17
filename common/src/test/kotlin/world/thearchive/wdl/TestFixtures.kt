package world.thearchive.wdl

import world.thearchive.wdl.config.CURRENT_CONFIG_VERSION
import world.thearchive.wdl.config.ConfigBackup
import world.thearchive.wdl.storage.SessionSentinel
import java.util.UUID

// Shared sample-data and forwarded-production-name fixtures for the JUnit
// suite. Every literal here repeats across two or more test files; single-use
// literals stay inline at their call site.
internal object TestFixtures {
    // ISO timestamps. SAMPLE_STARTED_AT and SAMPLE_FINISHED_AT live in the
    // same minute window so duration-derived assertions track 412 seconds.
    const val SAMPLE_STARTED_AT = "2026-05-23T14:25:19Z"
    const val SAMPLE_FINISHED_AT = "2026-05-23T14:32:11Z"

    // Chunk-row savedAt is intentionally a different date from session
    // started_at so a future find-and-replace cannot accidentally collapse
    // the two pins.
    const val SAMPLE_CHUNK_SAVED_AT = "2026-05-27T14:25:19Z"

    const val SAMPLE_DURATION_SECONDS = 412

    const val SAMPLE_PLAYER_NAME = "Steve"
    val SAMPLE_PLAYER_UUID: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111")
    val SAMPLE_DOWNLOAD_ID: UUID = UUID.fromString("22222222-2222-2222-2222-222222222222")

    const val SAMPLE_WDL_VERSION = "test-wdl-version"
    const val SAMPLE_MC_VERSION = "test-mc-version"
    const val SAMPLE_LOADER_NAME = "test-loader"
    const val SAMPLE_LOADER_VERSION = "test-loader-version"

    // Forward production filename and version constants so a rename at the
    // production site breaks the build at the fixture site rather than
    // silently mismatching at test runtime.
    const val SENTINEL_NAME = SessionSentinel.SENTINEL_NAME
    const val JSONL_NAME = SessionSentinel.JSONL_NAME
    const val CONFIG_FILE_NAME = ConfigBackup.CONFIG_FILE_NAME
    const val CONFIG_VERSION = CURRENT_CONFIG_VERSION

    // Deterministic UUID generator for tests that need distinct-but-not-random
    // ids. Failure messages stay reproducible across runs.
    fun sampleUuid(index: Int): UUID = UUID(0L, index.toLong())
}
