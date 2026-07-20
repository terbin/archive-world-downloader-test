package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.blockEntity;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.chunkTagWith;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.findByPos;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

/**
 * The headless guard for the resume chunk read-merge: {@link ChunkMerge} carries forward every
 * interaction-captured datum (a block container's {@code "Items"}, a lectern's {@code "Book"}/{@code "Page"}, a
 * jukebox disc's {@code "RecordItem"}, a beehive's {@code "bees"}) from the on-disk chunk into a freshly
 * re-captured one, preferring non-empty so a re-walk live-updates the terrain without wiping a chest the prior
 * session opened. Pure {@code CompoundTag} in/out, band-agnostic over the post-1.18 {@code "block_entities"}
 * layout, matched by {@code x/y/z}.
 */
class ChunkMergeTest {
    private static CompoundTag chest(int x, int y, int z, String... itemIds) {
        CompoundTag blockEntity = blockEntity("minecraft:chest", x, y, z);
        if (itemIds.length > 0) {
            ListTag items = new ListTag();
            for (String id : itemIds) {
                CompoundTag item = new CompoundTag();
                item.putString("id", id);
                item.putInt("count", 1);
                items.add(item);
            }
            blockEntity.put("Items", items);
        }
        return blockEntity;
    }

    private static CompoundTag barrel(int x, int y, int z, String... itemIds) {
        CompoundTag blockEntity = blockEntity("minecraft:barrel", x, y, z);
        if (itemIds.length > 0) {
            ListTag items = new ListTag();
            for (String id : itemIds) {
                CompoundTag item = new CompoundTag();
                item.putString("id", id);
                item.putInt("count", 1);
                items.add(item);
            }
            blockEntity.put("Items", items);
        }
        return blockEntity;
    }

    private static CompoundTag lectern(int x, int y, int z, boolean withBook, int page) {
        CompoundTag blockEntity = blockEntity("minecraft:lectern", x, y, z);
        if (withBook) {
            CompoundTag book = new CompoundTag();
            book.putString("id", "minecraft:written_book");
            blockEntity.put("Book", book);
            blockEntity.putInt("Page", page);
        }
        return blockEntity;
    }

    private static int itemCount(CompoundTag blockEntity) {
        return blockEntity.get("Items") instanceof ListTag items ? items.size() : 0;
    }

    private static CompoundTag jukebox(int x, int y, int z) {
        return blockEntity("minecraft:jukebox", x, y, z);
    }

    private static CompoundTag jukeboxWithDisc(int x, int y, int z, String discId, long ticks) {
        CompoundTag blockEntity = jukebox(x, y, z);
        CompoundTag record = new CompoundTag();
        record.putString("id", discId);
        record.putInt("count", 1);
        blockEntity.put("RecordItem", record);
        blockEntity.putLong("ticks_since_song_started", ticks);
        return blockEntity;
    }

    private static CompoundTag beehive(int x, int y, int z) {
        return blockEntity("minecraft:beehive", x, y, z);
    }

    private static CompoundTag beehiveWithBees(int x, int y, int z, int beeCount) {
        CompoundTag blockEntity = beehive(x, y, z);
        ListTag bees = new ListTag();
        for (int i = 0; i < beeCount; i++) {
            bees.add(new CompoundTag());
        }
        blockEntity.put("bees", bees);
        return blockEntity;
    }

    private static String discId(CompoundTag blockEntity) {
        return blockEntity.get("RecordItem") instanceof CompoundTag record ? record.getStringOr("id", "") : "";
    }

    private static int beeCount(CompoundTag blockEntity) {
        return blockEntity.get("bees") instanceof ListTag bees ? bees.size() : 0;
    }

    @Test
    void anEmptyFreshChestCarriesForwardTheOnDiskContents() {
        CompoundTag onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond", "minecraft:gold_ingot"));
        CompoundTag fresh = chunkTagWith(chest(10, 70, 20)); // re-walked, never re-opened: empty

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "one container carried forward");
        assertEquals(2, itemCount(findByPos(fresh, 10, 70, 20)), "the prior contents survive the re-walk");
    }

    @Test
    void aRecapturedRichChestKeepsTheFresherContents() {
        CompoundTag onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:dirt"));
        CompoundTag fresh = chunkTagWith(chest(10, 70, 20, "minecraft:diamond", "minecraft:emerald"));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "fresh is already rich, nothing carried back");
        assertEquals(2, itemCount(findByPos(fresh, 10, 70, 20)), "the fresher capture wins");
    }

    @Test
    void freshTerrainIsAuthoritativeForBlockEntitiesRemovedSinceThePriorSession() {
        CompoundTag onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond"));
        CompoundTag fresh = chunkTagWith(); // the chest was broken since; fresh terrain has no block entity

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks);
        assertTrue(((ListTag) fresh.get("block_entities")).isEmpty(), "a removed container is not resurrected");
    }

    @Test
    void aLecternBookAndPageCarryForwardWhenFreshHasNone() {
        CompoundTag onDisk = chunkTagWith(lectern(5, 64, 5, true, 7));
        CompoundTag fresh = chunkTagWith(lectern(5, 64, 5, false, 0));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks);
        CompoundTag merged = findByPos(fresh, 5, 64, 5);
        assertTrue(merged.get("Book") instanceof CompoundTag, "the prior book survives");
        assertEquals(7, merged.getIntOr("Page", -1), "and its page");
    }

    @Test
    void aJukeboxDiscAndItsTickCarryForwardWhenFreshHasNone() {
        CompoundTag onDisk = chunkTagWith(jukeboxWithDisc(3, 65, 4, "minecraft:music_disc_cat", 40L));
        CompoundTag fresh = chunkTagWith(jukebox(3, 65, 4)); // re-walked, never re-interacted: no disc client-side

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "one jukebox disc carried forward");
        CompoundTag merged = findByPos(fresh, 3, 65, 4);
        assertEquals("minecraft:music_disc_cat", discId(merged), "the prior disc survives the re-walk");
        assertEquals(40L, merged.getLongOr("ticks_since_song_started", -1L), "and its song-start tick sidecar");
    }

    @Test
    void aReInsertedJukeboxDiscKeepsTheFresherDisc() {
        CompoundTag onDisk = chunkTagWith(jukeboxWithDisc(3, 65, 4, "minecraft:music_disc_cat", 0L));
        CompoundTag fresh = chunkTagWith(jukeboxWithDisc(3, 65, 4, "minecraft:music_disc_13", 0L));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "a single-slot jukebox has no sibling to clobber; the fresher disc wins");
        assertEquals("minecraft:music_disc_13", discId(findByPos(fresh, 3, 65, 4)), "the re-inserted disc is kept");
    }

    @Test
    void aTypeChangedJukeboxDiscIsNotGhostedIntoTheReplacementChest() {
        CompoundTag onDisk = chunkTagWith(jukeboxWithDisc(3, 65, 4, "minecraft:music_disc_cat", 0L));
        CompoundTag fresh = chunkTagWith(chest(3, 65, 4)); // a chest now stands where the jukebox was

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "the disc must not ghost into a chest at the same position");
        assertFalse(findByPos(fresh, 3, 65, 4).get("RecordItem") instanceof CompoundTag,
                "the replacement chest has no disc");
    }

    @Test
    void aBeehiveOccupantsCarryForwardWhenFreshHasNone() {
        CompoundTag onDisk = chunkTagWith(beehiveWithBees(8, 72, 1, 3));
        CompoundTag fresh = chunkTagWith(beehive(8, 72, 1)); // re-walked: the client carries no occupants

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "one beehive's occupants carried forward");
        assertEquals(3, beeCount(findByPos(fresh, 8, 72, 1)), "the prior bees survive the re-walk");
    }

    @Test
    void aRePlacedBeehiveKeepsTheFresherOccupants() {
        CompoundTag onDisk = chunkTagWith(beehiveWithBees(8, 72, 1, 3));
        CompoundTag fresh = chunkTagWith(beehiveWithBees(8, 72, 1, 1)); // a populated hive placed this session

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "the atomically captured fresh occupants win; no partial-list clobber");
        assertEquals(1, beeCount(findByPos(fresh, 8, 72, 1)), "the re-placed hive's occupants are kept");
    }

    @Test
    void anEmptyDiskBeesListIsNotCarried() {
        // present-but-empty "bees" is vanilla's emptied-hive state, distinct from the key being absent
        CompoundTag onDisk = chunkTagWith(beehiveWithBees(2, 64, 2, 0));
        CompoundTag fresh = chunkTagWith(beehive(2, 64, 2));

        assertEquals(0, ChunkMerge.merge(onDisk, fresh), "an empty disk bees list is not carried");
        assertEquals(0, beeCount(findByPos(fresh, 2, 64, 2)), "the re-walked hive stays empty");
    }

    @Test
    void bothEmptyStaysEmptyAndCountsNothing() {
        CompoundTag onDisk = chunkTagWith(chest(1, 64, 1));
        CompoundTag fresh = chunkTagWith(chest(1, 64, 1));

        assertEquals(0, ChunkMerge.merge(onDisk, fresh));
        assertFalse(findByPos(fresh, 1, 64, 1).get("Items") instanceof ListTag list && !list.isEmpty());
    }

    @Test
    void onlyTheMatchingPositionCarriesForward() {
        CompoundTag onDisk = chunkTagWith(
                chest(1, 64, 1, "minecraft:diamond"),
                chest(2, 64, 2, "minecraft:gold_ingot"));
        CompoundTag fresh = chunkTagWith(chest(1, 64, 1), chest(2, 64, 2, "minecraft:emerald"));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "only the empty re-captured chest carries forward");
        assertEquals(1, itemCount(findByPos(fresh, 1, 64, 1)), "the prior diamond carried back");
        assertEquals(1, itemCount(findByPos(fresh, 2, 64, 2)), "the rich one kept its fresh emerald");
    }

    @Test
    void aTypeChangedContainerIsNewAndEmptyNotGhosted() {
        CompoundTag onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond", "minecraft:gold_ingot"));
        CompoundTag fresh = chunkTagWith(barrel(10, 70, 20)); // a barrel now stands where the chest was

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "the chest's items must not ghost into a barrel at the same position");
        assertFalse(findByPos(fresh, 10, 70, 20).get("Items") instanceof ListTag list && !list.isEmpty(),
                "the replacement barrel stays empty, not the chest's 27 slots");
    }

    @Test
    void aTypeChangedLecternBookIsNotGhostedIntoTheReplacementChest() {
        CompoundTag onDisk = chunkTagWith(lectern(5, 64, 5, true, 7));
        CompoundTag fresh = chunkTagWith(chest(5, 64, 5)); // a chest now stands where the lectern was

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "the lectern's book must not ghost into a chest at the same position");
        assertFalse(findByPos(fresh, 5, 64, 5).get("Book") instanceof CompoundTag, "the replacement chest has no book");
    }

    @Test
    void aRevisitReflectsPlacedBlockEntitiesAndCarriesTheSurvivingContainerForward() {
        // A revisit re-flush drives the merge from the fresh capture: a barrel placed since the first flush is
        // present (the change lands), and the chest that survived carries its earlier-saved contents forward.
        CompoundTag onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond"));
        CompoundTag fresh = chunkTagWith(chest(10, 70, 20), barrel(11, 70, 20));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "only the surviving chest carries forward");
        assertEquals(1, itemCount(findByPos(fresh, 10, 70, 20)), "the chest keeps its earlier-saved diamond");
        assertFalse(findByPos(fresh, 11, 70, 20).get("Items") instanceof ListTag list && !list.isEmpty(),
                "the newly placed barrel is present and empty (the revisit change is reflected)");
    }

    @Test
    void aChunkWithNoFreshBlockEntitiesDoesNothing() {
        CompoundTag onDisk = chunkTagWith(chest(1, 64, 1, "minecraft:diamond"));
        CompoundTag fresh = new CompoundTag(); // no block_entities key at all

        assertEquals(0, ChunkMerge.merge(onDisk, fresh));
    }

    @Test
    void hasCapturedContentRecognizesFilledContainerAndLecternBook() {
        assertTrue(ChunkMerge.hasCapturedContent(chest(0, 0, 0, "minecraft:diamond")), "a filled chest is content");
        assertTrue(ChunkMerge.hasCapturedContent(lectern(0, 0, 0, true, 3)), "a lectern with a book is content");
    }

    @Test
    void hasCapturedContentRejectsEmptyContainerOrBooklessLectern() {
        assertFalse(ChunkMerge.hasCapturedContent(chest(0, 0, 0)), "an empty chest is not content");
        assertFalse(ChunkMerge.hasCapturedContent(lectern(0, 0, 0, false, 0)), "a bookless lectern is not content");
    }

    @Test
    void hasCapturedContentRecognizesJukeboxDiscAndBeehiveBees() {
        assertTrue(ChunkMerge.hasCapturedContent(jukeboxWithDisc(0, 0, 0, "minecraft:music_disc_cat", 0L)),
                "a jukebox with a disc is content");
        assertTrue(ChunkMerge.hasCapturedContent(beehiveWithBees(0, 0, 0, 2)), "a beehive with bees is content");
    }

    @Test
    void hasCapturedContentRejectsEmptyJukeboxOrBeehive() {
        assertFalse(ChunkMerge.hasCapturedContent(jukebox(0, 0, 0)), "an empty jukebox is not content");
        assertFalse(ChunkMerge.hasCapturedContent(beehive(0, 0, 0)), "an empty beehive is not content");
        assertFalse(ChunkMerge.hasCapturedContent(beehiveWithBees(0, 0, 0, 0)),
                "a beehive whose bees list is present but empty is not content");
    }
}
