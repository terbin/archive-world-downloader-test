package world.thearchive.wdl.compat.xaeroplus;

import world.thearchive.wdl.platform.PlatformBridge;

/**
 * Entry point for the optional XaeroPlus overlay. Holds no {@code xaeroplus.*} reference, so a JVM
 * without XaeroPlus never resolves one: the first (and only) touch of an {@code xaeroplus.*} type is inside
 * {@link XaeroPlusBinding}, reached only after the {@link PlatformBridge#isModLoaded} gate passes. Called once
 * from {@code Wdl.initialize}.
 */
public final class XaeroPlusIntegration {
    private XaeroPlusIntegration() {}

    /** Register the overlay if XaeroPlus is present; otherwise a silent no-op (no class-load, no per-frame cost). */
    public static void initialize(PlatformBridge platform) {
        if (!platform.isModLoaded("xaeroplus")) {
            return;
        }
        XaeroPlusBinding.register();
    }
}
