package world.thearchive.wdl.fabric.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext

/**
 * Phase-0 gate for the multiplayer capture driver. Boots an in-process vanilla dedicated server
 * (WDL is a client-env mod, so it does not load there) and connects the WDL client over a real
 * connection, then asserts the client treats the session as multiplayer. This is the premise the
 * whole dedicated-server driver rests on: only when the client is not its own local server do WDL's
 * MP-only paths (the session-isolation clearContent walk, the screen-close container mirror,
 * ender-chest recovery) fire. A local reading would mean the connection is integrated and the driver
 * premise is wrong.
 */
class MultiplayerModeGateTest : FabricClientGameTest {
    override fun runTest(context: ClientGameTestContext) {
        MultiplayerCaptureDriver.onDedicatedServer(context) { _ ->
            val isLocalServer =
                context.computeOnClient<Boolean, RuntimeException> { it.isLocalServer }
            if (isLocalServer) {
                throw AssertionError(
                    "createServer()+connect() was treated as an integrated (local) server; the " +
                        "dedicated-server multiplayer driver premise is wrong",
                )
            }

            val hasIntegratedServer =
                context.computeOnClient<Boolean, RuntimeException> { it.singleplayerServer != null }
            if (hasIntegratedServer) {
                throw AssertionError(
                    "the connected client still has an integrated singleplayer server; the " +
                        "connection is not a real remote server",
                )
            }
        }
    }
}
