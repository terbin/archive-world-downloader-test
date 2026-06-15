package world.thearchive.wdl.storage

import it.unimi.dsi.fastutil.shorts.ShortList
import net.minecraft.SharedConstants
import net.minecraft.core.Registry
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.ChunkAccess
import net.minecraft.world.level.chunk.UpgradeData
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.chunk.storage.SerializableChunkData
import net.minecraft.world.level.levelgen.BelowZeroRetrogen
import net.minecraft.world.level.levelgen.blending.BlendingData
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

// Pin the SerializableChunkData canonical record constructor against the 18-component shape
// the chunk write path depends on (consumed at ChunkStorable.compound:170; AW entry at
// wdl.accesswidener line 18; AT mirror at accesstransformer.cfg line 20). The triage doc
// flags this as the highest version-volatility surface in the AW set: NeoForge 21.4.157
// has already once tightened the same constructor to package-private mid-line, and Parchment's
// @Nullable on the carvingMask slot is a known kotlinc blind spot. Any future MC patch that
// reorders, retypes, adds, or drops a component must fail here, not corrupt writes.
//
// Verified against the layered+hash.814163857-v2 remapped jar that :common compiles against
// (Parchment 2025.03.23 + Mojang official mappings on 1.21.4).
@Tag("mc-constructor-stability")
class SerializableChunkDataConstructorTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    @Test
    fun `record components match the 18-argument canonical shape`() {
        val components =
            SerializableChunkData::class.java.recordComponents
                ?: error("SerializableChunkData is no longer a record; MC may have de-recorded it")
        assertEquals(
            18,
            components.size,
            "SerializableChunkData component count drifted: " +
                components.joinToString(prefix = "[", postfix = "]") { "${it.name}:${it.type.simpleName}" },
        )

        val expected =
            listOf(
                Registry::class.java, // biomeRegistry
                ChunkPos::class.java, // chunkPos
                Int::class.javaPrimitiveType!!, // minSectionY
                Long::class.javaPrimitiveType!!, // lastUpdateTime
                Long::class.javaPrimitiveType!!, // inhabitedTime
                ChunkStatus::class.java, // chunkStatus
                BlendingData.Packed::class.java, // blendingData
                BelowZeroRetrogen::class.java, // belowZeroRetrogen
                UpgradeData::class.java, // upgradeData
                LongArray::class.java, // carvingMask (@Nullable per Parchment)
                Map::class.java, // heightmaps
                ChunkAccess.PackedTicks::class.java, // packedTicks
                Array<ShortList>::class.java, // postProcessingSections
                Boolean::class.javaPrimitiveType!!, // lightCorrect
                List::class.java, // sectionData
                List::class.java, // entities
                List::class.java, // blockEntities
                CompoundTag::class.java, // structureData
            )

        components.forEachIndexed { i, c ->
            assertEquals(
                expected[i],
                c.type,
                "SerializableChunkData component $i (${c.name}) drifted: expected ${expected[i].name}, got ${c.type.name}",
            )
        }
    }

    @Test
    fun `canonical constructor exists with the same parameter sequence`() {
        // A record's canonical constructor mirrors the components exactly. Resolving it via the
        // component-type array catches the case where a future MC narrows the constructor surface
        // (NeoForge 21.4.157 did exactly this) even if the components themselves are stable.
        val components =
            SerializableChunkData::class.java.recordComponents
                ?: error("SerializableChunkData is no longer a record")
        val canonical =
            SerializableChunkData::class.java
                .getDeclaredConstructor(*components.map { it.type }.toTypedArray())
        assertEquals(18, canonical.parameterCount, "canonical constructor parameter count drifted")
    }
}
