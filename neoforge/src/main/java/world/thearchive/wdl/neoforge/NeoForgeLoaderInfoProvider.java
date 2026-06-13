package world.thearchive.wdl.neoforge;

import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLLoader;
import org.jetbrains.annotations.NotNull;
import world.thearchive.wdl.LoaderInfo;

public final class NeoForgeLoaderInfoProvider implements LoaderInfo.Provider {

    @Override
    public @NotNull String version() {
        return FMLLoader.getLoadingModList().getModFileById("wdl").versionString();
    }

    @Override
    public @NotNull LoaderInfo.Loader loader() {
        return new LoaderInfo.Loader("neoforge", FMLLoader.versionInfo().neoForgeVersion());
    }

    @Override
    public boolean isModLoaded(@NotNull String modId) {
        return ModList.get().isLoaded(modId);
    }
}
