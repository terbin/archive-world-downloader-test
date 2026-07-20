package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

/**
 * Entity-borne container axis: a chest minecart's contents reach the {@code entities/} region only when the
 * player opens it. Like a block container, the vehicle's {@code Items} never arrive in a spawn or chunk packet
 * over a connection; they sync into the open menu's slots, so the capture must drive the open to bind (on the
 * entity's UUID) and record them, and the merge folds them onto the matching entity tag. The minecart itself
 * is captured through the same prime/packet path the entity axis proves, so a present item asserts the
 * entity-borne open reached disk.
 *
 * <p>The bind in {@code LiveCaptureSession.captureOpenContainer} reads {@code Minecraft.hitResult} the instant
 * the menu appears (an {@code EntityHitResult} for a vehicle), and the camera freezes once a screen is open,
 * so the drive aims at the minecart, confirms the crosshair is on it, and only then interacts.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlEntityContainerCaptureTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();

            BlockPos stand = context.computeOnClient(client -> client.player.blockPosition());
            double cartX = stand.getX() + 0.5;
            double cartY = stand.getY();
            double cartZ = stand.getZ() + 2 + 0.5;
            server.runCommand("summon minecraft:chest_minecart " + cartX + " " + cartY + " " + cartZ);
            server.runCommand("item replace entity @e[type=minecraft:chest_minecart,limit=1] container.0 "
                    + "with minecraft:diamond 7");
            context.waitFor(client -> client.level.getEntities((Entity) null,
                    client.player.getBoundingBox().inflate(8)).stream().anyMatch(ContainerEntity.class::isInstance));

            Vec3 cartCenter = new Vec3(cartX, cartY + 0.35, cartZ);
            ContainerDriver.aimEyesAt(context, cartCenter);
            ContainerDriver.awaitCrosshair(context, WdlEntityContainerCaptureTest::isLookingAtVehicle,
                    "chest minecart");
            ChunkPos cartChunk = context
                    .computeOnClient(client -> ((EntityHitResult) client.hitResult).getEntity().chunkPosition());
            UUID cartId = context
                    .computeOnClient(client -> ((EntityHitResult) client.hitResult).getEntity().getUUID());

            CaptureDriver run = CaptureDriver.start(context,
                    new DownloadTarget("wdl-entity-container", "wdl-entity-container", DownloadMode.NEW),
                    WdlConfig.DEFAULTS);
            run.tick(5);

            context.runOnClient(client -> {
                client.gameRenderer.pick(1.0f);
                Check.that(isLookingAtVehicle(client),
                        "crosshair drifted off the chest minecart before opening: " + client.hitResult);
                EntityHitResult hit = (EntityHitResult) client.hitResult;
                Entity vehicle = hit.getEntity();
                InteractionResult result = client.gameMode.interactAt(client.player, vehicle, hit,
                        InteractionHand.MAIN_HAND);
                if (!result.consumesAction()) {
                    client.gameMode.interact(client.player, vehicle, InteractionHand.MAIN_HAND);
                }
            });
            ContainerDriver.awaitMenuSlotItem(context, run, Items.DIAMOND);
            run.tick(5);

            Check.that(run.isCaptured(captured -> captured.containsEntity(cartId)),
                    "opening the chest minecart did not enter its UUID into the captured-set: " + cartId);

            Path saveRoot = run.stopAndAwaitSave();

            CompoundTag entityChunk = CaptureReadback.readEntityChunk(saveRoot, cartChunk)
                    .orElseThrow(() -> new AssertionError("entity chunk " + cartChunk + " is missing from the save"));
            List<String> cartItems = CaptureReadback.entities(entityChunk).stream()
                    .filter(entity -> entity.getString("id").orElse("").equals("minecraft:chest_minecart"))
                    .findFirst()
                    .map(CaptureReadback::itemIds)
                    .orElseThrow(() -> new AssertionError("the chest minecart is absent from the entities region: "
                            + CaptureReadback.entities(entityChunk).stream()
                                    .map(entity -> entity.getString("id").orElse("?")).toList()));
            Check.that(cartItems.contains("minecraft:diamond"),
                    "the opened chest minecart's planted item is absent from its captured Items: " + cartItems);
        }
    }

    /** Whether the client's crosshair is resolved onto a container vehicle (the entity-bind precondition). */
    private static boolean isLookingAtVehicle(Minecraft client) {
        return client.hitResult instanceof EntityHitResult entityHit
                && entityHit.getType() == HitResult.Type.ENTITY
                && entityHit.getEntity() instanceof ContainerEntity;
    }
}
