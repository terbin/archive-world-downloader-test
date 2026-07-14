package world.thearchive.wdl.compat.xaeroplus;

import world.thearchive.wdl.platform.PlatformBridge;

/**
 * Entry point for the optional XaeroPlus overlay. Holds ZERO {@code xaeroplus.*} references so a JVM
 * without XaeroPlus never resolves one: the first (and only) touch of an {@code xaeroplus.*} type is inside
 * {@link XaeroPlusBinding}, reached only after the {@link PlatformBridge#isModLoaded} gate passes. Called once
 * from {@code Wdl.init}.
 */
public final class XaeroPlusIntegration {
    private XaeroPlusIntegration() {}

    /** Register the overlay if XaeroPlus is present; otherwise a silent no-op (no class-load, no per-frame cost). */
    public static void init(PlatformBridge platform) {
        if (!platform.isModLoaded("xaeroplus")) {
            return;
        }
        XaeroPlusBinding.register();
    }
}
