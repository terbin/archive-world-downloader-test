package world.thearchive.wdl.gui

import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.ObjectSelectionList
import net.minecraft.client.gui.components.StringWidget
import net.minecraft.client.gui.layouts.FrameLayout
import net.minecraft.client.gui.layouts.GridLayout
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import world.thearchive.wdl.MAX_LEVEL_NAME_LENGTH
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.config
import world.thearchive.wdl.mc
import world.thearchive.wdl.storage.WorldSizeScanner
import world.thearchive.wdl.update.Semver
import world.thearchive.wdl.update.UpdateBannerWidget
import world.thearchive.wdl.update.UpdateCheck

internal object DownloadScreen : Screen(Component.empty()) {
    internal lateinit var worldNameTextEntryWidget: EditBox
    private lateinit var downloadingLabelWidget: StringWidget
    private lateinit var downloadButton: Button
    private lateinit var cancelButton: Button
    private lateinit var openSavesFolderLink: AbstractWidget
    private const val BUTTON_WIDTH = 90
    private const val BUTTON_HEIGHT = 20
    private const val TOP_Y = 4
    private const val ROW_HEIGHT = 26

    // Pixels of empty space between the bottom of the existing-worlds list and
    // the bottom edge of the screen.
    private const val LIST_BOTTOM_MARGIN = 12
    private const val BANNER_TOP_GAP = 6

    var pendingName: String? = null

    // Exact on-disk folder name of the existing-world row the user selected, or
    // null when the name field holds a freshly-typed name. Set on row click and
    // cleared by the field's responder on any text change, so editing the
    // filled-in name reverts to a new typed capture. A non-null value resumes
    // the full folder name rather than the field value, which the
    // MAX_LEVEL_NAME_LENGTH cap may have truncated.
    internal var selectedFolder: String? = null

    private var isExistingListExpanded: Boolean = false
    private var existingEntries: List<ExistingWorldEntry> = emptyList()
    private var disclosureWidget: DisclosureClickableWidget? = null
    internal var existingListWidget: ExistingWorldListWidget? = null
    private var lastDisclosureAttached: Boolean = false
    private var lastListAttached: Boolean = false
    private var lastSavesLinkAttached: Boolean = false
    private var lastCapturing: Boolean = false
    private var bannerWidget: UpdateBannerWidget? = null

    // Cached scan result that survives resize-driven init() calls. Filled by
    // the async scan when it completes; cleared in removed() when the screen
    // closes, so the next open re-scans. Resize cycles MC's screen.init() but
    // not removed(), so reusing this cache makes resize a no-IO rebuild.
    private var cachedExistingEntries: List<ExistingWorldEntry>? = null
    private val scanScope: CoroutineScope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO + CoroutineName("wdl-download-scan"),
        )
    private var scanJob: Job? = null

    override fun resize(
        mc: Minecraft,
        width: Int,
        height: Int,
    ) {
        // Snapshot here, not in init(), so close-and-reopen drops the field
        // (the singleton-object lateinit would otherwise survive removed()).
        if (::worldNameTextEntryWidget.isInitialized) {
            val typed = worldNameTextEntryWidget.value
            if (typed.isNotEmpty() && pendingName == null) pendingName = typed
        }
        super.resize(mc, width, height)
    }

    override fun init() {
        // Resize hits init() but not removed(), so cachedExistingEntries (and
        // their FaviconTexture handles) survive across the rebuild. A fresh
        // open already cleared the cache in removed(), so existingEntries is
        // empty and the close() walk is a no-op.
        if (cachedExistingEntries == null) {
            existingEntries.forEach(ExistingWorldEntry::close)
        }
        selectedFolder = null
        setupEntryGrid()
        setupBanner()
        setupOpenSavesFolderLink()
        setupExistingList()
        setupActionButtons()
        lastDisclosureAttached = false
        lastListAttached = false
        lastSavesLinkAttached = false
        lastCapturing = !CaptureController.isCapturing
        // init replaces downloadButton, so the cached message-key must be
        // reset; otherwise tick's cache hit would skip setMessage on the new
        // Button and the user would see the buildButton default during state
        // mismatches (e.g. open while a capture is already running).
        lastDownloadButtonKey = null
        updateExistingListMembership()
        updateEntryRowMembership()
        // Resize hits init() too, so re-baselining here would snap the pan
        // back to the (already-rotated) live yaw mid-spin. The isActive gate
        // distinguishes first-open from resize; close clears it via removed().
        if (!DownloadCameraPan.isActive()) {
            mc.player?.let { DownloadCameraPan.onOpen(it.yRot) }
        }
        setInitialFocus(worldNameTextEntryWidget)
    }

    override fun removed() {
        scanJob?.cancel()
        scanJob = null
        // Cancel any in-flight per-row size walks: their closures pin this
        // screen's entry list, so a survivor would write into rows the next
        // open replaces.
        WorldSizeScanner.cancelAll()
        existingEntries.forEach(ExistingWorldEntry::close)
        cachedExistingEntries = null
        // bannerWidget is attached on init() and may survive a screen close
        // without explicit dismissal (the user closes the window before
        // pressing the dismiss control). Null it here for symmetry with the
        // existingEntries.close walk above so the singleton does not retain
        // the prior init's UpdateBannerWidget across the closed window.
        bannerWidget = null
        DownloadCameraPan.onClose()
        super.removed()
    }

    private var lastDownloadButtonKey: String? = null

    override fun tick() {
        val labelKey =
            when {
                CaptureController.isCapturing -> "wdl.gui.download.button.stop_download"
                selectedFolder != null -> "wdl.gui.download.button.resume_download"
                else -> "wdl.gui.download.button.start_download"
            }
        if (labelKey != lastDownloadButtonKey) {
            lastDownloadButtonKey = labelKey
            downloadButton.message = Component.translatable(labelKey)
        }
        updateEntryRowMembership()
        updateExistingListMembership()
        super.tick()
    }

    private fun updateEntryRowMembership() {
        val isCapturing = CaptureController.isCapturing
        if (isCapturing == lastCapturing) return
        if (isCapturing) {
            downloadingLabelWidget.message =
                Component.translatable("wdl.gui.download.downloading_label", CaptureController.currentLevelName)
            removeWidget(worldNameTextEntryWidget)
            addRenderableWidget(downloadingLabelWidget)
        } else {
            removeWidget(downloadingLabelWidget)
            addRenderableWidget(worldNameTextEntryWidget)
        }
        lastCapturing = isCapturing
    }

    private fun updateExistingListMembership() {
        val isCapturing = CaptureController.isCapturing
        val shouldShowDisclosure = !isCapturing && existingEntries.isNotEmpty()
        val shouldShowList = shouldShowDisclosure && isExistingListExpanded
        val shouldShowSavesLink = !isCapturing
        lastDisclosureAttached = attachIf(shouldShowDisclosure, lastDisclosureAttached, disclosureWidget)
        lastListAttached = attachIf(shouldShowList, lastListAttached, existingListWidget)
        lastSavesLinkAttached = attachIf(shouldShowSavesLink, lastSavesLinkAttached, openSavesFolderLink)
    }

    // Returns the new attached-state flag. Updates the flag even when widget
    // is null so the flag stays in sync with the latest condition.
    private fun attachIf(
        condition: Boolean,
        state: Boolean,
        widget: AbstractWidget?,
    ): Boolean {
        if (condition == state) return state
        if (widget != null) {
            if (condition) addRenderableWidget(widget) else removeWidget(widget)
        }
        return condition
    }

    private fun setupEntryGrid() {
        val entryGridWidget = buildGridWidget()
        val adder = entryGridWidget.createRowHelper(3)

        worldNameTextEntryWidget =
            EnterKeyTextField(
                font,
                0,
                0,
                250,
                20,
                Component.nullToEmpty(CaptureController.levelName),
            ).apply {
                setHint(Component.nullToEmpty(CaptureController.levelName))
                setMaxLength(MAX_LEVEL_NAME_LENGTH)
                setResponder { selectedFolder = null }
            }
        pendingName?.let {
            worldNameTextEntryWidget.setValue(it)
            pendingName = null
        }
        adder.addChild(worldNameTextEntryWidget, 3)

        entryGridWidget.arrangeElements()
        FrameLayout.alignInRectangle(entryGridWidget, 0, TOP_Y, width, height, 0.5f, 0.05f)
        entryGridWidget.visitWidgets(this::addRenderableWidget)

        downloadingLabelWidget =
            StringWidget(
                worldNameTextEntryWidget.width,
                worldNameTextEntryWidget.height,
                Component.translatable("wdl.gui.download.downloading_label", CaptureController.currentLevelName),
                font,
            ).apply {
                setX(worldNameTextEntryWidget.x)
                setY(worldNameTextEntryWidget.y)
                alignLeft()
            }
    }

    private fun disclosureRowY(): Int {
        val bannerOffset = if (bannerWidget != null) UpdateBannerWidget.HEIGHT + BANNER_TOP_GAP else 0
        return (buttonRowY() + BUTTON_HEIGHT + 8 + bannerOffset).coerceAtLeast(TOP_Y + 50)
    }

    private fun listWidth(): Int = (width - 20).coerceIn(280, 600)

    private fun setupOpenSavesFolderLink() {
        val listWidth = listWidth()
        val rowX = (width - listWidth) / 2
        val rowY = disclosureRowY()
        val label = Component.translatable("wdl.gui.download.link.open_saves_folder").string
        val labelWidth = font.width(label)
        val linkWidth = labelWidth + 8
        val linkX = rowX + listWidth - linkWidth
        openSavesFolderLink = OpenSavesFolderLink(linkX, rowY, linkWidth, 14)
    }

    private fun setupExistingList() {
        val cached = cachedExistingEntries
        if (cached != null) {
            existingEntries = cached
            buildExistingListWidgets()
            seedWorldSizeScans()
            return
        }
        existingEntries = emptyList()
        disclosureWidget = null
        existingListWidget = null
        // If a scan is already in flight (e.g. resize hit init() before the
        // first scan finished), let it finish; the same disk state still
        // applies, and onExistingEntriesReady will rebuild widgets at the
        // current dimensions when it runs.
        if (scanJob?.isActive == true) return
        val savesDirectory = mc.levelSource.baseDir
        scanJob =
            scanScope.launch {
                val entries = scanExistingCaptures(savesDirectory)
                mc.execute { onExistingEntriesReady(entries) }
            }
    }

    // Render-thread tail of the async scan. The screen may have been replaced
    // between scan start and this callback (the user closed the download screen while the
    // walk was in progress), in which case removed() already nulled the cache
    // and we drop the entries to keep their FaviconTextures from leaking onto
    // a stale screen instance.
    private fun onExistingEntriesReady(entries: List<ExistingWorldEntry>) {
        if (mc.screen !== this) {
            entries.forEach(ExistingWorldEntry::close)
            return
        }
        existingEntries.forEach(ExistingWorldEntry::close)
        cachedExistingEntries = entries
        existingEntries = entries
        buildExistingListWidgets()
        seedWorldSizeScans()
        updateExistingListMembership()
    }

    private fun buildExistingListWidgets() {
        disclosureWidget = null
        existingListWidget = null
        if (existingEntries.isEmpty()) return

        val listWidth = listWidth()
        val disclosureX = (width - listWidth) / 2
        val disclosureY = disclosureRowY()
        val disclosureWidth = (listWidth - openSavesFolderLink.width - 4).coerceAtLeast(80)
        disclosureWidget =
            DisclosureClickableWidget(
                disclosureX,
                disclosureY,
                disclosureWidth,
                14,
                Component.translatable("wdl.gui.download.existing.disclosure", existingEntries.size),
                existingEntries.size,
            )

        val listTopY = disclosureY + 18
        // Let the list grow to the bottom of the screen (with a small margin)
        // so on tall windows / large resolutions more rows are visible
        // without scrolling.
        val maxListHeight = (height - listTopY - LIST_BOTTOM_MARGIN).coerceAtLeast(2 * ROW_HEIGHT + 8)
        val listHeight = (existingEntries.size * ROW_HEIGHT + 8).coerceAtMost(maxListHeight)
        val listWidget = ExistingWorldListWidget(mc, listWidth, listHeight, listTopY, ROW_HEIGHT)
        listWidget.setX(disclosureX)
        existingEntries.forEach { listWidget.addExistingEntry(it) }
        existingListWidget = listWidget
    }

    private fun seedWorldSizeScans() {
        existingEntries.forEach { entry ->
            WorldSizeScanner.scan(entry.folderName) { bytes ->
                if (bytes > 0) entry.sizeBytes = bytes
            }
        }
    }

    private fun buttonRowY(): Int = worldNameTextEntryWidget.y + worldNameTextEntryWidget.height + 6

    // Submits a capture request. An active existing-world selection targets
    // that exact folder verbatim, so start skips the date suffix and length
    // cap; the merge-confirm popup still fires because the user has not yet
    // approved the overwrite. Otherwise a freshly-typed name starts a new
    // dated capture.
    internal fun submitDownload() {
        minecraft?.setScreen(null)
        if (CaptureController.isCapturing) {
            CaptureController.stop()
            return
        }
        val resume = selectedFolder
        if (resume != null) {
            CaptureController.start(resume, verbatim = true)
        } else {
            CaptureController.start(worldNameTextEntryWidget.value)
        }
    }

    private fun setupActionButtons() {
        downloadButton = buildButton("wdl.gui.download.button.start_download") { submitDownload() }
        cancelButton =
            buildButton("wdl.gui.download.button.cancel") {
                minecraft?.setScreen(null)
            }

        val gap = 8
        val totalWidth = BUTTON_WIDTH * 2 + gap
        val startX = (width - totalWidth) / 2
        val y = buttonRowY()
        downloadButton.setPosition(startX, y)
        cancelButton.setPosition(startX + BUTTON_WIDTH + gap, y)
        addRenderableWidget(downloadButton)
        addRenderableWidget(cancelButton)
    }

    // Re-reads available() each init(); a fetch that completes later surfaces
    // on the next screen open or window resize.
    private fun setupBanner() {
        bannerWidget = null
        if (!config.display.notifications.checkForUpdates) return
        if (UpdateCheck.bannerDismissedThisLaunch) return
        val availability = UpdateCheck.available() ?: return

        val listWidth = listWidth()
        val bannerX = (width - listWidth) / 2
        val bannerY = buttonRowY() + BUTTON_HEIGHT + BANNER_TOP_GAP
        val widget =
            UpdateBannerWidget(
                bannerX,
                bannerY,
                listWidth,
                UpdateBannerWidget.HEIGHT,
                current = Semver.forDisplay(availability.current),
                latest = Semver.forDisplay(availability.latest),
                closeFromParent = ::dismissBanner,
            )
        bannerWidget = widget
        addRenderableWidget(widget)
    }

    private fun dismissBanner() {
        bannerWidget?.let { removeWidget(it) }
        bannerWidget = null
    }

    private fun buildGridWidget() =
        GridLayout().apply {
            defaultCellSetting().padding(4, 4, 4, 4)
        }

    private fun buildButton(
        textKey: String,
        onClick: (Button) -> Unit,
    ) = Button.Builder(Component.translatable(textKey), onClick).width(BUTTON_WIDTH).build()

    private class DisclosureClickableWidget(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        message: Component,
        entryCount: Int,
    ) : AbstractWidget(x, y, width, height, message) {
        // The widget is rebuilt on every setupExistingList run, so an
        // existing-count snapshot at constructor matches the rendered count for the
        // widget's whole lifetime. The two display strings (expanded /
        // collapsed) bake in the resolved translation, so renderWidget skips
        // the per-frame Component.translatable + .string resolve.
        private val expandedDisplay: String =
            "▼ " + Component.translatable("wdl.gui.download.existing.disclosure", entryCount).string
        private val collapsedDisplay: String =
            "▶ " + Component.translatable("wdl.gui.download.existing.disclosure", entryCount).string

        override fun renderWidget(
            context: GuiGraphics,
            mouseX: Int,
            mouseY: Int,
            delta: Float,
        ) {
            context.drawString(
                mc.font,
                if (isExistingListExpanded) expandedDisplay else collapsedDisplay,
                x + 4,
                y + (height - 9) / 2,
                TEXT_COLOR_ARGB,
            )
        }

        override fun onClick(
            mouseX: Double,
            mouseY: Double,
        ) {
            isExistingListExpanded = !isExistingListExpanded
            updateExistingListMembership()
        }

        override fun updateWidgetNarration(builder: NarrationElementOutput) {
            defaultButtonNarrationText(builder)
        }
    }

    private class OpenSavesFolderLink(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ) : AbstractWidget(x, y, width, height, Component.translatable("wdl.gui.download.link.open_saves_folder")) {
        // Resolve once at constructor; the widget rebuilds on every DownloadScreen init so
        // a language reload between sessions naturally re-resolves.
        private val label: String =
            Component.translatable("wdl.gui.download.link.open_saves_folder").string

        override fun renderWidget(
            context: GuiGraphics,
            mouseX: Int,
            mouseY: Int,
            delta: Float,
        ) {
            val color = if (isHovered) HOVER_COLOR_ARGB else SUBTITLE_COLOR_ARGB
            context.drawString(mc.font, label, x + 4, y + (height - 9) / 2, color)
        }

        override fun onClick(
            mouseX: Double,
            mouseY: Double,
        ) {
            Util.getPlatform().openFile(mc.levelSource.baseDir.toFile())
        }

        override fun updateWidgetNarration(builder: NarrationElementOutput) {
            defaultButtonNarrationText(builder)
        }
    }

    internal class ExistingWorldListWidget(
        client: Minecraft,
        width: Int,
        height: Int,
        topY: Int,
        itemHeight: Int,
    ) : ObjectSelectionList<ExistingWorldEntry>(client, width, height, topY, itemHeight) {
        override fun getRowWidth(): Int = width - 14

        fun addExistingEntry(entry: ExistingWorldEntry): Int = addEntry(entry)
    }
}
