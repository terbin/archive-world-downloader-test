package world.thearchive.wdl.gui.config

import net.minecraft.ChatFormatting
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.CycleButton
import net.minecraft.client.gui.components.OptionsList
import net.minecraft.client.gui.components.StringWidget
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.network.chat.Component
import world.thearchive.wdl.config.WdlConfig
import world.thearchive.wdl.mc
import world.thearchive.wdl.render.Palette
import kotlin.reflect.KMutableProperty0

// Owns widget-lifetime state: the staged-edit map, the EditBox flush list,
// the per-master gated-children registry, and the per-binding default
// snapshot. Holds the seven OptionsList extension row helpers as members so
// populate functions in ConfigContent.kt (which extend RowFactory) can reach
// them through their dispatch receiver.
//
// Every row uses the same shape: a vanilla StringWidget label on the left
// half of the row, a vanilla control widget on the right half, both sharing
// the same Tooltip. CycleButton-based controls keep displayOnlyValue() so
// their face renders just the value; the label widget carries the name.
// This matches the CreateWorldScreen pattern for typed input and the modern
// config-UI convention; vanilla MC Settings (Controls / Video / Sound) is
// the outlier with its embedded "Name: Value" face.
//
// Lifecycle contract:
//   - reset() before each init() rebuilds widget instances
//   - saveAll() flushes typed seed values and commits staged edits to live
//   - discardAll() drops every staged edit without touching live
//   - stageDefaults() stages every registered binding's default without committing
//   - isDirty() drives the dirty-ESC CompactConfirmScreen prompt on close
internal class RowFactory(
    val live: WdlConfig,
    val defaults: WdlConfig,
    val xaeroPresent: Boolean,
) {
    private val dirty = DirtyState()

    private val gatedGroups: MutableMap<KMutableProperty0<Boolean>, MutableList<AbstractWidget>> = mutableMapOf()

    private val defaultsToStage: MutableList<Pair<KMutableProperty0<*>, Any?>> = mutableListOf()

    fun isDirty(): Boolean = dirty.isNotEmpty()

    fun reset() {
        gatedGroups.clear()
        defaultsToStage.clear()
    }

    fun saveAll() {
        dirty.commitTo()
    }

    fun discardAll() {
        dirty.clearAll()
    }

    // Stages every registered default without committing, so Discard / ESC can
    // revert a reset like any other staged edit. Committing here would write the
    // defaults straight to live and make the reset impossible to discard.
    fun stageDefaults() {
        dirty.clearAll()
        for ((binding, default) in defaultsToStage) {
            @Suppress("UNCHECKED_CAST")
            stage(binding as KMutableProperty0<Any?>, default)
        }
    }

    private fun <T> trackDefault(
        binding: KMutableProperty0<T>,
        default: T,
    ) {
        defaultsToStage += binding to default
    }

    private fun <T : Any> effective(binding: KMutableProperty0<T>): T = dirty.getAs(binding) ?: binding.get()

    // Stages a value against its disk-resident counterpart: matching the
    // current binding clears the staged entry (so a no-op edit does not
    // dirty the screen), mismatching stores it for commitTo on Save.
    private fun <T> stage(
        binding: KMutableProperty0<T>,
        value: T,
    ) {
        if (value == binding.get()) {
            dirty.clear(binding)
        } else {
            dirty.set(binding, value)
        }
    }

    private fun registerGated(
        gatedBy: KMutableProperty0<Boolean>?,
        widget: AbstractWidget,
    ) {
        if (gatedBy == null) return
        gatedGroups.getOrPut(gatedBy) { mutableListOf() } += widget
        widget.active = effective(gatedBy)
    }

    private fun applyGating(
        master: KMutableProperty0<Boolean>,
        value: Boolean,
    ) {
        gatedGroups[master]?.forEach { it.active = value }
    }

    // The Entry positions the title at the row's standard label x, so a
    // section header reads as a left-aligned divider above its sub-group
    // without subclassing OptionsList for a full-width Entry.
    internal fun OptionsList.addSectionHeader(translationKey: String) {
        val title =
            Component
                .translatable(translationKey)
                .withStyle(ChatFormatting.BOLD)
                .withColor(Palette.AMBER)
        addSmall(StringWidget(0, 0, HALF_ROW_WIDTH, ROW_HEIGHT, title, mc.font).alignLeft(), null)
    }

    private inline fun <W : AbstractWidget> OptionsList.addLabeledControl(
        translationKey: String,
        gatedBy: KMutableProperty0<Boolean>?,
        constructControl: () -> W,
    ): W {
        val tooltip = Tooltip.create(Component.translatable("$translationKey.tooltip"))
        val label =
            StringWidget(0, 0, HALF_ROW_WIDTH, ROW_HEIGHT, Component.translatable(translationKey), mc.font)
                .alignLeft()
        label.tooltip = tooltip
        val control = constructControl()
        control.tooltip = tooltip
        addSmall(label, control)
        registerGated(gatedBy, control)
        return control
    }

    internal fun OptionsList.addToggleRow(
        translationKey: String,
        binding: KMutableProperty0<Boolean>,
        default: Boolean,
        gatedBy: KMutableProperty0<Boolean>? = null,
    ) {
        trackDefault(binding, default)
        addLabeledControl(translationKey, gatedBy) {
            CycleButton
                .onOffBuilder(effective(binding))
                .displayOnlyValue()
                .create(0, 0, HALF_ROW_WIDTH, ROW_HEIGHT, Component.translatable(translationKey)) { _, newValue ->
                    stage(binding, newValue)
                    applyGating(binding, newValue)
                }
        }
    }

    internal fun <E : Enum<E>> OptionsList.addEnumCycleRow(
        translationKey: String,
        binding: KMutableProperty0<E>,
        default: E,
        values: List<E>,
        stringifier: (E) -> Component,
        gatedBy: KMutableProperty0<Boolean>? = null,
    ) {
        trackDefault(binding, default)
        addLabeledControl(translationKey, gatedBy) {
            CycleButton
                .builder<E>(stringifier)
                .withValues(values)
                .withInitialValue(effective(binding))
                .displayOnlyValue()
                .create(0, 0, HALF_ROW_WIDTH, ROW_HEIGHT, Component.translatable(translationKey)) { _, newValue ->
                    stage(binding, newValue)
                }
        }
    }

    internal fun OptionsList.addIntSliderRow(
        translationKey: String,
        binding: KMutableProperty0<Int>,
        default: Int,
        min: Int,
        max: Int,
        valueFormat: (Int) -> Component,
        gatedBy: KMutableProperty0<Boolean>? = null,
    ) {
        trackDefault(binding, default)
        addLabeledControl(translationKey, gatedBy) {
            IntSlider(
                x = 0,
                y = 0,
                width = HALF_ROW_WIDTH,
                height = ROW_HEIGHT,
                min = min,
                max = max,
                initial = effective(binding),
                format = valueFormat,
            ) { newValue -> stage(binding, newValue) }
        }
    }

    internal fun OptionsList.addLongFieldRow(
        translationKey: String,
        binding: KMutableProperty0<Long>,
        default: Long,
        gatedBy: KMutableProperty0<Boolean>? = null,
    ) {
        trackDefault(binding, default)
        addLabeledControl(translationKey, gatedBy) {
            SeedLongInput(initial = effective(binding), width = HALF_ROW_WIDTH) { newValue ->
                stage(binding, newValue)
            }
        }
    }

    // captureBarColor is a translucent-black HUD panel tint; the user only
    // controls the high alpha byte as a 0..100 % opacity. The low 24 bits
    // stay at 0x000000. The slider stages the recomputed ARGB Int back into
    // the binding on every step.
    internal fun OptionsList.addCaptureBarOpacityRow(
        translationKey: String,
        binding: KMutableProperty0<Int>,
        default: Int,
        gatedBy: KMutableProperty0<Boolean>? = null,
    ) {
        trackDefault(binding, default)
        val initialOpacity = ((effective(binding) ushr 24) and 0xFF) * 100 / 255
        addLabeledControl(translationKey, gatedBy) {
            IntSlider(
                x = 0,
                y = 0,
                width = HALF_ROW_WIDTH,
                height = ROW_HEIGHT,
                min = 0,
                max = 100,
                initial = initialOpacity,
                format = { value -> Component.translatable("$translationKey.value", value) },
            ) { newOpacity -> stage(binding, (newOpacity * 255 / 100) shl 24) }
        }
    }

    companion object {
        // OptionsList.Entry renders children at center-155 with stride 160.
        // Every row uses a label widget at center-155 and a control widget at
        // center+5; both are 150 wide so a 10 px center gap separates them.
        const val HALF_ROW_WIDTH: Int = 150
        const val ROW_HEIGHT: Int = 20
    }
}
