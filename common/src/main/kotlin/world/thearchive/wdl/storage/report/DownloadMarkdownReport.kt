package world.thearchive.wdl.storage.report

import com.google.gson.JsonElement
import net.minecraft.ChatFormatting
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object DownloadMarkdownReport {
    internal const val PREVIOUS_SESSIONS_LIMIT = 10

    fun render(
        worldName: String,
        current: SessionRecord,
        priors: List<SessionRecord>,
        defaultsJson: JsonElement,
        repoUrl: String,
    ): String {
        val builder = StringBuilder()
        builder.appendLine("# ${escapeMarkdown(worldName)} Download Report")
        builder.appendLine()
        // Raw <img> rather than ![](): a Markdown image alone in a paragraph gets
        // center-aligned by some renderers, while an inline <img> flows left like the
        // surrounding text.
        builder.appendLine("<img src=\"../icon.png\" alt=\"${if (current.singleplayer != null) "World" else "Server"} Icon\">")
        builder.appendLine()

        renderHeader(builder, current)
        builder.appendLine()

        when {
            current.server != null -> renderServer(builder, current.server)
            current.singleplayer != null -> renderSourceWorld(builder, current.singleplayer)
        }
        builder.appendLine()

        renderSummary(builder, current)
        builder.appendLine()

        renderSoftware(builder, current)
        builder.appendLine()

        renderSettings(builder, current.settingsSnapshot, defaultsJson)
        builder.appendLine()

        if (priors.isNotEmpty()) {
            renderPriors(builder, priors)
            builder.appendLine()
        }

        builder.appendLine("---")
        builder.appendLine("*Made with [Archive World Downloader ${current.wdlVersion}]($repoUrl).*")
        return builder.toString()
    }

    private fun renderHeader(
        builder: StringBuilder,
        record: SessionRecord,
    ) {
        val finishedAtLine =
            if (record.finishedAt != null) {
                "**Finished At**: ${formatLocalUtc(record.finishedAt)}"
            } else {
                "**Finished At**: ${formatLocalUtc(record.startedAt)} (started; download did not complete)"
            }
        builder.appendLine("- $finishedAtLine")
        builder.appendLine("- **Downloaded By**: ${escapeMarkdown(record.downloadedBy.name)}")
        builder.appendLine("- **Duration**: ${formatDuration(record.durationSeconds)}")
        builder.appendLine("- **Status**: ${renderStatus(record)}")
    }

    private fun renderStatus(record: SessionRecord): String =
        when (record.interruptedBy) {
            null -> "Completed cleanly"
            Interruption.DISCONNECT -> "Interrupted by disconnect"
            Interruption.ERROR -> "Interrupted by error: ${record.errorMessage?.let(::escapeMarkdown) ?: "unknown"}"
            Interruption.CRASH -> "Interrupted by crash (detected on next session start)"
        }

    private fun renderServer(
        builder: StringBuilder,
        server: ServerEntry,
    ) {
        builder.appendLine("## Server")
        builder.appendLine("- **Address**: ${escapeMarkdown(server.address)}")
        // Split on the MOTD's own newline first so a two-line MOTD keeps its break;
        // each line is still collapsed and escaped, so the server controls only the
        // already-sanitized text, never the bullet structure.
        val motdLines =
            server.motd
                .split('\n')
                .map { escapeMarkdown(stripFormattingAndCollapse(it)) }
                .filter { it.isNotEmpty() }
        when (motdLines.size) {
            0 -> {}

            1 -> {
                builder.appendLine("- **MOTD**: ${motdLines[0]}")
            }

            else -> {
                builder.appendLine("- **MOTD**:")
                for (line in motdLines) builder.appendLine("  - $line")
            }
        }
        builder.appendLine("- **Version**: ${escapeMarkdown(server.version)}")
        if (server.viewDistance != null) builder.appendLine("- **View Distance**: ${server.viewDistance} chunks")
        if (server.simulationDistance != null) builder.appendLine("- **Simulation Distance**: ${server.simulationDistance} chunks")
    }

    private fun renderSourceWorld(
        builder: StringBuilder,
        sp: SingleplayerEntry,
    ) {
        builder.appendLine("## Source World")
        builder.appendLine("- **World Name**: ${escapeMarkdown(sp.worldName)}")
    }

    private fun renderSummary(
        builder: StringBuilder,
        record: SessionRecord,
    ) {
        builder.appendLine("## Summary")
        builder.appendLine("- **Players Downloaded**: ${record.players?.size ?: "?"}")

        val dimensions = record.dimensions
        when {
            dimensions == null -> {
                builder.appendLine("- **Dimensions**: ?")
            }

            dimensions.isEmpty() -> {
                builder.appendLine("- **Dimensions**: 0 (no chunks downloaded this session)")
            }

            else -> {
                builder.appendLine("- **Dimensions**: ${dimensions.size}")
                for (d in dimensions) {
                    builder.appendLine("  - `${d.path.replace('/', ':')}` (${formatThousands(d.chunkCount)} chunks)")
                }
            }
        }

        val statistics = record.statistics
        builder.appendLine("- **Chunks**: ${statistics?.chunksCaptured?.let(::formatThousands) ?: "?"}")
        builder.appendLine("- **Entities**: ${statistics?.entitiesCaptured?.let(::formatThousands) ?: "?"}")
        builder.appendLine("- **Containers**: ${statistics?.containers?.let(::formatThousands) ?: "?"}")
    }

    private fun renderSoftware(
        builder: StringBuilder,
        record: SessionRecord,
    ) {
        builder.appendLine("## Software")
        builder.appendLine("- **Archive World Downloader**: ${record.wdlVersion}")
        builder.appendLine("- **Minecraft**: ${record.mcVersion}")
        builder.appendLine("- **Loader**: ${record.loader.name.replaceFirstChar { it.uppercase() }} ${record.loader.version}")
    }

    private fun renderSettings(
        builder: StringBuilder,
        snapshot: JsonElement,
        defaults: JsonElement,
    ) {
        builder.appendLine("## Settings at Download Time")
        val diffs = SettingsDiff.diff(snapshot, defaults)
        if (diffs.isEmpty()) {
            builder.appendLine("(all defaults)")
            return
        }
        for (entry in diffs) {
            builder.appendLine("- `${entry.path}`: ${entry.value}")
        }
    }

    private fun renderPriors(
        builder: StringBuilder,
        priors: List<SessionRecord>,
    ) {
        builder.appendLine("## Previous Sessions")
        // priors are passed in oldest-first; render newest-first, capped at PREVIOUS_SESSIONS_LIMIT.
        val ordered = priors.asReversed()
        val window = ordered.take(PREVIOUS_SESSIONS_LIMIT)
        for (p in window) {
            val date = p.finishedAt ?: p.startedAt
            val duration = formatDuration(p.durationSeconds)
            val chunks = p.statistics?.chunksCaptured?.let(::formatThousands) ?: "?"
            val trailer =
                when (p.interruptedBy) {
                    null -> "clean"
                    Interruption.DISCONNECT -> "interrupted by disconnect"
                    Interruption.ERROR -> "interrupted by error"
                    Interruption.CRASH -> "interrupted by crash"
                }
            builder.appendLine("- ${formatUtcOnly(date)}, $duration, $chunks chunks ($trailer)")
        }
        val remainder = ordered.size - window.size
        if (remainder > 0) {
            builder.appendLine()
            builder.appendLine("(…and $remainder more in download.jsonl)")
        }
    }

    private fun formatThousands(value: Int): String = String.format(Locale.US, "%,d", value)

    private fun formatDuration(seconds: Int?): String {
        if (seconds == null) return "? duration"
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val remainderSeconds = seconds % 60
        return if (hours >= 1) "${hours}h ${minutes}m" else "${minutes}m ${remainderSeconds}s"
    }

    private fun formatLocalUtc(iso: String): String {
        val instant = Instant.parse(iso)
        // zzz = short zone name ("CEST"), vs zzzz for the full name; pinned to US so
        // the abbreviation matches the rest of the English report (and falls back to a
        // GMT offset only for zones CLDR has no abbreviation for).
        val local =
            DateTimeFormatter
                .ofPattern(
                    "yyyy-MM-dd HH:mm (zzz)",
                ).withLocale(Locale.US)
                .withZone(ZoneId.systemDefault())
                .format(instant)
        val utc = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneId.of("UTC")).format(instant)
        // Same instant as a Unix timestamp (epoch seconds) for machine use; the ISO
        // string is truncated to seconds at capture time, so this is exact.
        return "$local | $utc | epoch ${instant.epochSecond}"
    }

    private fun formatUtcOnly(iso: String): String {
        val instant = Instant.parse(iso)
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneId.of("UTC")).format(instant)
    }

    private fun stripFormattingAndCollapse(s: String): String {
        // ChatFormatting.stripFormatting only drops § followed by a valid format
        // code (0-9, A-F, K-O, R, case-insensitive), matching how vanilla renders
        // the same string; a stray '§X' stays verbatim rather than silently
        // eating the next char. The collapse-and-trim pass still flattens
        // whitespace runs (including embedded newlines).
        val stripped = ChatFormatting.stripFormatting(s) ?: ""
        return stripped.replace(Regex("\\s+"), " ").trim()
    }

    // Escapes markdown metacharacters and flattens newlines in server-controlled
    // strings so a hostile server cannot inject links, images, headings, or new
    // report lines into download.md. Not applied to values we control (version,
    // loader, settings) or to dimension paths (already in a code span, and the
    // ResourceLocation grammar excludes backticks).
    private val MARKDOWN_SPECIAL = Regex("""[\\`*_\[\]()<>|#!~{}]""")

    private fun escapeMarkdown(s: String): String =
        s
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .let { collapsed -> MARKDOWN_SPECIAL.replace(collapsed) { match -> "\\" + match.value } }
            .trim()
}
