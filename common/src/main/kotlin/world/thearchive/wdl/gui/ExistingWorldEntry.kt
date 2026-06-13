package world.thearchive.wdl.gui

import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.Util
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.ObjectSelectionList
import net.minecraft.client.gui.screens.FaviconTexture
import net.minecraft.client.renderer.RenderType
import net.minecraft.locale.Language
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.log
import world.thearchive.wdl.mc
import world.thearchive.wdl.resolveContained
import world.thearchive.wdl.storage.report.SessionRecord
import kotlin.time.Instant

private data class DetailCell(
    val label: String,
    val value: String,
)

internal class ExistingWorldEntry(
    val displayLabel: String,
    val folderName: String,
    val sortKey: Instant,
    val dateLabel: String,
    val isRecoverable: Boolean,
    val health: WorldHealth,
    val records: List<SessionRecord>,
    private val iconBytes: ByteArray?,
) : ObjectSelectionList.Entry<ExistingWorldEntry>() {
    // Folder size in bytes, populated asynchronously by WorldSizeScanner;
    // null until the walk completes (or if it returned 0 / failed).
    @Volatile
    var sizeBytes: Long? = null

    // Recover affordance bounds, cached on render for hit-testing.
    private var recoverX0 = 0
    private var recoverX1 = -1
    private var recoverY0 = 0
    private var recoverY1 = 0

    // Open-folder link bounds, cached on render for hit-testing.
    private var openX0 = 0
    private var openX1 = -1
    private var openY0 = 0
    private var openY1 = 0

    private var favicon: FaviconTexture? = null

    // Immutable for the entry's lifetime (records are passed in by the
    // scan and never mutated post-construction).
    private val chunksTotal: Long = records.sumOf { (it.statistics?.chunksCaptured ?: 0).toLong() }

    // Lang-coupled caches. The Language singleton swaps on resource
    // reload, so reference identity is the cheapest invalidation signal.
    // The first render call seeds; subsequent frames hit the cache.
    private var cachedLanguage: Language? = null
    private var chipRecover: String = ""
    private var chipInterrupted: String = ""
    private var chipCorrupt: String = ""
    private var line2: List<DetailCell> = emptyList()
    private var arrowTooltip: List<FormattedCharSequence> = emptyList()

    // Title ellipsize cache. labelMax derives from entryWidth and dateWidth,
    // both stable across frames on a steady layout; resize changes them
    // so the cache invalidates by labelMax.
    private var lastLabelMax: Int = Int.MIN_VALUE
    private var cachedTitle: String = ""

    // Size byte cache, single-slot keyed on the volatile sizeBytes value.
    private var lastSizeBytes: Long? = null
    private var cachedSizeText: String? = null

    private fun ensureFavicon() {
        if (favicon != null) return
        val texture = FaviconTexture.forWorld(mc.textureManager, folderName)
        favicon = texture
        val bytes = iconBytes ?: return
        try {
            texture.upload(NativeImage.read(bytes))
        } catch (e: Exception) {
            log.warn("Failed to decode favicon for {}", folderName, e)
        }
    }

    fun close() {
        favicon?.close()
        favicon = null
    }

    private fun ensureLanguageCache() {
        val current = Language.getInstance()
        if (cachedLanguage === current) return
        cachedLanguage = current
        chipRecover = Component.translatable("wdl.gui.download.existing.recover").string
        chipInterrupted = Component.translatable("wdl.gui.download.existing.health.interrupted").string
        chipCorrupt = Component.translatable("wdl.gui.download.existing.health.corrupt").string

        val statistics = records.lastOrNull()?.statistics
        line2 =
            buildList {
                if (chunksTotal > 0) {
                    add(DetailCell(Component.translatable("wdl.gui.download.detail.chunks").string, chunksTotal.toString()))
                }
                if (statistics != null) {
                    add(
                        DetailCell(
                            Component.translatable("wdl.gui.download.detail.entities").string,
                            statistics.entitiesCaptured.toString(),
                        ),
                    )
                    add(DetailCell(Component.translatable("wdl.gui.download.detail.containers").string, statistics.containers.toString()))
                }
            }
        arrowTooltip = computeArrowTooltip()
    }

    private fun computeArrowTooltip(): List<FormattedCharSequence> =
        buildList {
            add(Component.translatable("wdl.gui.download.existing.tooltip.folder", folderName).visualOrderText)

            val last = records.lastOrNull()
            val wdlVersionString: String? = last?.wdlVersion
            val mcVersionString: String? = last?.mcVersion
            if (wdlVersionString != null || mcVersionString != null) {
                val wdlLabel = Component.translatable("wdl.gui.download.detail.wdl_version").string
                val mcLabel = Component.translatable("wdl.gui.download.detail.mc_version").string
                val parts =
                    buildList {
                        if (wdlVersionString != null) add("$wdlLabel $wdlVersionString")
                        if (mcVersionString != null) add("$mcLabel $mcVersionString")
                    }
                add(Component.literal(parts.joinToString(" · ")).visualOrderText)
            }
        }

    private fun ellipsizeTitle(
        font: Font,
        labelMax: Int,
    ): String {
        if (labelMax == lastLabelMax) return cachedTitle
        lastLabelMax = labelMax
        cachedTitle = font.ellipsize(displayLabel, labelMax)
        return cachedTitle
    }

    private fun formatSizeText(): String? {
        val current = sizeBytes
        if (current == lastSizeBytes) return cachedSizeText
        lastSizeBytes = current
        cachedSizeText = current?.let { formatBytes(it) }
        return cachedSizeText
    }

    private fun drawPair(
        context: GuiGraphics,
        font: Font,
        label: String,
        value: String,
        startX: Int,
        lineY: Int,
    ): Int {
        context.drawString(font, label, startX, lineY, SUBTITLE_COLOR_ARGB)
        val afterLabel = startX + font.width(label) + 4
        context.drawString(font, value, afterLabel, lineY, SUBTITLE_COLOR_ARGB)
        return afterLabel + font.width(value)
    }

    private fun drawCells(
        context: GuiGraphics,
        font: Font,
        cells: List<DetailCell>,
        metaLeft: Int,
        separator: String,
        separatorWidth: Int,
        lineY: Int,
    ) {
        var pairX = metaLeft
        for (i in cells.indices) {
            val cell = cells[i]
            if (i > 0) {
                context.drawString(font, separator, pairX + 6, lineY, SUBTITLE_COLOR_ARGB)
                pairX += 6 + separatorWidth + 6
            }
            pairX = drawPair(context, font, cell.label, cell.value, pairX, lineY)
        }
    }

    override fun render(
        context: GuiGraphics,
        index: Int,
        y: Int,
        x: Int,
        entryWidth: Int,
        entryHeight: Int,
        mouseX: Int,
        mouseY: Int,
        hovered: Boolean,
        tickDelta: Float,
    ) {
        ensureFavicon()
        ensureLanguageCache()
        renderFavicon(context, x, y)

        val font = mc.font
        val rightEdge = x + entryWidth - 4
        val dateWidth = renderDateLine(context, font, rightEdge, y)
        val arrowX = renderArrowAndTooltip(context, font, rightEdge, y, mouseX, mouseY)
        renderStatusChip(context, font, arrowX, y, mouseX, mouseY)
        renderTitleLine(context, font, x, y, entryWidth, dateWidth)
        renderMetaCells(context, font, x + 4 + ICON_ADVANCE, y)
    }

    private fun renderFavicon(
        context: GuiGraphics,
        x: Int,
        y: Int,
    ) {
        context.blit(
            RenderType::guiTextured,
            favicon!!.textureLocation(),
            x + 2,
            y + 3,
            0f,
            0f,
            16,
            16,
            16,
            16,
        )
    }

    // Right column line 1: date only (right-anchored). Returns the date
    // string's pixel width so renderTitleLine knows the left column's
    // available width for ellipsize.
    private fun renderDateLine(
        context: GuiGraphics,
        font: Font,
        rightEdge: Int,
        y: Int,
    ): Int {
        if (dateLabel.isEmpty()) return 0
        val dateWidth = font.width(dateLabel)
        context.drawString(font, dateLabel, rightEdge - dateWidth, y + 4, SUBTITLE_COLOR_ARGB)
        return dateWidth
    }

    // Right column line 2: arrow anchors the rightmost slot; chip/size
    // sits to its left with a 4-px gap. Stores openX*/Y* hit bounds for
    // the mouseClicked handler, and returns the arrow's left edge so
    // renderStatusChip can place itself to the arrow's left.
    private fun renderArrowAndTooltip(
        context: GuiGraphics,
        font: Font,
        rightEdge: Int,
        y: Int,
        mouseX: Int,
        mouseY: Int,
    ): Int {
        val arrowWidth = font.width(ARROW_GLYPH)
        val arrowX = rightEdge - arrowWidth
        val arrowY = y + 14
        val arrowHot = mouseX >= arrowX && mouseX <= arrowX + arrowWidth && mouseY >= arrowY && mouseY <= arrowY + 9
        context.drawString(
            font,
            ARROW_GLYPH,
            arrowX,
            arrowY,
            if (arrowHot) HOVER_COLOR_ARGB else SUBTITLE_COLOR_ARGB,
        )
        openX0 = arrowX
        openX1 = arrowX + arrowWidth
        openY0 = arrowY
        openY1 = arrowY + 9
        if (arrowHot) {
            DownloadScreen.setTooltipForNextRenderPass(arrowTooltip)
        }
        return arrowX
    }

    // Renders the status chip (Recover / Interrupted / Corrupt / Size /
    // None) to the left of the arrow. Invalidates recoverX1 at the top so
    // a frame whose chip is non-Recover does not inherit the prior frame's
    // recover-hit bounds; sets recoverX*/Y* when the chip IS Recover so
    // mouseClicked can hit-test the affordance.
    private fun renderStatusChip(
        context: GuiGraphics,
        font: Font,
        arrowX: Int,
        y: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        recoverX1 = -1
        val chip = chipFor(isRecoverable, health, formatSizeText())
        val chipText = chipTextFor(chip) ?: return
        val w = font.width(chipText)
        val tX = arrowX - 4 - w
        val tY = y + 14
        val color =
            if (chip is Chip.Recover) {
                val hot = mouseX >= tX && mouseX <= tX + w && mouseY >= tY && mouseY <= tY + 9
                if (hot) AMBER_HOVER_ARGB else AMBER_COLOR_ARGB
            } else {
                chipBaseColorFor(chip)
            }
        context.drawString(font, chipText, tX, tY, color)
        if (chip is Chip.Recover) {
            recoverX0 = tX
            recoverX1 = tX + w
            recoverY0 = tY
            recoverY1 = tY + 9
        }
    }

    private fun chipTextFor(chip: Chip): String? =
        when (chip) {
            Chip.Recover -> chipRecover
            Chip.Interrupted -> chipInterrupted
            Chip.Corrupt -> chipCorrupt
            is Chip.Size -> chip.text
            Chip.None -> null
        }

    private fun chipBaseColorFor(chip: Chip): Int =
        when (chip) {
            Chip.Recover -> AMBER_COLOR_ARGB
            Chip.Interrupted -> AMBER_COLOR_ARGB
            Chip.Corrupt -> CORRUPT_COLOR_ARGB
            is Chip.Size, Chip.None -> SUBTITLE_COLOR_ARGB
        }

    // Title (line 1, left): bold amber so the world name reads as the row
    // heading rather than blending with the gray metadata. Ellipsize on
    // the prefixed string so the bold widths are counted; §-codes are
    // stripped from the width contribution by Font. The labelMax derives
    // from entryWidth minus dateWidth (right-column line 1) so the title
    // never overdraws the date.
    private fun renderTitleLine(
        context: GuiGraphics,
        font: Font,
        x: Int,
        y: Int,
        entryWidth: Int,
        dateWidth: Int,
    ) {
        val labelMax = entryWidth - dateWidth - 12 - ICON_ADVANCE
        context.drawString(font, ellipsizeTitle(font, labelMax), x + 4 + ICON_ADVANCE, y + 4, TITLE_COLOR_ARGB)
    }

    // Lines 2-3 left: cell rows packed left-to-right with mid-dot
    // separators. Every cell renders in subtitle gray, so the row reads
    // as a uniform secondary block with the title and status chip as the
    // only accent colors.
    private fun renderMetaCells(
        context: GuiGraphics,
        font: Font,
        metaLeft: Int,
        y: Int,
    ) {
        val separator = "·"
        val separatorWidth = font.width(separator)
        drawCells(context, font, line2, metaLeft, separator, separatorWidth, y + 14)
    }

    override fun mouseClicked(
        mouseX: Double,
        mouseY: Double,
        button: Int,
    ): Boolean {
        if (mouseX >= openX0 && mouseX <= openX1 && mouseY >= openY0 && mouseY <= openY1) {
            val folder = mc.levelSource.baseDir.resolveContained(folderName)
            if (folder != null) {
                Util.getPlatform().openFile(folder.toFile())
            } else {
                log.warn("Refusing to open folder outside saves dir: $folderName")
            }
            return true
        }
        if (isRecoverable && mouseX >= recoverX0 && mouseX <= recoverX1 && mouseY >= recoverY0 && mouseY <= recoverY1) {
            mc.setScreen(null)
            CaptureController.start(folderName, verbatim = true, confirmed = true)
            return true
        }
        DownloadScreen.worldNameTextEntryWidget.setValue(folderName)
        DownloadScreen.worldNameTextEntryWidget.moveCursorTo(DownloadScreen.worldNameTextEntryWidget.value.length, false)
        DownloadScreen.existingListWidget?.setSelected(this)
        DownloadScreen.setFocused(DownloadScreen.worldNameTextEntryWidget)
        // Record the exact folder after setValue (which fired the responder
        // and cleared it) so submitDownload resumes the full name even if the
        // field truncated the display to MAX_LEVEL_NAME_LENGTH.
        DownloadScreen.selectedFolder = folderName
        return true
    }

    override fun getNarration(): Component =
        Component.translatable(
            "wdl.gui.download.existing.narration",
            displayLabel,
            dateLabel,
        )
}
