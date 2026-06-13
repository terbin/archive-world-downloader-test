@file:JvmName("RenderEvents")

package world.thearchive.wdl.event

import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.renderer.MultiBufferSource
import world.thearchive.wdl.render.renderOutlines

fun onDebugRenderStart(
    matrices: PoseStack,
    vertexConsumers: MultiBufferSource.BufferSource,
    cameraX: Double,
    cameraY: Double,
    cameraZ: Double,
) = renderOutlines(matrices, vertexConsumers, cameraX, cameraY, cameraZ)
