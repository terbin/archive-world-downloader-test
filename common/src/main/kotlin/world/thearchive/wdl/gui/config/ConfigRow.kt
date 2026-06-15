package world.thearchive.wdl.gui.config

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.AbstractContainerWidget
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.StringWidget
import net.minecraft.client.gui.components.events.GuiEventListener
import net.minecraft.client.gui.narration.NarrationElementOutput

// One full-width settings row that lays out its own label and control instead
// of relying on OptionsList.Entry's fixed two-slot split. That split gives the
// label and control 150 px each at center-155 and center+5, which truncates
// any label wider than 150 px (every value face fits, so the control half is
// mostly empty). Hosting both widgets inside a single full-width Entry child
// lets the label take LABEL_WIDTH and the control CONTROL_WIDTH, reclaiming the
// wasted control space for the label.
//
// AbstractContainerWidget supplies the focus, drag, and child event forwarding;
// the scroll surface it inherits is inert here (the row is one item tall, and
// the parent list handles wheel scrolling itself without delegating to entries).
//
// Invariant: OptionsList.Entry.render reassigns this row's position every frame,
// so the children are repositioned from the row's own x/y on every move (see
// [setX] / [setY]). Positioning the children once at construction would leave
// hit-testing pointing at stale coordinates after the first scroll.
internal class ConfigRow(
    private val label: StringWidget,
    private val control: AbstractWidget,
) : AbstractContainerWidget(0, 0, ROW_TOTAL_WIDTH, ROW_HEIGHT, label.message) {
    private val rowChildren: List<GuiEventListener> = listOf(label, control)

    init {
        layoutChildren()
    }

    override fun setX(x: Int) {
        super.setX(x)
        layoutChildren()
    }

    override fun setY(y: Int) {
        super.setY(y)
        layoutChildren()
    }

    private fun layoutChildren() {
        label.setPosition(getX(), getY())
        control.setPosition(getX() + LABEL_WIDTH + COLUMN_GAP, getY())
    }

    override fun renderWidget(
        guiGraphics: GuiGraphics,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float,
    ) {
        label.render(guiGraphics, mouseX, mouseY, partialTick)
        control.render(guiGraphics, mouseX, mouseY, partialTick)
    }

    override fun children(): List<GuiEventListener> = rowChildren

    // The focusable control narrates its own label-and-value when focused and
    // the label widget is inert, so the row contributes no narration of its own.
    override fun updateWidgetNarration(narrationElementOutput: NarrationElementOutput) = Unit

    // No scrolling: the row is exactly one item tall. These satisfy the
    // AbstractScrollArea contract inherited through AbstractContainerWidget.
    override fun contentHeight(): Int = height

    override fun scrollRate(): Double = 0.0

    companion object {
        const val LABEL_WIDTH: Int = 200
        const val CONTROL_WIDTH: Int = 100
        const val COLUMN_GAP: Int = 10
        const val ROW_HEIGHT: Int = 20

        // Must equal OptionsList.getRowWidth() so the row spans the list row
        // exactly and the Entry centers it.
        const val ROW_TOTAL_WIDTH: Int = LABEL_WIDTH + COLUMN_GAP + CONTROL_WIDTH
    }
}
