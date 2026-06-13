package world.thearchive.wdl.storage

import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess

// Sealed so the closed set of concrete storeables is enforced by the type system.
// All subclasses live in this package; the helper types (download.jsonl /
// download.md / chunk-log writers) live in the .serializable subpackage and are
// not Storables.
internal sealed interface Storable {
    fun store(session: LevelStorageAccess)

    fun shouldStore(): Boolean
}

// Opt-in marker for storeables whose progress the HUD overlay tracks: the four
// long-running stages (chunks, entities, maps, compress). DrainState.process
// claims lastStored on instances of this type so the HUD's "last stored" line
// updates as the drain advances. Non-HUD storeables (player, level.dat,
// advancements, statistics, block-entity recovery, finalize, end, ...) finish in tens of
// microseconds and would never be observable on a 16 ms frame boundary.
internal interface HudStorable {
    val category: String
}
