package world.thearchive.wdl.storage

import net.minecraft.world.level.Level
import net.minecraft.world.level.dimension.BuiltinDimensionTypes
import java.nio.file.Path

// Save-folder layout chosen by dimension TYPE, not dimension ID, to match vanilla
// MC's own on-disk paths: the overworld lives at the world root, the nether and the
// end use vanilla's DIM-1 and DIM1 folder names, anything else goes under
// dimensions/<namespace>/<path>/. The three vanilla folder names arrived first and
// remain the live paths a fresh 1.21.4 world creates today; the namespaced
// dimensions/ tree arrived alongside datapack dimensions in 1.16 and runs in
// parallel to those three, not in place of them. Gating on TYPE (rather than the
// canonical ID strings "overworld", "the_nether", "the_end") routes Bukkit, Paper,
// and Multiverse captures correctly: those servers expose overworld-typed worlds
// under custom IDs such as `minecraft:worlds/foo/bar`, and an ID-based gate would
// dump the chunks under `dimensions/minecraft/worlds/foo/bar/` where SP cannot find
// them. Edge case: a session that captures two distinct overworld-typed worlds
// (e.g. crossing between two Multiverse worlds) will collide at the vanilla folder;
// capture one world per save when crossing.
internal object DimensionPaths {
    // MC-coupled half: read the dimension type + id off a Level and produce the
    // on-disk folder string. Lives behind a Level reference today because dimension
    // identity comes from MC's data-driven registry; a future test that bootstraps
    // MC could exercise the four branches directly.
    fun dimensionFolder(world: Level): String =
        when (world.vanillaTypeOrNull()) {
            VanillaDimension.OVERWORLD -> {
                ""
            }

            VanillaDimension.NETHER -> {
                "DIM-1/"
            }

            VanillaDimension.END -> {
                "DIM1/"
            }

            null -> {
                val location = world.dimension().location()
                "dimensions/${location.namespace}/${location.path}/"
            }
        }

    // Pure path-arithmetic half: resolve <root>/<folder>/<suffix> and reject any
    // result that escapes the world root once normalized. dimension ids come from
    // the server, so a hostile custom id like "a/../../../x" can reach this through
    // the namespaced branch of dimensionFolder and would otherwise resolve to a
    // path outside the captured save. Returns null on escape; the function
    // itself touches no logging or MC infrastructure, so the traversal guard
    // is unit-testable without booting MC.
    fun regionDirectory(
        root: Path,
        folder: String,
        suffix: String,
    ): Path? {
        val normalizedRoot = root.normalize()
        val candidate = normalizedRoot.resolve(folder).resolve(suffix).normalize()
        return candidate.takeIf { it.startsWith(normalizedRoot) }
    }
}

// Three-way classification of MC's built-in dimension types for the TYPE-
// over-ID routing rationale on DimensionPaths above. Vanilla null means a
// datapack or Bukkit-custom-ID dimension, with no canonical save folder; the
// fallback strategy (raw dimension ID vs default) is consumer-defined.
internal enum class VanillaDimension { OVERWORLD, NETHER, END }

internal fun Level.vanillaTypeOrNull(): VanillaDimension? {
    val typeReg = dimensionTypeRegistration()
    return when {
        typeReg.`is`(BuiltinDimensionTypes.OVERWORLD) -> VanillaDimension.OVERWORLD
        typeReg.`is`(BuiltinDimensionTypes.NETHER) -> VanillaDimension.NETHER
        typeReg.`is`(BuiltinDimensionTypes.END) -> VanillaDimension.END
        else -> null
    }
}
