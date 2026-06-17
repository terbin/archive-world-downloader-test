package world.thearchive.wdl.compat.xaeroplus

import org.junit.jupiter.api.Test
import java.io.DataInputStream
import kotlin.test.assertTrue

// Pin the two-class soft-dep split: XaeroPlusIntegration is the bootstrap-safe
// gate and must hold zero references to xaeroplus.* types in its constant
// pool, otherwise absent-XaeroPlus users trigger class-loader resolution of
// XaeroPlus classes at mod boot. The first xaeroplus.* reference belongs in
// XaeroPlusBinding, loaded only after the isModLoaded gate passes. An import
// added to the gate (a refactor folding the binding back in, a "simplification"
// collapsing the two classes) reintroduces the bootstrap NoClassDefFoundError
// for everyone without XaeroPlus installed.
//
// A raw byte scan of the class file (the EntityPassengerSaveContractTest
// pattern) cannot pin this: the gate's own internal name lives under
// world/thearchive/wdl/compat/xaeroplus/ and so always contains the
// "xaeroplus/" substring. Parsing the constant pool and anchoring the match
// per entry (internal names start with xaeroplus/, descriptors contain
// Lxaeroplus/) separates the mod's package root from ours, which is always
// preceded by compat/.
class XaeroPlusSoftDepContractTest {
    @Test
    fun `gate class holds zero xaeroplus type references in its constant pool`() {
        val offending = xaeroplusTypeReferences(constantPoolUtf8Entries("XaeroPlusIntegration"))
        assertTrue(offending.isEmpty(), "XaeroPlusIntegration references xaeroplus types: $offending")
    }

    @Test
    fun `binding class does reference xaeroplus types so the scan detects real references`() {
        val references = xaeroplusTypeReferences(constantPoolUtf8Entries("XaeroPlusBinding"))
        assertTrue(references.isNotEmpty(), "no xaeroplus references found even in the binding; the scan is broken")
    }

    @Test
    fun `gate carries the xaeroplus mod id literal it gates on`() {
        assertTrue("xaeroplus" in constantPoolUtf8Entries("XaeroPlusIntegration"))
    }

    private fun xaeroplusTypeReferences(entries: List<String>): List<String> =
        entries.filter { it.startsWith("xaeroplus/") || "Lxaeroplus/" in it }

    // Collects every CONSTANT_Utf8 entry from the class's constant pool. The
    // resource name is spelled out rather than derived from a class literal so
    // the test never loads XaeroPlusBinding, whose symbolic references are
    // unresolvable on the test classpath. JVMS modified UTF-8 differs from
    // standard UTF-8 only outside ASCII; type names here are pure ASCII.
    private fun constantPoolUtf8Entries(simpleName: String): List<String> {
        val resourceName = "world/thearchive/wdl/compat/xaeroplus/$simpleName.class"
        val stream =
            checkNotNull(javaClass.classLoader.getResourceAsStream(resourceName)) {
                "$resourceName not resolvable on the test classpath"
            }
        val bytes = stream.use { it.readAllBytes() }
        val entries = mutableListOf<String>()
        DataInputStream(bytes.inputStream()).use { input ->
            check(input.readInt() == 0xCAFEBABE.toInt()) { "$resourceName is not a class file" }
            input.skipBytes(4)
            val poolCount = input.readUnsignedShort()
            var index = 1
            while (index < poolCount) {
                when (val tag = input.readUnsignedByte()) {
                    CONSTANT_UTF8 -> {
                        val buffer = ByteArray(input.readUnsignedShort())
                        input.readFully(buffer)
                        entries += String(buffer, Charsets.UTF_8)
                    }

                    in TWO_BYTE_TAGS -> {
                        input.skipBytes(2)
                    }

                    CONSTANT_METHOD_HANDLE -> {
                        input.skipBytes(3)
                    }

                    in FOUR_BYTE_TAGS -> {
                        input.skipBytes(4)
                    }

                    in EIGHT_BYTE_TAGS -> {
                        input.skipBytes(8)
                        // Long and Double entries occupy two constant pool slots.
                        index++
                    }

                    else -> {
                        error("Unknown constant pool tag $tag in $resourceName")
                    }
                }
                index++
            }
        }
        return entries
    }

    private companion object {
        const val CONSTANT_UTF8 = 1
        const val CONSTANT_METHOD_HANDLE = 15

        // Class, String, MethodType, Module, Package.
        val TWO_BYTE_TAGS = setOf(7, 8, 16, 19, 20)

        // Integer, Float, Fieldref, Methodref, InterfaceMethodref, NameAndType,
        // Dynamic, InvokeDynamic.
        val FOUR_BYTE_TAGS = setOf(3, 4, 9, 10, 11, 12, 17, 18)

        // Long, Double.
        val EIGHT_BYTE_TAGS = setOf(5, 6)
    }
}
