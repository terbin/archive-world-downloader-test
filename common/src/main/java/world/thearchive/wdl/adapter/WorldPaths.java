package world.thearchive.wdl.adapter;

import java.nio.file.Path;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

/**
 * Per-band save-layout axis: maps a dimension to its on-disk {@code region/} and {@code entities/}
 * directories and supplies the {@link RegionStorageInfo} the vanilla region writer needs.
 *
 * <p>The per-band impl pre-creates the {@code region/} and {@code entities/} directories before any
 * region write.
 */
public interface WorldPaths {
    Path regionDirectory(ResourceKey<Level> dimension);

    Path entitiesDirectory(ResourceKey<Level> dimension);

    RegionStorageInfo regionStorageInfo(ResourceKey<Level> dimension);

    /** Like {@link #regionStorageInfo} but typed {@code "entities"} for the {@code entities/} region. */
    RegionStorageInfo entitiesStorageInfo(ResourceKey<Level> dimension);

    /**
     * The global {@code data/} directory (the SavedData surface: {@code map_<id>.dat}, {@code idcounts.dat}),
     * which lives under the save root regardless of dimension. Resolve-only, not pre-created: the caller
     * ({@code MapDataWriter.write}) {@code createDirectories} it before the first write, so a session that
     * captures no maps leaves no empty {@code data/} directory.
     */
    Path dataDirectory();
}
