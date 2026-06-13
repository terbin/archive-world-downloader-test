package world.thearchive.wdl.render

import org.joml.Vector4f
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.fail

// Pin the Frustum API surface OutlineRender's culling path calls. Signature
// drift only: the returned points are camera-relative, and that semantic
// cannot be pinned in a pure JVM test. If culling misbehaves while this stays
// green, look at the world-space lift in OutlineRender, not the signature.
// The class is inspected without initialization, so no MC bootstrap is needed.
@Tag("mc-api-stability")
class FrustumApiShapeTest {
    @Test
    fun `getFrustumPoints returns a Vector4f array`() {
        val frustum = Class.forName("net.minecraft.client.renderer.culling.Frustum", false, javaClass.classLoader)
        val getFrustumPoints =
            try {
                frustum.getDeclaredMethod("getFrustumPoints")
            } catch (e: NoSuchMethodException) {
                fail("Frustum.getFrustumPoints is gone; OutlineRender reads frustum corners through it", e)
            }
        assertEquals(
            Array<Vector4f>::class.java,
            getFrustumPoints.returnType,
            "Frustum.getFrustumPoints return type drifted; update OutlineRender's corner handling to match",
        )
    }
}
