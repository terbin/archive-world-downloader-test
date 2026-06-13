package world.thearchive.wdl.storage.cache

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

// Pin the nullability split between plain Registry.getKey (Nullable) and
// DefaultedRegistry.getKey (NotNull). SessionCache leans on both contracts:
// BLOCK_ENTITY_TYPE is a plain registry whose getKey can return null,
// ENTITY_TYPE is defaulted and never returns null. Generalizing either
// contract across BuiltInRegistries entries is the bug this guards against;
// on failure, fix the getKey call sites in this package first, then update
// the expected annotations here. The class files are read with ASM instead
// of reflection: the JetBrains annotations artifact declares CLASS
// retention, so the JDK annotation parser silently drops these entries at
// runtime even though MC's class files carry them under
// RuntimeVisibleAnnotations. Bytes only, so no MC class is loaded or
// initialized.
@Tag("mc-api-stability")
class RegistryGetKeyNullabilityTest {
    private val getKeyDescriptor = "(Ljava/lang/Object;)Lnet/minecraft/resources/ResourceLocation;"

    private fun getKeyAnnotationDescriptors(className: String): List<String> {
        val resource = className.replace('.', '/') + ".class"
        val bytes =
            checkNotNull(javaClass.classLoader.getResourceAsStream(resource)) {
                "$className not found on the test classpath"
            }.use { it.readBytes() }
        var getKeyFound = false
        val descriptors = mutableListOf<String>()
        val methodScanner =
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<String>?,
                ): MethodVisitor? {
                    if (name != "getKey" || descriptor != getKeyDescriptor) return null
                    getKeyFound = true
                    return object : MethodVisitor(Opcodes.ASM9) {
                        override fun visitAnnotation(
                            descriptor: String,
                            visible: Boolean,
                        ): Nothing? {
                            descriptors += descriptor
                            return null
                        }
                    }
                }
            }
        ClassReader(bytes).accept(methodScanner, ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
        if (!getKeyFound) {
            fail("$className no longer declares getKey(T); the nullability contract pinned here has moved")
        }
        return descriptors
    }

    @Test
    fun `plain Registry getKey stays nullable`() {
        val descriptors = getKeyAnnotationDescriptors("net.minecraft.core.Registry")
        assertTrue(
            "Lorg/jetbrains/annotations/Nullable;" in descriptors,
            "Registry.getKey lost its Nullable annotation (now $descriptors); re-check every " +
                "plain-registry getKey call site before relaxing null handling",
        )
    }

    @Test
    fun `DefaultedRegistry getKey tightens to not-null`() {
        val descriptors = getKeyAnnotationDescriptors("net.minecraft.core.DefaultedRegistry")
        assertTrue(
            "Lorg/jetbrains/annotations/NotNull;" in descriptors,
            "DefaultedRegistry.getKey lost its NotNull annotation (now $descriptors); defaulted-registry " +
                "call sites may now need null handling",
        )
        assertFalse(
            "Lorg/jetbrains/annotations/Nullable;" in descriptors,
            "DefaultedRegistry.getKey gained a Nullable annotation; the defaulted-registry no-null contract is gone",
        )
    }
}
