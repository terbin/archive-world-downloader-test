// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;

/**
 * Writes the band-agnostic map {@code data/} save surface: wraps a per-band serialized inner {@code "data"}
 * tag (from {@link MapSink#serializeMap}, or the {@code idcounts} tag below) as {@code {data, DataVersion}}
 * via vanilla {@code NbtUtils.addCurrentDataVersion} and gzips it to {@code data/<key>.dat} via
 * {@code NbtIo.writeCompressed}, the identical envelope vanilla's {@code DimensionDataStorage} writes, both
 * band-stable across the 1.21.5 codec cut. The {@code data/} surface's sibling of {@link RegionChunkWriter}:
 * only the inner {@code data} tag is per-band, this wrapper is not.
 *
 * <p>The {@code idcounts} inner tag ({@code {map: maxId}}) is band-agnostic too: the 1.21.4
 * {@code MapIndex} is a structurally different class with no settable {@code "map"}, but the on-disk
 * {@code {map: int}} shape is identical on both bands (fixture-confirmed), so it is hand-built here rather
 * than routed through a per-band sink.
 */
final class MapDataWriter {
    private MapDataWriter() {}

    /**
     * The band-agnostic {@code idcounts} inner {@code "data"} tag: {@code {map: maxId}}. Written
     * so the reopened world's map allocator ({@code getNextMapId} = {@code ++lastMapId}, reading this
     * {@code "map"}) issues the next id above every captured id, imaged or not, so no
     * reopened-world craft is ever aliased to a captured map.
     */
    public static CompoundTag serializeIdCounts(int maxId) {
        CompoundTag idCounts = new CompoundTag();
        idCounts.putInt("map", maxId);
        return idCounts;
    }

    /**
     * Wrap {@code dataTag} as {@code {data, DataVersion}} and gzip it to {@code dataDirectory/<key>.dat}, creating
     * {@code dataDirectory} first since {@code NbtIo.writeCompressed} opens the file without making parents. The
     * same envelope vanilla's {@code DimensionDataStorage} writes for every SavedData.
     */
    public static void write(Path dataDirectory, String key, Tag dataTag) throws IOException {
        Files.createDirectories(dataDirectory);
        CompoundTag envelope = new CompoundTag();
        envelope.put("data", dataTag);
        NbtUtils.addCurrentDataVersion(envelope);
        NbtIo.writeCompressed(envelope, dataDirectory.resolve(key + ".dat"));
    }

    /**
     * The {@code map} high-water recorded in an existing {@code data/idcounts.dat}, or -1 when there is none.
     * Off-mode has no manifest to persist the id floor across a resume, so it reconstructs the floor from this
     * file (the only durable record of an imageless id that sits above the highest imaged {@code map_<n>.dat}).
     * Reads the same {@code {data:{map:int}}} envelope {@link #serializeIdCounts} writes, band-stable across bands.
     */
    public static int readIdCounts(Path dataDirectory) throws IOException {
        Path file = dataDirectory.resolve("idcounts.dat");
        if (!Files.exists(file)) {
            return -1;
        }
        CompoundTag envelope = NbtIo.readCompressed(file, NbtAccounter.uncompressedQuota());
        return envelope.getCompoundOrEmpty("data").getIntOr("map", -1);
    }
}
