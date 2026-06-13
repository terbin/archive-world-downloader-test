package world.thearchive.wdl.render

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.world.phys.AABB

// Section-bucketed phone book over BlockPos-anchored entries. Mirrors a single
// SessionCache collection so the render frame can walk only the buckets that
// intersect a culling volume instead of the world-sized flat map.
//
// Concurrency: every write (put/remove) takes `synchronized(this)` and swaps
// the bucket entry for a fresh immutable list (copy-on-write). Readers grab
// the bucket reference under the same lock, then walk the immutable list
// outside it. No per-frame snapshot copy, no lock held during the action
// callback. Writers can mutate the live map while a reader walks the prior
// bucket reference; the worst case is a one-frame-stale outline. The outline
// is non-authoritative, so a single-frame skew is harmless.
internal class SpatialIndex<V> {
    private val buckets: Long2ObjectOpenHashMap<List<V>> = Long2ObjectOpenHashMap()

    fun put(
        pos: BlockPos,
        value: V,
    ) {
        val key = sectionKeyAt(pos)
        synchronized(this) {
            val existing = buckets.get(key)
            buckets.put(key, if (existing == null) listOf(value) else existing + value)
        }
    }

    fun remove(
        pos: BlockPos,
        value: V,
    ) {
        val key = sectionKeyAt(pos)
        synchronized(this) {
            val existing = buckets.get(key) ?: return
            val updated = existing - value
            if (updated.isEmpty()) buckets.remove(key) else buckets.put(key, updated)
        }
    }

    fun clear() {
        synchronized(this) { buckets.clear() }
    }

    // Shrink the backing fastutil table to fit its current entry count. clear()
    // empties the entries but the table array retains its peak size for the
    // life of the JVM, so on a tall world (y=300 section keys) the bucket map
    // stays large across capture sessions. Called once at capture stop from
    // SessionCache.clear, after the entries are dropped, so the next session
    // starts from a minimal table and grows back up on demand. Mid-session
    // trimming would force a re-grow on the next chunk burst, so this is not
    // wired into refreshRenderIndices' per-frame clears.
    fun trim() {
        synchronized(this) { buckets.trim() }
    }

    // Sum of all bucket sizes. Diagnostic only; takes the lock once and
    // walks bucket headers, not entries.
    fun totalEntries(): Int {
        synchronized(this) {
            var sum = 0
            buckets.values.forEach { sum += it.size }
            return sum
        }
    }

    // Walk one bucket if it exists. Grabs the bucket reference under the
    // lock; the bucket itself is an immutable list, safe to walk outside the
    // lock without snapshotting. Statistics track buckets-visited and entries-fed
    // for the outline cull diagnostic log.
    inline fun forEachInBucket(
        sectionKey: Long,
        statistics: OutlineCullStatistics,
        action: (V) -> Unit,
    ) {
        val bucket = bucketAt(sectionKey) ?: return
        if (bucket.isEmpty()) return
        statistics.bucketsVisited++
        statistics.entries += bucket.size
        bucket.forEach(action)
    }

    @PublishedApi
    internal fun bucketAt(sectionKey: Long): List<V>? = synchronized(this) { buckets.get(sectionKey) }
}

// Membership test for a position-keyed index (the block-entity indices store each
// BlockPos as its own value): is `pos` present in the bucket for its own section?
// bucketAt grabs the bucket reference under the lock; the bucket is an immutable
// list, so the contains scan runs on a stable reference outside it. Buckets hold
// few entries (the containers in one 16^3 section), so the linear scan is cheap.
internal fun SpatialIndex<BlockPos>.hasPosition(pos: BlockPos): Boolean {
    val key = sectionKeyAt(pos)
    return bucketAt(key)?.contains(pos) ?: false
}

// Packed section key for the section that contains `pos`. Shared by put/remove and
// the membership extension so the bit twiddling lives in one place.
private fun sectionKeyAt(pos: BlockPos): Long = SectionPos.asLong(pos.x shr 4, pos.y shr 4, pos.z shr 4)

internal class OutlineCullStatistics {
    var sectionKeys: Int = 0
    var bucketsVisited: Int = 0
    var entries: Int = 0
}

// Distance from a 16-block section's center to its furthest corner. Padding
// the gate by this keeps any BlockEntity inside the configured cull threshold
// visible regardless of where it sits within its section: without the pad, a
// BlockEntity at the section corner nearest the camera is rejected once its
// section center crosses the threshold, producing late pop-in on approach
// and early pop-out on retreat.
@PublishedApi
internal val SECTION_HALF_DIAGONAL: Double = 8.0 * Math.sqrt(3.0)

// Enumerate every section in [sectionX0..sectionX1, sectionY0..sectionY1, sectionZ0..sectionZ1]
// (inclusive on both ends) that survives the camera-radius distance gate and
// the frustum AABB test, emitting its packed section key. Callers feed the
// key into each `SpatialIndex.forEachInBucket` they want to walk. This lets
// the four outline indices share one volume traversal instead of running it four
// times. The frustum AABB allocation (one per surviving section) is the only
// allocation on this path; vanilla `Frustum.isVisible` accepts only an AABB
// (the double-coordinate cubeInFrustum overload is private, javap verified), so
// the per-section AABB cannot be elided without access widening.
internal inline fun forEachVisibleSection(
    sectionX0: Int,
    sectionY0: Int,
    sectionZ0: Int,
    sectionX1: Int,
    sectionY1: Int,
    sectionZ1: Int,
    cameraX: Double,
    cameraY: Double,
    cameraZ: Double,
    distance: Double,
    frustum: Frustum,
    statistics: OutlineCullStatistics,
    action: (sectionKey: Long) -> Unit,
) {
    val gateDistance = distance + SECTION_HALF_DIAGONAL
    val distanceSquared = gateDistance * gateDistance
    for (sx in sectionX0..sectionX1) {
        for (sy in sectionY0..sectionY1) {
            for (sz in sectionZ0..sectionZ1) {
                statistics.sectionKeys++
                val cx = (sx shl 4) + 8.0
                val cy = (sy shl 4) + 8.0
                val cz = (sz shl 4) + 8.0
                val dx = cx - cameraX
                val dy = cy - cameraY
                val dz = cz - cameraZ
                if (dx * dx + dy * dy + dz * dz > distanceSquared) continue
                val minX = (sx shl 4).toDouble()
                val minY = (sy shl 4).toDouble()
                val minZ = (sz shl 4).toDouble()
                if (!frustum.isVisible(AABB(minX, minY, minZ, minX + 16.0, minY + 16.0, minZ + 16.0))) continue
                action(SectionPos.asLong(sx, sy, sz))
            }
        }
    }
}
