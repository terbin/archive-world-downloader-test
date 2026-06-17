package world.thearchive.wdl.harness

import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtAccounter
import net.minecraft.nbt.NbtIo
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.chunk.storage.RegionFile
import net.minecraft.world.level.chunk.storage.RegionStorageInfo
import java.nio.file.Path

// Parses a WDL capture's on-disk artifacts into CompoundTag, reusing MC's own
// RegionFile + NbtIo (the RegionStorage.nbtAt path) so the harness reads chunks
// exactly as MC would. The .mca container itself is never byte-compared; only the
// per-chunk CompoundTag is.
object CaptureArtifacts {
    private const val CHUNKS_PER_REGION_EDGE = 32

    // One CompoundTag per present chunk in a single r.X.Z.mca. Iterates the 32x32
    // chunk grid the region covers and reads each chunk RegionFile reports present.
    fun readRegionChunks(regionFile: Path): Map<ChunkPos, CompoundTag> {
        val (regionX, regionZ) = regionCoordsFromName(regionFile)
        val info = RegionStorageInfo("wdl-harness", Level.OVERWORLD, "chunk")
        val result = LinkedHashMap<ChunkPos, CompoundTag>()
        RegionFile(info, regionFile, regionFile.parent, false).use { region ->
            for (dx in 0 until CHUNKS_PER_REGION_EDGE) {
                for (dz in 0 until CHUNKS_PER_REGION_EDGE) {
                    val pos =
                        ChunkPos(
                            regionX * CHUNKS_PER_REGION_EDGE + dx,
                            regionZ * CHUNKS_PER_REGION_EDGE + dz,
                        )
                    if (!region.hasChunk(pos)) continue
                    region.getChunkDataInputStream(pos)?.use { input ->
                        result[pos] = NbtIo.read(input, NbtAccounter.unlimitedHeap())
                    }
                }
            }
        }
        return result
    }

    fun readChunk(
        regionFile: Path,
        pos: ChunkPos,
    ): CompoundTag? = readRegionChunks(regionFile)[pos]

    fun readLevelData(levelDat: Path): CompoundTag = NbtIo.readCompressed(levelDat, NbtAccounter.unlimitedHeap())

    fun readPlayer(playerDat: Path): CompoundTag = NbtIo.readCompressed(playerDat, NbtAccounter.unlimitedHeap())

    // r.<regionX>.<regionZ>.mca -> (regionX, regionZ).
    private fun regionCoordsFromName(regionFile: Path): Pair<Int, Int> {
        val parts = regionFile.fileName.toString().split('.')
        require(parts.size == 4 && parts[0] == "r" && parts[3] == "mca") {
            "not a region file name: ${regionFile.fileName}"
        }
        return parts[1].toInt() to parts[2].toInt()
    }
}
