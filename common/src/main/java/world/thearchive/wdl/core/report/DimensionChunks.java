package world.thearchive.wdl.core.report;

/**
 * One dimension's captured-chunk count for the report's per-dimension breakdown: the dimension's name (its
 * path, e.g. {@code overworld} or {@code the_nether}) and how many distinct chunks the download captured in it.
 * A plain immutable value; the capture engine builds one per dimension the download spanned.
 */
public final class DimensionChunks {
    private final String dimensionName;
    private final int chunks;

    public DimensionChunks(String dimensionName, int chunks) {
        this.dimensionName = dimensionName;
        this.chunks = chunks;
    }

    public String dimensionName() {
        return dimensionName;
    }

    public int chunks() {
        return chunks;
    }
}
