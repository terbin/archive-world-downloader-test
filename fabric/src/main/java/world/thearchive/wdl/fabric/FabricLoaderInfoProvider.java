package world.thearchive.wdl.fabric;

import net.fabricmc.loader.api.FabricLoader;
import org.jetbrains.annotations.NotNull;
import world.thearchive.wdl.LoaderInfo;

public final class FabricLoaderInfoProvider implements LoaderInfo.Provider {

    @Override
    public @NotNull String version() {
        return FabricLoader.getInstance()
                .getModContainer("wdl")
                .orElseThrow()
                .getMetadata()
                .getVersion()
                .getFriendlyString();
    }

    @Override
    public @NotNull LoaderInfo.Loader loader() {
        String version = FabricLoader.getInstance()
                .getModContainer("fabricloader")
                .orElseThrow()
                .getMetadata()
                .getVersion()
                .getFriendlyString();
        return new LoaderInfo.Loader("fabric", version);
    }

    @Override
    public boolean isModLoaded(@NotNull String modId) {
        return FabricLoader.getInstance().isModLoaded(modId);
    }
}
