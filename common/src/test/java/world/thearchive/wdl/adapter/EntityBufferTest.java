package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * The headless guard for the per-tick entity accumulation buffer: entities are keyed by UUID so re-seeing one
 * in a new chunk re-homes it (the write-time dedup, within-session), and chunks drain independently
 * so the buffer stays bounded as the player roams (it is the entity analog of the keep-hot chunk buffer).
 */
class EntityBufferTest {
    private static final UUID UUID_A = new UUID(0, 1);
    private static final UUID UUID_B = new UUID(0, 2);

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.frozen(); // ChunkPos static init needs the vanilla bootstrap (SharedConstants)
    }

    private static CompoundTag tag(String marker) {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", marker);
        return tag;
    }

    @Test
    void accumulatedEntitiesDrainByChunk() {
        EntityBuffer buffer = new EntityBuffer();
        buffer.accumulate(UUID_A, new ChunkPos(0, 0), tag("a"));
        buffer.accumulate(UUID_B, new ChunkPos(0, 0), tag("b"));

        List<CompoundTag> drained = buffer.drainChunk(new ChunkPos(0, 0));

        assertEquals(2, drained.size());
        assertTrue(buffer.isEmpty(), "the chunk drained completely");
    }

    @Test
    void reSeeingAnEntityInNewChunkReHomesItAndDropsTheStaleCopy() {
        EntityBuffer buffer = new EntityBuffer();
        buffer.accumulate(UUID_A, new ChunkPos(0, 0), tag("old"));
        buffer.accumulate(UUID_A, new ChunkPos(5, 5), tag("new")); // it walked into a new chunk

        assertTrue(buffer.drainChunk(new ChunkPos(0, 0)).isEmpty(), "the stale copy is gone from the old chunk");
        List<CompoundTag> current = buffer.drainChunk(new ChunkPos(5, 5));
        assertEquals(1, current.size(), "exactly one copy, in the newest chunk");
        assertEquals("new", current.get(0).getStringOr("id", ""));
    }

    @Test
    void chunkOfReportsTheCurrentChunkForTheNewOrMovedCheck() {
        EntityBuffer buffer = new EntityBuffer();
        assertNull(buffer.chunkOf(UUID_A), "an unseen entity has no chunk");
        buffer.accumulate(UUID_A, new ChunkPos(3, 4), tag("a"));
        assertEquals(new ChunkPos(3, 4), buffer.chunkOf(UUID_A));
    }

    @Test
    void bufferedChunksListsEveryChunkHoldingEntities() {
        EntityBuffer buffer = new EntityBuffer();
        buffer.accumulate(UUID_A, new ChunkPos(0, 0), tag("a"));
        buffer.accumulate(UUID_B, new ChunkPos(1, 1), tag("b"));

        assertEquals(Set.of(new ChunkPos(0, 0), new ChunkPos(1, 1)), buffer.bufferedChunks());
    }

    @Test
    void drainingAnEmptyChunkYieldsNothing() {
        EntityBuffer buffer = new EntityBuffer();
        assertTrue(buffer.drainChunk(new ChunkPos(9, 9)).isEmpty());
    }
}
