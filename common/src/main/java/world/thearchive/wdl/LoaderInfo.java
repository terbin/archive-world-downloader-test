package world.thearchive.wdl;

import java.util.ServiceLoader;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;

public final class LoaderInfo {
    public record Loader(String name, String version) {}

    public interface Provider {
        @NotNull String version();
        @NotNull Loader loader();
        boolean isModLoaded(@NotNull String modId);
    }

    private static final Provider PROVIDER = ServiceLoader.load(Provider.class)
            .findFirst()
            .orElseThrow(() -> new IllegalStateException(
                    "No LoaderInfo.Provider on classpath; the loader subproject's "
                            + "META-INF/services/world.thearchive.wdl.LoaderInfo$Provider "
                            + "file is missing or names a class that failed to load."));

    private LoaderInfo() {}

    @Contract(pure = true)
    public static @NotNull String version() {
        return PROVIDER.version();
    }

    @Contract(pure = true)
    public static @NotNull Loader loader() {
        return PROVIDER.loader();
    }

    @Contract(pure = true)
    public static boolean isModLoaded(@NotNull String modId) {
        return PROVIDER.isModLoaded(modId);
    }
}
