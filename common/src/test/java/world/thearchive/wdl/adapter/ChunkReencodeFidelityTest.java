package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.findByPosOrNull;

import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.ChunkCodecImpl;
import world.thearchive.wdl.testsupport.SyntheticChunks;
import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * Re-capture fidelity: a re-encode reads live client state, so encoding a chunk whose
 * block-entity set has changed yields a tag that reflects the change. A populated client-held block entity
 * survives the re-encode (no regression to empty), a changed one is reflected, and a removed one is
 * gone from the re-encoded tag. Block-state container fidelity is the separate {@link ChunkRoundTripTest}.
 */
class ChunkReencodeFidelityTest {
    private final ChunkCodec codec = new ChunkCodecImpl();

    /** A sign block entity in saved form carrying a client-held text field a re-encode must preserve. */
    private static CompoundTag sign(int x, int y, int z, String text) {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", "minecraft:sign");
        tag.putInt("x", x);
        tag.putInt("y", y);
        tag.putInt("z", z);
        tag.putString("wdl_test_text", text);
        return tag;
    }

    @Test
    void aPopulatedClientHeldBlockEntitySurvivesReEncode() {
        RegistryAccess.Frozen reg = TestRegistries.frozen();

        CompoundTag tag = codec.encode(
                SyntheticChunks.fullWithBlockEntities(reg, false, List.of(sign(2, 64, 2, "hello"))), reg, false);

        CompoundTag be = findByPosOrNull(tag, 2, 64, 2);
        assertNotNull(be, "the captured sign block entity is present in the encoded tag");
        assertEquals("hello", be.getStringOr("wdl_test_text", ""),
                "its client-held data survives the re-encode (no regression to empty)");
    }

    @Test
    void reEncodeReflectsAnEditedBlockEntity() {
        RegistryAccess.Frozen reg = TestRegistries.frozen();

        CompoundTag before = codec.encode(
                SyntheticChunks.fullWithBlockEntities(reg, false, List.of(sign(2, 64, 2, "hello"))), reg, false);
        CompoundTag after = codec.encode(
                SyntheticChunks.fullWithBlockEntities(reg, false, List.of(sign(2, 64, 2, "world"))), reg, false);

        assertEquals("hello", findByPosOrNull(before, 2, 64, 2).getStringOr("wdl_test_text", ""));
        assertEquals("world", findByPosOrNull(after, 2, 64, 2).getStringOr("wdl_test_text", ""),
                "re-encoding the changed chunk reflects the edited block-entity data");
    }

    @Test
    void aRemovedBlockEntityIsGoneFromTheReEncodedTag() {
        RegistryAccess.Frozen reg = TestRegistries.frozen();

        CompoundTag withSign = codec.encode(
                SyntheticChunks.fullWithBlockEntities(reg, false, List.of(sign(2, 64, 2, "hello"))), reg, false);
        CompoundTag withoutSign = codec.encode(
                SyntheticChunks.fullWithBlockEntities(reg, false, List.of()), reg, false);

        assertNotNull(findByPosOrNull(withSign, 2, 64, 2), "captured while present");
        assertNull(findByPosOrNull(withoutSign, 2, 64, 2),
                "after removal the re-encode drops the block entity, leaving no ghost NBT");
    }
}
