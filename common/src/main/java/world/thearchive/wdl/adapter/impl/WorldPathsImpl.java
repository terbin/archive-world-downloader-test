package world.thearchive.wdl.adapter.impl;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.dimension.DimensionType;

import world.thearchive.wdl.adapter.WorldPaths;

/**
 * 1.21.11 save-layout axis. Rooted at a single world save directory; maps a dimension to its
 * vanilla on-disk folders and pre-creates {@code region/} + {@code entities/} so the region writer
 * never sees a missing {@code externalFileDir} (vanilla {@code RegionFile} throws otherwise).
 */
public final class WorldPathsImpl implements WorldPaths {
    private final Path saveRoot;

    public WorldPathsImpl(Path saveRoot) {
        this.saveRoot = saveRoot;
    }

    @Override
    public Path regionDirectory(ResourceKey<Level> dimension) {
        return ensureDirectory(dimensionRoot(dimension).resolve("region"));
    }

    @Override
    public Path entitiesDirectory(ResourceKey<Level> dimension) {
        return ensureDirectory(dimensionRoot(dimension).resolve("entities"));
    }

    @Override
    public RegionStorageInfo regionStorageInfo(ResourceKey<Level> dimension) {
        return storageInfo(dimension, "chunk");
    }

    @Override
    public RegionStorageInfo entitiesStorageInfo(ResourceKey<Level> dimension) {
        // Vanilla EntityStorage uses the "entities" type string for the entities/ region.
        return storageInfo(dimension, "entities");
    }

    private RegionStorageInfo storageInfo(ResourceKey<Level> dimension, String type) {
        // level and type are cosmetic crash-report strings; the real dimension key is load-bearing.
        return new RegionStorageInfo(Objects.toString(saveRoot.getFileName(), "wdl"), dimension, type);
    }

    @Override
    public Path dataDirectory() {
        // Global: maps are stored under the overworld save root (= this saveRoot, the overworld dimension
        // path), not under a per-dimension folder. Resolve-only; MapDataWriter.write createDirectories it.
        return saveRoot.resolve("data");
    }

    /** Vanilla layout: overworld at the save root, Nether=DIM-1, End=DIM1, custom={@code dimensions/<ns>/<path>}. */
    private Path dimensionRoot(ResourceKey<Level> dimension) {
        return DimensionType.getStorageFolder(dimension, saveRoot);
    }

    private static Path ensureDirectory(Path directory) {
        try {
            Files.createDirectories(directory);
            return directory;
        } catch (IOException e) {
            throw new UncheckedIOException("failed to create " + directory, e);
        }
    }
}
