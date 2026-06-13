package world.thearchive.wdl.compat.xaeroplus;

import world.thearchive.wdl.LoaderInfo;

/**
 * Soft-dep entry point for XaeroPlus. The class deliberately holds zero
 * references to any xaeroplus.* type so that absent-XaeroPlus users never
 * trigger class-loader resolution of XaeroPlus classes at mod boot. The
 * first reference to a xaeroplus.* type happens lazily inside
 * {@link XaeroPlusBinding}, which is only loaded after the
 * {@link LoaderInfo#isModLoaded(String)} gate passes.
 */
public final class XaeroPlusIntegration {
    private XaeroPlusIntegration() {}

    public static void init() {
        if (!LoaderInfo.isModLoaded("xaeroplus")) return;
        // Touching XaeroPlusBinding.class here is the first reference to any
        // xaeroplus.* type in this run; the JVM resolves the binding class at
        // this site and not before, so absent-XaeroPlus users never see a
        // NoClassDefFoundError during mod bootstrap.
        XaeroPlusBinding.register();
    }
}
