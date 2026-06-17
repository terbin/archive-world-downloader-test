package world.thearchive.wdl.storage

import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Pure path-arithmetic tests for the traversal guard. The MC-coupled dispatch
// (DimensionPaths.dimensionFolder) is exercised at runtime by the four region
// suffixes the four dimension types resolve to; here we feed regionDirectory the same
// folder strings dimensionFolder produces plus a hostile variant a custom server
// dimension could surface.
class DimensionPathsTest {
    private val root: Path = Path.of("/tmp/wdl-test/world")

    @Test
    fun overworld_resolves_to_root_plus_suffix() {
        val resolved = DimensionPaths.regionDirectory(root, "", "region")
        assertEquals(root.resolve("region"), resolved)
    }

    @Test
    fun nether_resolves_under_dim_minus_one() {
        val resolved = DimensionPaths.regionDirectory(root, "DIM-1/", "region")
        assertEquals(root.resolve("DIM-1").resolve("region"), resolved)
    }

    @Test
    fun end_resolves_under_dim_one() {
        val resolved = DimensionPaths.regionDirectory(root, "DIM1/", "entities")
        assertEquals(root.resolve("DIM1").resolve("entities"), resolved)
    }

    @Test
    fun namespaced_dimension_resolves_under_dimensions_tree() {
        val resolved = DimensionPaths.regionDirectory(root, "dimensions/foo/bar/", "region")
        assertEquals(
            root
                .resolve("dimensions")
                .resolve("foo")
                .resolve("bar")
                .resolve("region"),
            resolved,
        )
    }

    @Test
    fun traversal_escape_via_relative_path_is_rejected() {
        // A hostile dimension id like "../../../etc" would surface here as a
        // namespaced folder containing parent-directory segments. The guard
        // normalizes the candidate and rejects any path that no longer starts
        // under the world root.
        val resolved = DimensionPaths.regionDirectory(root, "dimensions/minecraft/../../../etc/", "region")
        assertNull(resolved)
    }

    @Test
    fun absolute_folder_is_rejected() {
        // An absolute folder string would land Path.resolve on the supplied
        // absolute path rather than under the world root, escaping the save.
        val resolved = DimensionPaths.regionDirectory(root, "/etc/", "region")
        assertNull(resolved)
    }

    @Test
    fun unnormalized_root_is_normalized_before_compare() {
        // The startsWith guard must compare normalized paths or a benign root
        // like "/tmp/./wdl-test/world" would falsely reject its own subpaths.
        val noisy = Path.of("/tmp/./wdl-test/world")
        val resolved = DimensionPaths.regionDirectory(noisy, "DIM-1/", "region")
        assertEquals(noisy.normalize().resolve("DIM-1").resolve("region"), resolved)
    }
}
