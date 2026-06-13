package world.thearchive.wdl.gui.config

import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.OptionsList
import net.minecraft.client.gui.components.tabs.Tab
import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.network.chat.Component
import world.thearchive.wdl.mc
import java.util.function.Consumer

// Single Tab implementation reused per category. OptionsList constructor reads
// parent.layout.getContentHeight() / getHeaderHeight() at construction;
// those values are stale until repositionElements arranges the tab area
// rectangle, but doLayout overwrites them via updateSizeAndPosition before the
// first render of this tab.
internal class ConfigTab(
    parent: ConfigScreen,
    private val title: Component,
    populate: (OptionsList) -> Unit,
) : Tab {
    private val list: OptionsList = OptionsList(mc, parent.width, parent).also(populate)

    override fun getTabTitle(): Component = title

    override fun visitChildren(consumer: Consumer<AbstractWidget>) {
        consumer.accept(list)
    }

    override fun doLayout(rectangle: ScreenRectangle) {
        list.updateSizeAndPosition(rectangle.width(), rectangle.height(), rectangle.top())
    }
}
