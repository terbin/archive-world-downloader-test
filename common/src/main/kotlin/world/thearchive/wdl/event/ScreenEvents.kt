@file:JvmName("ScreenEvents")

package world.thearchive.wdl.event

import net.minecraft.client.gui.layouts.GridLayout
import net.minecraft.client.gui.screens.Screen
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.gui.onPauseScreenInit
import world.thearchive.wdl.gui.onPauseScreenRemoved
import world.thearchive.wdl.storage.cache.DataInjectionHandler
import world.thearchive.wdl.storage.cache.SessionCache

fun onGameMenuScreenInitWidgets(adder: GridLayout.RowHelper) = onPauseScreenInit(adder)

fun onScreenRemoved(screen: Screen) {
    // Must run ahead of the isCapturing guard: onPauseScreenRemoved's
    // invariant requires firing even when isCapturing is false.
    onPauseScreenRemoved(screen)
    if (!CaptureController.isCapturing) return
    DataInjectionHandler.onScreenRemoved(screen)
    SessionCache.lastInteractedBlockEntity = null
    SessionCache.lastInteractedEntity = null
}
