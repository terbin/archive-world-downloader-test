package world.thearchive.wdl.storage

import it.unimi.dsi.fastutil.shorts.ShortList
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.biome.Biomes
import net.minecraft.world.level.chunk.ChunkAccess
import net.minecraft.world.level.chunk.UpgradeData
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.chunk.storage.SerializableChunkData
import net.neoforged.neoforge.attachment.AttachmentHolder
import net.neoforged.neoforge.common.world.LevelChunkAuxiliaryLightManager
import net.neoforged.testframework.junit.EphemeralTestServerProvider
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * NeoForge serializer-tier canary. Runs WDL's chunk serializer against the real
 * NeoForge-remapped, NeoForge-patched Minecraft that the FML JUnit runtime loads.
 *
 * NeoForge 21.4.157 narrows the [SerializableChunkData] canonical constructor to
 * package-private, and the mod re-opens it with the access transformer at
 * `neoforge/src/main/resources/META-INF/accesstransformer.cfg` (the hand-maintained
 * mirror of the canonical access widener). The build-time `validateAccessTransformers`
 * check only proves that file targets a real member; it never runs WDL's code. This
 * test does, so it is the runtime guard that the widening still holds when the chunk
 * write path executes against NeoForge's classes: if the transformer stopped widening
 * the constructor, the call below would fail with an access error instead of a write.
 * A sibling test then asserts that the written NBT stays loader-neutral.
 *
 * Scope is the serializer tier only. It does not exercise the capture pipeline, the
 * Fabric/NeoForge event hooks, the storage drain, the recovery scanners, or the
 * screens; those need a driven client, which NeoForge has no test runtime for. This
 * pins serialization parity, not behavioral parity.
 */
@ExtendWith(EphemeralTestServerProvider::class)
class NeoForgeChunkSerializerTest {
    @Test
    fun `neoforge test runtime exposes a populated biome registry`(server: MinecraftServer) {
        val biomes = server.registryAccess().lookupOrThrow(Registries.BIOME)
        assertTrue(
            biomes.containsKey(Biomes.PLAINS),
            "Expected the NeoForge test runtime to load the dynamic Biome registry with minecraft:plains present",
        )
    }

    @Test
    fun `writes chunk nbt through the access-transformed constructor`(server: MinecraftServer) {
        val nbt = writeEmptyFullChunkNbt(server)

        assertEquals("minecraft:full", nbt.getString("Status"), "Status should carry the serialized chunk-status key")
        assertEquals(0, nbt.getInt("xPos"), "xPos should be the chunk x coordinate")
        assertEquals(0, nbt.getInt("zPos"), "zPos should be the chunk z coordinate")
        assertTrue(nbt.contains("sections"), "write() should always emit the sections list")
        assertTrue(nbt.getInt("DataVersion") > 0, "write() should stamp the current data version")
    }

    /**
     * Serializer-tier guard that WDL's NeoForge chunk NBT stays loader-neutral: the
     * top-level keys are exactly the vanilla set, with none of NeoForge's chunk keys
     * present. NeoForge's `write()` appends `neoforge:attachments` and `neoforge:aux_lights`
     * only when the record's attachment and aux-light slots are non-null, and the
     * eighteen-argument shim WDL calls delegates with both null, so a WDL capture writes
     * the chunk NBT a vanilla singleplayer save would. Asserting the whole key set, not
     * just the two keys known today, also fails if a future NeoForge version adds another.
     *
     * This pins vanilla-loadable output, not behavioral parity: it asserts on the written
     * keys and does not exercise the capture pipeline, the event hooks, or the drain.
     */
    @Test
    fun `omits neoforge-specific keys so chunk nbt stays vanilla-loadable`(server: MinecraftServer) {
        val nbt = writeEmptyFullChunkNbt(server)

        assertFalse(
            nbt.contains(AttachmentHolder.ATTACHMENTS_NBT_KEY),
            "NeoForge data-attachment key ${AttachmentHolder.ATTACHMENTS_NBT_KEY} must not leak into the chunk NBT",
        )
        assertFalse(
            nbt.contains(LevelChunkAuxiliaryLightManager.LIGHT_NBT_KEY),
            "NeoForge aux-light key ${LevelChunkAuxiliaryLightManager.LIGHT_NBT_KEY} must not leak into the chunk NBT",
        )

        val vanillaFullChunkKeys =
            setOf(
                "DataVersion",
                "xPos",
                "yPos",
                "zPos",
                "LastUpdate",
                "InhabitedTime",
                "Status",
                "sections",
                "block_entities",
                "block_ticks",
                "fluid_ticks",
                "PostProcessing",
                "Heightmaps",
                "structures",
            )
        assertEquals(
            vanillaFullChunkKeys,
            nbt.allKeys,
            "An empty full chunk should write exactly the vanilla top-level keys with no loader-specific additions",
        )
    }

    // NeoForge adds a twenty-argument SerializableChunkData constructor (the eighteen
    // below plus two NeoForge-specific NBT slots) and marks this vanilla-shaped
    // eighteen-argument one @Deprecated as a delegating shim; the loom/Mojang artifact
    // that :common compiles against carries neither. WDL uses the vanilla constructor
    // on purpose for cross-loader parity, and the shim still writes correct vanilla
    // chunk NBT, so suppressing DEPRECATION is the NeoForge-only cost of that choice.
    // The deprecation is plain, not forRemoval; if NeoForge ever drops the shim this
    // call stops compiling, which is the early warning these tests exist to give.
    //
    // The eighteen arguments mirror ChunkStorable.toNbt with an empty chunk. Even with
    // no sections, write() builds the biome codec and dereferences the registry, so it
    // has to be the real one the server loaded, not a stub. carvingMask is null for a
    // fully generated chunk; kotlinc reads that @Nullable record component as non-null,
    // the same blind spot ChunkStorable suppresses.
    @Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS", "DEPRECATION")
    private fun writeEmptyFullChunkNbt(server: MinecraftServer): CompoundTag {
        val data =
            SerializableChunkData(
                server.registryAccess().lookupOrThrow(Registries.BIOME),
                ChunkPos(0, 0),
                -4, // minSectionY (overworld floor)
                0L, // lastUpdateTime
                0L, // inhabitedTime
                ChunkStatus.FULL,
                null, // blendingData
                null, // belowZeroRetrogen
                UpgradeData.EMPTY,
                null as LongArray?, // carvingMask: null for a full chunk
                emptyMap(), // heightmaps
                ChunkAccess.PackedTicks(emptyList(), emptyList()),
                arrayOf<ShortList>(), // postProcessingSections
                false, // lightCorrect
                emptyList(), // sectionData
                emptyList(), // entities
                emptyList(), // blockEntities
                CompoundTag(), // structureData
            )
        return data.write()
    }
}
