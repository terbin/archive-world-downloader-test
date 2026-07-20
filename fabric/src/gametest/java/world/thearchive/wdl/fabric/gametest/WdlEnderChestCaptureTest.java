package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

/**
 * Ender-chest container axis: an ender chest binds to the PLAYER's global ender inventory, not the block, so
 * the contents merge into level.dat's {@code Player.EnderItems} rather than a chunk block entity. The client
 * does not know its ender contents until it opens an ender chest (the menu syncs them), so the open is
 * load-bearing: the player's ender inventory is filled server-side, the drive opens the chest to sync and bind
 * it, and the planted item must appear in the captured {@code Player.EnderItems}.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlEnderChestCaptureTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();

            BlockPos stand = context.computeOnClient(client -> client.player.blockPosition());
            BlockPos enderChest = new BlockPos(stand.getX(), stand.getY(), stand.getZ() + 2);
            String at = enderChest.getX() + " " + enderChest.getY() + " " + enderChest.getZ();
            server.runCommand("setblock " + at + " minecraft:ender_chest[facing=north]");
            server.runCommand("item replace entity @a enderchest.0 with minecraft:diamond 7");
            context.waitFor(client -> client.level.getBlockEntity(enderChest) instanceof EnderChestBlockEntity);

            ContainerDriver.aimEyesAt(context, ContainerDriver.center(enderChest));
            ContainerDriver.awaitCrosshair(context, client -> ContainerDriver.isLookingAt(client, enderChest),
                    "ender chest " + enderChest);

            CaptureDriver run = CaptureDriver.start(context,
                    new DownloadTarget("wdl-ender-chest", "wdl-ender-chest", DownloadMode.NEW), WdlConfig.DEFAULTS);
            run.tick(5);
            context.runOnClient(client -> {
                client.gameRenderer.pick(1.0f);
                Check.that(ContainerDriver.isLookingAt(client, enderChest),
                        "crosshair drifted off the ender chest before opening: " + client.hitResult);
                client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, (BlockHitResult) client.hitResult);
            });
            ContainerDriver.awaitMenuSlotItem(context, run, Items.DIAMOND);
            run.tick(5);

            Check.that(run.isCaptured(captured -> captured.enderCaptured()),
                    "opening the ender chest did not set the captured-set ender flag");
            Check.that(!run.isCaptured(captured -> captured.containsBlock(enderChest.asLong())),
                    "the ender chest was folded into the block captured-set (it must be the shared flag)");

            Path saveRoot = run.stopAndAwaitSave();

            CompoundTag player = CaptureReadback.levelData(saveRoot).getCompoundOrEmpty("Player");
            List<String> enderItems = player.getListOrEmpty("EnderItems").compoundStream()
                    .map(item -> item.getString("id").orElse("?"))
                    .toList();
            Check.that(enderItems.contains("minecraft:diamond"),
                    "the planted item is absent from the captured Player.EnderItems: " + enderItems);
        }
    }
}
