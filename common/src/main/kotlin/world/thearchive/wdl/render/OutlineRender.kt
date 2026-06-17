package world.thearchive.wdl.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.shapes.VoxelShape
import org.joml.Matrix4f
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.config
import world.thearchive.wdl.log
import world.thearchive.wdl.mc
import world.thearchive.wdl.storage.cache.SessionCache
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlin.time.TimeSource.Monotonic.ValueTimeMark

internal fun renderOutlines(
    matrices: PoseStack,
    vertexConsumers: MultiBufferSource.BufferSource,
    cameraX: Double,
    cameraY: Double,
    cameraZ: Double,
) {
    if (!CaptureController.isCapturing || !config.display.overlays.renderNotYetCachedContainers) return

    val hookStart: ValueTimeMark? = if (config.debug.logOutlineCullCounters) TimeSource.Monotonic.markNow() else null

    val vertexConsumer = vertexConsumers.getBuffer(RenderType.lines())
    // cullingFrustum is null only before the first applyFrustum runs in
    // this LevelRenderer instance, which is reached well before this hook
    // fires inside the same frame. Treat the null window defensively
    // anyway; missing one frame of outline is invisible.
    val frustum = mc.levelRenderer.cullingFrustum ?: return

    // The frustum's enclosing world AABB drives the section range walked
    // by every index below. getFrustumPoints allocates 8 Vector4f corners
    // plus one Matrix4f per call; accepted at 60 Hz (~600 allocs/sec).
    // The Frustum constructor takes a rotation-only view matrix and
    // setPosition is called separately with the camera world pos, so
    // inverting positionProjectionMatrix returns camera-relative
    // coords. Lift into world space by adding cameraX/Y/Z so the
    // section-coordinate derivation below picks the buckets near the player
    // instead of around world origin.
    val points = frustum.frustumPoints
    var minX = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    var minZ = Double.POSITIVE_INFINITY
    var maxZ = Double.NEGATIVE_INFINITY
    for (i in points.indices) {
        val p = points[i]
        val px = p.x().toDouble() + cameraX
        val py = p.y().toDouble() + cameraY
        val pz = p.z().toDouble() + cameraZ
        minX = min(minX, px)
        maxX = max(maxX, px)
        minY = min(minY, py)
        maxY = max(maxY, py)
        minZ = min(minZ, pz)
        maxZ = max(maxZ, pz)
    }
    // Clamp the frustum AABB to a camera-centered cube of radius
    // containerOutlineDistance before deriving the section range. The
    // frustum's far plane scales with the user's render distance, so at
    // 32-chunk RD an unclamped enclosing AABB enumerates >1M section
    // keys per index per frame even though only a handful of buckets
    // are inside the configured cull radius.
    val overlays = config.display.overlays
    // Clamp the configured cull radius by the client's render distance:
    // beyond rendered chunks there is no terrain in the depth buffer to
    // occlude RenderType.lines(), so the rim would paint over empty
    // space and read as X-ray. The server may enforce a tighter chunk
    // radius than Options.renderDistance, but chunks past that radius
    // never load and contribute no entries to the indices walked below,
    // so the client value is the correct ceiling. The method-call
    // syntax is required: Mojang uses record-style accessors, so
    // Kotlin won't promote renderDistance() to a property.
    val renderDistanceBlocks = mc.options.renderDistance().get() * 16.0
    val distance = min(overlays.containerOutlineDistance.toDouble(), renderDistanceBlocks)
    val sectionX0 = SectionPos.blockToSectionCoord(maxOf(minX, cameraX - distance))
    val sectionX1 = SectionPos.blockToSectionCoord(minOf(maxX, cameraX + distance))
    val sectionY0 = SectionPos.blockToSectionCoord(maxOf(minY, cameraY - distance))
    val sectionY1 = SectionPos.blockToSectionCoord(minOf(maxY, cameraY + distance))
    val sectionZ0 = SectionPos.blockToSectionCoord(maxOf(minZ, cameraZ - distance))
    val sectionZ1 = SectionPos.blockToSectionCoord(minOf(maxZ, cameraZ + distance))

    SessionCache.refreshRenderIndices()
    // MarkerColor.rgb is a packed 0xRRGGBB int with no alpha byte, so emitFace
    // unpacks r/g/b at use time and draws opaque. One unscanned and one recovered
    // hue cover both the block-entity containers and the container vehicles
    // (chest boats, chest minecarts) in the entity index.
    val unscannedColor = overlays.unscannedContainerColor.rgb
    val recoveredColor = overlays.recoveredContentsContainerColor.rgb
    // The unscanned indices shrink as the drain processes them, so without
    // this gate the unscanned rims would fade incrementally and read as a
    // live to-do list the user can no longer act on. The recovered rims
    // stay un-gated: they mark cached contents whose host block has not
    // been re-touched, which the drain does not retire on its own, so
    // gating them in symmetry would hide a still-live signal.
    val drainStarted = CaptureController.isStopping
    val pose = matrices.last()
    val positionMatrix = pose.pose()
    // Shared scratch the traversal fills; OutlineCullDiagnostics reads it back at
    // the tail when logging is enabled.
    val statistics = OutlineCullDiagnostics.beginFrame()

    // One shared volume traversal feeds all four outline indices. The frustum
    // AABB allocation lives inside forEachVisibleSection and fires once
    // per surviving section instead of once per index per section.
    forEachVisibleSection(
        sectionX0,
        sectionY0,
        sectionZ0,
        sectionX1,
        sectionY1,
        sectionZ1,
        cameraX,
        cameraY,
        cameraZ,
        distance,
        frustum,
        statistics,
    ) { key ->
        if (!drainStarted) {
            SessionCache.unscannedBlockEntitiesIndex.forEachInBucket(key, statistics) { blockPos ->
                emitBlockEntityFootprint(
                    blockPos,
                    cameraX,
                    cameraY,
                    cameraZ,
                    positionMatrix,
                    pose,
                    vertexConsumer,
                    recovered = false,
                    unscannedColor,
                    recoveredColor,
                )
            }
        }
        SessionCache.recoveredBlockEntitiesIndex.forEachInBucket(key, statistics) { blockPos ->
            emitBlockEntityFootprint(
                blockPos,
                cameraX,
                cameraY,
                cameraZ,
                positionMatrix,
                pose,
                vertexConsumer,
                recovered = true,
                unscannedColor,
                recoveredColor,
            )
        }
        if (!drainStarted) {
            SessionCache.unscannedEntitiesIndex.forEachInBucket(key, statistics) { ec ->
                emitFootprint(ec.entity.boundingBox, cameraX, cameraY, cameraZ, positionMatrix, pose, vertexConsumer, unscannedColor)
            }
        }
        SessionCache.loadedEntitiesIndex.forEachInBucket(key, statistics) { e ->
            emitFootprint(e.boundingBox, cameraX, cameraY, cameraZ, positionMatrix, pose, vertexConsumer, recoveredColor)
        }
    }

    if (config.debug.logOutlineCullCounters) OutlineCullDiagnostics.accumulateAndMaybeLog(hookStart)
}

// Throttled diagnostic for the outline cull path, gated on
// config.debug.logOutlineCullCounters. One log row per second: the accumulators
// average per-frame hook duration and entry counts across the window so each row
// represents the last second rather than a single sample.
private object OutlineCullDiagnostics {
    private var lastLog: Instant? = null
    private var accumulatedDuration: Duration = Duration.ZERO
    private var frameCount = 0
    private var accumulatedKeys = 0L
    private var accumulatedBuckets = 0L
    private var accumulatedEntries = 0L

    // Per-frame scratch reused across renderOutlines calls so the cull path does
    // not allocate a statistics object per frame. Reset by beginFrame, filled
    // during the traversal, read back by accumulateAndMaybeLog.
    private val statistics = OutlineCullStatistics()

    fun beginFrame(): OutlineCullStatistics =
        statistics.also {
            it.sectionKeys = 0
            it.bucketsVisited = 0
            it.entries = 0
        }

    fun accumulateAndMaybeLog(hookStart: ValueTimeMark?) {
        if (hookStart != null) {
            accumulatedDuration += hookStart.elapsedNow()
        }
        frameCount++
        accumulatedKeys += statistics.sectionKeys.toLong()
        accumulatedBuckets += statistics.bucketsVisited.toLong()
        accumulatedEntries += statistics.entries.toLong()
        val now = Clock.System.now()
        val last = lastLog
        if (last != null && (now - last) < 1.seconds) return
        lastLog = now
        val frames = frameCount.coerceAtLeast(1)
        val averageKeys = accumulatedKeys / frames
        val averageBuckets = accumulatedBuckets / frames
        val averageEntries = accumulatedEntries / frames
        val averageHookUs = accumulatedDuration.inWholeMicroseconds / frames
        val refreshUs = SessionCache.lastRefreshDuration.inWholeMicroseconds
        log.info(
            "outline cull: frames=$frames" +
                " | keys=$averageKeys buckets=$averageBuckets entries=$averageEntries" +
                " | hook=${averageHookUs}us refresh=${refreshUs}us" +
                " | sizes: unscannedBlockEntities=${SessionCache.unscannedBlockEntitiesIndex.totalEntries()}" +
                " recoveredBlockEntities=${SessionCache.recoveredBlockEntitiesIndex.totalEntries()}" +
                " loadedEntityUuids=${SessionCache.loadedEntityUuids.size}" +
                " unscannedEntities=${SessionCache.unscannedEntitiesIndex.totalEntries()}",
        )
        accumulatedDuration = Duration.ZERO
        frameCount = 0
        accumulatedKeys = 0L
        accumulatedBuckets = 0L
        accumulatedEntries = 0L
    }
}

// How far the rim stands off the container surface so it does not z-fight. A
// block-entity rim lifts by this much along the face normal only and tracks the
// block cell in-plane (not the inflated shape), so neighboring containers share a
// rim edge instead of drawing two lines a hair apart (a shulker wall). A vehicle
// box, sitting alone in open space, inflates on every axis. Empirical, tuned by eye.
private const val RIM_INFLATE = 0.02

// Static array, not Direction.values()/entries: the per-container face walk runs
// every frame, and a values() clone or a List iterator would allocate in that loop.
private val allFaces = arrayOf(Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST)

// Reused across face probes so walking the neighbors does not allocate a
// BlockPos per face per container per frame. Safe to share: the outline path is
// single-threaded and each neighbor state is read before the next overwrite.
private val neighborProbe = BlockPos.MutableBlockPos()

private fun shapeMin(
    shape: VoxelShape,
    axis: Direction.Axis,
): Double = if (shape.isEmpty) 0.0 else shape.min(axis)

private fun shapeMax(
    shape: VoxelShape,
    axis: Direction.Axis,
): Double = if (shape.isEmpty) 1.0 else shape.max(axis)

// True when the neighbor along this face leaves the container visible. A neighbor seals
// the face only when it is a full collision cube (stone, dirt, another shulker or
// barrel), so flush containers still read as one block. Everything else leaves the face
// clear: open air, the partner half of a double chest, and every partial block that
// does not actually hide the container (signs, banners, walls, fences, anvils, slabs).
// This is a collision test, not an occlusion test, and the distinction is load bearing:
// a shulker box reports a full collision cube so a flush shulker correctly seals,
// whereas its occlusion shape is empty and would lie that the face is see-through. Item
// frames and glow item frames are entities, not blocks, so they never reach this test.
private fun isNeighborClear(
    cell: BlockPos,
    partner: BlockPos?,
    face: Direction,
    level: BlockGetter,
): Boolean {
    neighborProbe.setWithOffset(cell, face)
    if (partner != null && neighborProbe.x == partner.x && neighborProbe.y == partner.y && neighborProbe.z == partner.z) {
        return true
    }
    return !level.getBlockState(neighborProbe).isCollisionShapeFullBlock(level, neighborProbe)
}

// A face of the container is open when every cell that borders it is clear (not a full
// collision cube; see isNeighborClear). For a double chest both halves are tested, so a
// face touching a full block (a packed neighbor, a sealing block) stays closed and the
// outline reads as one container.
private fun isFaceOpen(
    first: BlockPos,
    second: BlockPos?,
    face: Direction,
    level: BlockGetter,
): Boolean {
    if (!isNeighborClear(first, second, face, level)) return false
    if (second != null && !isNeighborClear(second, first, face, level)) return false
    return true
}

// A double chest is one rim spanning both halves, drawn by exactly one half (the
// owner) so it is never double painted. Do NOT draw a separate rim per half: that
// double-paints whenever both halves are present, the common case.
// The owner is the recovered half when only one half recovered (so the rim stays
// reachable during the stop-drain phase, which walks only the recovered index);
// otherwise the LEFT half. The color reflects EITHER half being recovered: a single
// item lands in only one half (vanilla orders the RIGHT half as menu slots 0..26),
// so on resume only that half recovers, and coloring from the driving half alone
// would paint a recovered double chest red when its content sits in the partner half.
// Edge: if a half's partner chunk is absent, a lone survivor owns the rim only when
// itself recovered, so an unscanned one draws nothing. Accepted; do not add a
// per-half rim for it.
private fun emitBlockEntityFootprint(
    blockPos: BlockPos,
    cameraX: Double,
    cameraY: Double,
    cameraZ: Double,
    positionMatrix: Matrix4f,
    pose: PoseStack.Pose,
    vertexConsumer: VertexConsumer,
    recovered: Boolean,
    unscannedColor: Int,
    recoveredColor: Int,
) {
    val level = mc.level ?: return
    val state = level.getBlockState(blockPos)
    var partnerPos: BlockPos? = null
    var pairRecovered = recovered
    if (state.block is ChestBlock) {
        val chestType = state.getValue(ChestBlock.TYPE)
        if (chestType != ChestType.SINGLE) {
            partnerPos = blockPos.relative(ChestBlock.getConnectedDirection(state))
            val partnerRecovered = SessionCache.recoveredBlockEntitiesIndex.hasPosition(partnerPos)
            val isOwner =
                when {
                    recovered && !partnerRecovered -> true
                    partnerRecovered && !recovered -> false
                    else -> chestType == ChestType.LEFT
                }
            if (!isOwner) return
            pairRecovered = recovered || partnerRecovered
        }
    }
    val rgb = if (pairRecovered) recoveredColor else unscannedColor

    val shape = state.getShape(level, blockPos)
    var minWorldX = blockPos.x + shapeMin(shape, Direction.Axis.X)
    var minWorldY = blockPos.y + shapeMin(shape, Direction.Axis.Y)
    var minWorldZ = blockPos.z + shapeMin(shape, Direction.Axis.Z)
    var maxWorldX = blockPos.x + shapeMax(shape, Direction.Axis.X)
    var maxWorldY = blockPos.y + shapeMax(shape, Direction.Axis.Y)
    var maxWorldZ = blockPos.z + shapeMax(shape, Direction.Axis.Z)
    if (partnerPos != null) {
        val partnerShape = level.getBlockState(partnerPos).getShape(level, partnerPos)
        minWorldX = min(minWorldX, partnerPos.x + shapeMin(partnerShape, Direction.Axis.X))
        minWorldY = min(minWorldY, partnerPos.y + shapeMin(partnerShape, Direction.Axis.Y))
        minWorldZ = min(minWorldZ, partnerPos.z + shapeMin(partnerShape, Direction.Axis.Z))
        maxWorldX = max(maxWorldX, partnerPos.x + shapeMax(partnerShape, Direction.Axis.X))
        maxWorldY = max(maxWorldY, partnerPos.y + shapeMax(partnerShape, Direction.Axis.Y))
        maxWorldZ = max(maxWorldZ, partnerPos.z + shapeMax(partnerShape, Direction.Axis.Z))
    }

    // In-plane the rim tracks the block cell (one unit per block; a double chest
    // spans two), not the inflated shape. Adjacent containers then share a rim edge
    // instead of drawing two lines a hair apart, so a shulker wall reads as a clean
    // grid. The cell also runs a touch wider than a chest's 14px shape, which keeps
    // the outline a little bigger than the model.
    val partnerX = partnerPos?.x ?: blockPos.x
    val partnerY = partnerPos?.y ?: blockPos.y
    val partnerZ = partnerPos?.z ?: blockPos.z
    val cellMinX = (min(blockPos.x, partnerX) - cameraX).toFloat()
    val cellMinY = (min(blockPos.y, partnerY) - cameraY).toFloat()
    val cellMinZ = (min(blockPos.z, partnerZ) - cameraZ).toFloat()
    val cellMaxX = (max(blockPos.x, partnerX) + 1 - cameraX).toFloat()
    val cellMaxY = (max(blockPos.y, partnerY) + 1 - cameraY).toFloat()
    val cellMaxZ = (max(blockPos.z, partnerZ) + 1 - cameraZ).toFloat()

    // A chest lid sits below the block top, so the top reads in the gap even with a
    // block directly above (a chest tower); keep the top rim for it. A full cube
    // (shulker, barrel) shows its top only when the space above is open. Prefer one
    // horizontal rim: the top when it is drawable, else the bottom when that is open
    // (a ceiling-hung shulker reads from below). Only when both the top and the bottom
    // are sealed do we fall back to the open side faces, the case where the container
    // can only be seen edge-on (a tower or a wall).
    val isRecessedTop = !shape.isEmpty && shape.max(Direction.Axis.Y) < 1.0
    val isTopDrawable = isRecessedTop || isFaceOpen(blockPos, partnerPos, Direction.UP, level)
    val isBottomDrawable = !isTopDrawable && isFaceOpen(blockPos, partnerPos, Direction.DOWN, level)
    // The else branch excludes UP and DOWN on purpose: reaching it means both were
    // already found sealed, so re-probing them would only repeat a neighbor lookup.
    for (face in allFaces) {
        val draw =
            when {
                isTopDrawable -> face == Direction.UP
                isBottomDrawable -> face == Direction.DOWN
                else -> face != Direction.UP && face != Direction.DOWN && isFaceOpen(blockPos, partnerPos, face, level)
            }
        if (!draw) continue
        val plane =
            when (face.axis) {
                Direction.Axis.X -> (if (face.stepX > 0) maxWorldX + RIM_INFLATE else minWorldX - RIM_INFLATE) - cameraX
                Direction.Axis.Y -> (if (face.stepY > 0) maxWorldY + RIM_INFLATE else minWorldY - RIM_INFLATE) - cameraY
                Direction.Axis.Z -> (if (face.stepZ > 0) maxWorldZ + RIM_INFLATE else minWorldZ - RIM_INFLATE) - cameraZ
            }.toFloat()
        emitFace(cellMinX, cellMinY, cellMinZ, cellMaxX, cellMaxY, cellMaxZ, face, plane, positionMatrix, pose, vertexConsumer, rgb)
    }
}

// Vehicle outline: a single rim on the top of the entity's current AABB, a touch
// inflated. Chest boats and minecarts are not 1 m wide, so the rim matches the
// live box and tracks the moving entity because the box is recomputed each frame.
// One rim, not a cage: vehicles sit in open space, so the top is reliably visible
// and a full box would clutter without adding information.
private fun emitFootprint(
    box: AABB,
    cameraX: Double,
    cameraY: Double,
    cameraZ: Double,
    positionMatrix: Matrix4f,
    pose: PoseStack.Pose,
    vertexConsumer: VertexConsumer,
    rgb: Int,
) {
    val minX = (box.minX - RIM_INFLATE - cameraX).toFloat()
    val minY = (box.minY - RIM_INFLATE - cameraY).toFloat()
    val minZ = (box.minZ - RIM_INFLATE - cameraZ).toFloat()
    val maxX = (box.maxX + RIM_INFLATE - cameraX).toFloat()
    val maxY = (box.maxY + RIM_INFLATE - cameraY).toFloat()
    val maxZ = (box.maxZ + RIM_INFLATE - cameraZ).toFloat()
    emitFace(minX, minY, minZ, maxX, maxY, maxZ, Direction.UP, maxY, positionMatrix, pose, vertexConsumer, rgb)
}

// Four edges of one face: minX..maxZ give the in-plane rectangle and plane is the
// face's position along its normal axis. Each edge's per-vertex normal must point
// ALONG that edge, because RenderType.lines derives the line's screen direction
// from Position + Normal and thickens perpendicular to it (rendertype_lines.vsh);
// the face outward normal there collapses the line width. Mirrors
// ShapeRenderer.renderShape, which uses the normalized edge delta as the normal.
private fun emitFace(
    minX: Float,
    minY: Float,
    minZ: Float,
    maxX: Float,
    maxY: Float,
    maxZ: Float,
    face: Direction,
    plane: Float,
    positionMatrix: Matrix4f,
    pose: PoseStack.Pose,
    vertexConsumer: VertexConsumer,
    rgb: Int,
) {
    val r = ((rgb ushr 16) and 0xFF) / 255.0f
    val g = ((rgb ushr 8) and 0xFF) / 255.0f
    val b = (rgb and 0xFF) / 255.0f

    fun edge(
        fromX: Float,
        fromY: Float,
        fromZ: Float,
        toX: Float,
        toY: Float,
        toZ: Float,
    ) {
        val directionX = toX - fromX
        val directionY = toY - fromY
        val directionZ = toZ - fromZ
        val inverseLength = 1.0f / sqrt(directionX * directionX + directionY * directionY + directionZ * directionZ)
        val normalX = directionX * inverseLength
        val normalY = directionY * inverseLength
        val normalZ = directionZ * inverseLength
        vertexConsumer.addVertex(positionMatrix, fromX, fromY, fromZ).setColor(r, g, b, 1.0f).setNormal(pose, normalX, normalY, normalZ)
        vertexConsumer.addVertex(positionMatrix, toX, toY, toZ).setColor(r, g, b, 1.0f).setNormal(pose, normalX, normalY, normalZ)
    }

    when (face.axis) {
        Direction.Axis.Y -> {
            edge(minX, plane, minZ, maxX, plane, minZ)
            edge(maxX, plane, minZ, maxX, plane, maxZ)
            edge(maxX, plane, maxZ, minX, plane, maxZ)
            edge(minX, plane, maxZ, minX, plane, minZ)
        }

        Direction.Axis.Z -> {
            edge(minX, minY, plane, maxX, minY, plane)
            edge(maxX, minY, plane, maxX, maxY, plane)
            edge(maxX, maxY, plane, minX, maxY, plane)
            edge(minX, maxY, plane, minX, minY, plane)
        }

        Direction.Axis.X -> {
            edge(plane, minY, minZ, plane, maxY, minZ)
            edge(plane, maxY, minZ, plane, maxY, maxZ)
            edge(plane, maxY, maxZ, plane, minY, maxZ)
            edge(plane, minY, maxZ, plane, minY, minZ)
        }
    }
}
