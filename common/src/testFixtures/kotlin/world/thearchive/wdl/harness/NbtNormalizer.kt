package world.thearchive.wdl.harness

import net.minecraft.nbt.CompoundTag

// Canonicalizes the irreducibly non-deterministic NBT keys to absent before a
// golden diff. The strip-list is the entire design-doc section 4 allowlist; every
// other field (including Status=minecraft:full and the capture-deviation absences
// of isLightOn / inline entities / carving_mask) is compared exactly. Each
// function returns a deep copy; the input is never mutated. Widening or narrowing
// this list needs a cited reason in the design doc.
object NbtNormalizer {
    // Chunk NBT: LastUpdate (= level.gameTime at write, advances every tick) and
    // InhabitedTime (accumulates with player presence).
    fun normalizeChunk(chunk: CompoundTag): CompoundTag =
        chunk.copy().apply {
            remove("LastUpdate")
            remove("InhabitedTime")
        }

    // level.dat root holds a single Data compound; the three wall-clock/tick
    // fields live inside it: LastPlayed (wall-clock millis), Time (= gameTime),
    // DayTime (= dayTime unless forceNoon pins it). getCompound returns the copy's
    // live child, so the removes land in the returned copy.
    fun normalizeLevelData(levelData: CompoundTag): CompoundTag =
        levelData.copy().apply {
            getCompound("Data").apply {
                remove("LastPlayed")
                remove("Time")
                remove("DayTime")
            }
        }

    // No player field is stripped by default: a frozen, teleported, just-spawned
    // LocalPlayer writes physics fields deterministically. Add a key here only when
    // an actual flake forces it, each with a one-line cited reason (design-doc
    // section 4). Starts empty, so this is a defensive copy passthrough.
    fun normalizePlayer(player: CompoundTag): CompoundTag = player.copy()
}
