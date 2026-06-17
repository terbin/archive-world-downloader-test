package world.thearchive.wdl.harness

import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.SnbtPrinterTagVisitor
import net.minecraft.nbt.TagParser

// SNBT (stringified NBT) round-trip for golden storage. SnbtPrinterTagVisitor and
// TagParser are the faithful pair: NbtUtils.structureToSnbt / snbtToStructure pack
// and unpack a structure template and would not round-trip arbitrary chunk NBT.
// Public (not internal) because both the :common test compilation and the :fabric
// gametest compilation consume these fixtures, and Kotlin internal is per-compilation.
object Snbt {
    fun write(tag: CompoundTag): String = SnbtPrinterTagVisitor().visit(tag)

    fun read(text: String): CompoundTag = TagParser.parseTag(text)
}
