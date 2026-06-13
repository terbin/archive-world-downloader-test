package world.thearchive.wdl.gui.config

import it.unimi.dsi.fastutil.booleans.BooleanConsumer
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.tabs.TabManager
import net.minecraft.client.gui.components.tabs.TabNavigationBar
import net.minecraft.client.gui.layouts.LinearLayout
import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.options.OptionsSubScreen
import net.minecraft.network.chat.Component
import world.thearchive.wdl.LoaderInfo
import world.thearchive.wdl.config.WdlConfigStore
import world.thearchive.wdl.gui.CompactConfirmScreen
import world.thearchive.wdl.log
import world.thearchive.wdl.mc

// Interior type per the brand-prefix rule (parallel to DownloadScreen); user-
// visible context is the loader API ConfigScreenFactory /
// IConfigScreenFactory, not the simple class name. The path / code surface
// reads "config" end-to-end; user-facing values (screen title, button labels,
// tooltip text) stay "Settings".
//
// OptionsSubScreen base, NOT Screen: each tab holds an OptionsList whose constructor
// reads parent.layout heights off the OptionsSubScreen surface;
// CreateWorldScreen extends Screen directly because it uses GridLayoutTab
// (no OptionsList). We keep the vanilla settings-row look plus scroll, but
// override init() entirely so the base's single-list flow does not fire.
//
// Widget-construction state and the seven row helpers live on RowFactory;
// this screen orchestrates lifecycle, tabs, and the footer Save / Discard
// pair, dispatching populate callbacks against the shared rowFactory.
class ConfigScreen(
    lastScreen: Screen?,
) : OptionsSubScreen(
        lastScreen,
        mc.options,
        Component.translatable("wdl.config.title"),
    ) {
    private val rowFactory =
        RowFactory(
            live = WdlConfigStore.instance(),
            defaults = WdlConfigStore.defaults(),
            xaeroPresent = LoaderInfo.isModLoaded("xaeroplus"),
        )

    private val tabManager: TabManager =
        TabManager(
            { widget -> addRenderableWidget(widget) },
            { widget -> removeWidget(widget) },
        )
    private var tabNavigationBar: TabNavigationBar? = null

    // No super.init(); the base would build this.list as a single OptionsList plus a 200-wide Done footer, both replaced below.
    override fun init() {
        rowFactory.reset()

        val displayTab =
            ConfigTab(this, Component.translatable("wdl.config.tab.display"), rowFactory::populateDisplayTab)
        val worldTab =
            ConfigTab(this, Component.translatable("wdl.config.tab.world"), rowFactory::populateWorldTab)
        val downloadTab =
            ConfigTab(this, Component.translatable("wdl.config.tab.download"), rowFactory::populateDownloadTab)
        val debugTab =
            ConfigTab(this, Component.translatable("wdl.config.tab.debug"), rowFactory::populateDebugTab)

        val bar =
            TabNavigationBar
                .builder(tabManager, width)
                .addTabs(displayTab, worldTab, downloadTab, debugTab)
                .build()
        tabNavigationBar = bar
        addRenderableWidget(bar)

        val footerRow = LinearLayout.horizontal().spacing(FOOTER_BUTTON_GAP)
        footerRow.addChild(
            Button
                .builder(Component.translatable("wdl.config.button.save_and_done")) { saveAndClose() }
                .width(FOOTER_BUTTON_WIDTH)
                .build(),
        )
        footerRow.addChild(
            Button
                .builder(Component.translatable("wdl.config.button.reset_to_defaults")) { promptResetToDefaults() }
                .width(FOOTER_BUTTON_WIDTH)
                .build(),
        )
        footerRow.addChild(
            Button
                .builder(Component.translatable("wdl.config.button.discard")) { promptDiscardAndClose() }
                .width(FOOTER_BUTTON_WIDTH)
                .build(),
        )
        layout.addToFooter(footerRow)

        layout.visitWidgets { widget -> addRenderableWidget(widget) }
        bar.selectTab(0, false)
        repositionElements()
    }

    // Abstract on OptionsSubScreen, but our init() never invokes the base
    // call site; each tab populates its own OptionsList directly.
    override fun addOptions() = Unit

    override fun repositionElements() {
        val bar = tabNavigationBar ?: return
        bar.setWidth(width)
        bar.arrangeElements()
        val headerBottom = bar.rectangle.bottom()
        val tabArea = ScreenRectangle(0, headerBottom, width, height - layout.footerHeight - headerBottom)
        tabManager.setTabArea(tabArea)
        layout.headerHeight = headerBottom
        layout.arrangeElements()
    }

    // Intentionally no super: the base calls Minecraft.options.save() on
    // close, which is irrelevant for a screen that never edits mc.options.
    override fun removed() = Unit

    override fun onClose() {
        if (!rowFactory.isDirty()) {
            mc.setScreen(lastScreen)
            return
        }
        // Discard is intentionally absent here: ESC routes to the no button, so
        // making it Keep editing (never Discard) means the leave prompt can never
        // lose changes. The footer Discard button owns discarding, with its own
        // confirm.
        val callback =
            BooleanConsumer { save ->
                if (save) {
                    saveAndClose()
                } else {
                    mc.setScreen(this)
                }
            }
        mc.setScreen(
            CompactConfirmScreen(
                callback,
                Component.translatable("wdl.config.confirm.title"),
                Component.translatable("wdl.config.confirm.unsaved_body"),
                Component.translatable("wdl.config.confirm.save"),
                Component.translatable("wdl.config.confirm.keep_editing"),
            ),
        )
    }

    private fun saveAndClose() {
        try {
            rowFactory.saveAll()
            WdlConfigStore.save()
        } catch (e: Exception) {
            log.error("Config screen: WdlConfigStore.save() failed", e)
        }
        mc.setScreen(lastScreen)
    }

    private fun discardAndClose() {
        rowFactory.discardAll()
        mc.setScreen(lastScreen)
    }

    private fun promptDiscardAndClose() {
        if (!rowFactory.isDirty()) {
            discardAndClose()
            return
        }
        val callback =
            BooleanConsumer { discard ->
                if (discard) {
                    discardAndClose()
                } else {
                    mc.setScreen(this)
                }
            }
        mc.setScreen(
            CompactConfirmScreen(
                callback,
                Component.translatable("wdl.config.confirm.discard_title"),
                Component.translatable("wdl.config.confirm.body"),
                Component.translatable("wdl.config.confirm.discard"),
                Component.translatable("wdl.config.confirm.keep_editing"),
            ),
        )
    }

    private fun promptResetToDefaults() {
        val callback =
            BooleanConsumer { confirmed ->
                if (confirmed) {
                    resetToDefaults()
                }
                mc.setScreen(this)
            }
        mc.setScreen(
            CompactConfirmScreen(
                callback,
                Component.translatable("wdl.config.confirm.reset.title"),
                Component.translatable("wdl.config.confirm.reset.body"),
                Component.translatable("wdl.config.confirm.reset.confirm"),
                Component.translatable("wdl.config.confirm.reset.cancel"),
            ),
        )
    }

    private fun resetToDefaults() {
        rowFactory.stageDefaults()
        // Refresh through rebuildWidgets(), not mc.setScreen(this): re-showing an
        // already-initialized screen runs only repositionElements(), so each
        // control keeps the stale value it cached at construction via
        // effective(binding) and the staged defaults never reach the controls.
        rebuildWidgets()
    }

    companion object {
        // Three buttons (Save & Done, Reset to Defaults, Discard) at 110 wide
        // plus two 8 px gaps total 346, which fits the narrowest standard MC
        // internal screen width (320). The "Reset to Defaults" label is the
        // wide-text constraint: about 90 px in the vanilla font, leaves a
        // few px of padding inside the button.
        const val FOOTER_BUTTON_WIDTH: Int = 110
        const val FOOTER_BUTTON_GAP: Int = 8
    }
}
