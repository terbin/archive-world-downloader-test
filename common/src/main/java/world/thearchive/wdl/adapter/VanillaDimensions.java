package world.thearchive.wdl.adapter;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.WorldType;

/**
 * Maps a captured dimension to the vanilla single-player dimension it is written under, keyed by its
 * dimension TYPE rather than its level key. A server with non-standard level keys (e.g. Multiverse's
 * {@code minecraft:worlds/2b2t/2b2t_1}) still uses a vanilla dimension type, so routing by type keeps the
 * save in {@code ./region} / {@code DIM-1} / {@code DIM1} instead of a nested {@code dimensions/<ns>/<path>}
 * folder. Band-agnostic: only stable vanilla constants, so it is byte-identical across the era bands.
 */
final class VanillaDimensions {
    private VanillaDimensions() {}

    /**
     * The vanilla single-player dimension for a captured dimension's {@code typeKey} (the dimension
     * type's registry key, or {@code null} for an unregistered holder): the Nether type goes to
     * {@link Level#NETHER}, the End to {@link Level#END}, and everything else (overworld, its variants,
     * and any unrecognised type) to {@link Level#OVERWORLD}.
     */
    static ResourceKey<Level> forType(@Nullable ResourceKey<DimensionType> typeKey) {
        if (BuiltinDimensionTypes.NETHER.equals(typeKey)) {
            return Level.NETHER;
        }
        if (BuiltinDimensionTypes.END.equals(typeKey)) {
            return Level.END;
        }
        return Level.OVERWORLD;
    }

    /**
     * Whether a captured chunk in {@code targetDimension} needs synthesized old-generation blending. Only the
     * DEFAULT noise generator blends terrain against the captured edge, and only in the overworld: blending is a
     * {@code NoiseBasedChunkGenerator} mechanism, so FLAT (which writes fixed layers and discards the blender) and
     * VOID (no neighbour terrain) never blend and their output is left untouched; the nether and end are never
     * blended either (the fix is overworld-only). Keying on {@code targetDimension} (a {@link #forType} result)
     * rather than the raw level key is what makes a Multiverse overworld under a custom key blend correctly.
     */
    static boolean shouldSynthesizeBlending(WorldType worldType, ResourceKey<Level> targetDimension) {
        return worldType == WorldType.DEFAULT && Level.OVERWORLD.equals(targetDimension);
    }
}
