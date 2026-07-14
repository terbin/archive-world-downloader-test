package world.thearchive.wdl.core.report;

import java.time.Instant;

/**
 * The stable identity stamped before a download's save begins, so the capture and the report agree on
 * it. MC-free: the few client facts (downloader, source, loader) arrive as plain strings through the
 * adapter, never as Minecraft types. The {@code startedAt} instant is truncated to the second by the caller.
 *
 * <p>{@code downloadName} is the download's user-facing name (the download screen's typed name); it is the
 * empty string on the keybind/command paths, which carry no chosen name, and the download screen falls back
 * to the folder name for the row label in that case.
 */
public final class DownloadIdentity {
    private final String id;
    private final Instant startedAt;
    private final String downloaderName;
    private final String downloaderUuid;
    private final String sourceAddress;
    private final String sourceName;
    private final String sourceMotd;
    private final String loaderName;
    private final String loaderVersion;
    private final String downloadName;

    public DownloadIdentity(String id, Instant startedAt, String downloaderName, String downloaderUuid,
            String sourceAddress, String sourceName, String sourceMotd, String loaderName,
            String loaderVersion, String downloadName) {
        this.id = id;
        this.startedAt = startedAt;
        this.downloaderName = downloaderName;
        this.downloaderUuid = downloaderUuid;
        this.sourceAddress = sourceAddress;
        this.sourceName = sourceName;
        this.sourceMotd = sourceMotd;
        this.loaderName = loaderName;
        this.loaderVersion = loaderVersion;
        this.downloadName = downloadName;
    }

    public String id() {
        return id;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public String downloaderName() {
        return downloaderName;
    }

    public String downloaderUuid() {
        return downloaderUuid;
    }

    public String sourceAddress() {
        return sourceAddress;
    }

    public String sourceName() {
        return sourceName;
    }

    public String sourceMotd() {
        return sourceMotd;
    }

    public String loaderName() {
        return loaderName;
    }

    public String loaderVersion() {
        return loaderVersion;
    }

    /** The download's user-facing name (the screen's typed name), or empty on the keybind/command paths. */
    public String downloadName() {
        return downloadName;
    }
}
