package com.nullandkale.nullspace.gameplay.pads;

import com.nullandkale.nullspace.content.machine.PadComputerBlock;
import com.nullandkale.nullspace.core.operations.NotReady;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.dev.ReferenceShip;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.travel.MoveTestState;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelPackets;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.render.effects.PreviewRenderer;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.SharedClientWorld;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestPlayers;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.ui.screen.TravelScreen;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import net.fabricmc.fabric.api.client.gametest.v1.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.client.Screenshot;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.phys.BlockHitResult;

import com.mojang.blaze3d.platform.InputConstants;
import io.netty.channel.embedded.EmbeddedChannel;

/**
 * Place from outside the ring, exercise real typed preview UI, then carry live furnaces through
 * quarantine.
 */
public final class PadPreviewClientGameTest implements FabricClientGameTest, SharedClientWorld.Shares
{
    private static void choose(ClientGameTestContext ctx, int index)
    {
        if (ctx.computeOnClient(c -> c.gui.screen() instanceof TerminalScreen t && t.shipController()))
        {
            ShipControlTestUi.action(ctx, index == 1 ? ShipControl.Action.LAUNCH : ShipControl.Action.LAND);
            return;
        }
        ctx.runOnClient(c ->
        {
            var t = (TerminalScreen) c.gui.screen();
            if (t.shipController())
                throw new AssertionError("Controller actions are handled before this callback");
            int target = new int[]{5, 0, 1, 2, 3, 4, 7, 6}[index];
            for (int i = 0; i < 12 && t.selection() != target; i++)
                t.keyPressed(new KeyEvent(InputConstants.KEY_DOWN, 0, 0));
            if (t.selection() != target)
                throw new AssertionError("Menu entry missing: " + index);
            t.keyPressed(new KeyEvent(InputConstants.KEY_RETURN, 0, 0));
        });
    }

    private static CompoundTag furnace(ServerLevel level, BlockPos at)
    {
        return ((AbstractFurnaceBlockEntity) level.getBlockEntity(at)).saveWithoutMetadata(level.registryAccess());
    }

    @Override
    public void runTest(ClientGameTestContext ctx)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(ctx))
        {
            // Ground of its own: the world is shared with other test classes.
            var base = world.getServer().computeOnServer(server -> TestPlaces.ground(server, -60).offset(100, 0, 100));
            var control = base.offset(-1, 1, 3);
            var support = control.below();
            var helm = base.offset(6, 3, 3);
            var failureHook = TravelService.failureInjector;
            var guard = new ServerPlayer[1];
            var channel = new EmbeddedChannel[1];
            var connection = new Connection[1];
            try
            {
                world.getServer().runOnServer(server ->
                {
                    var level = server.overworld();
                    ReferenceShip.build(level, base);
                    level.setBlock(control, Blocks.AIR.defaultBlockState(), 18);
                    level.setBlock(base.offset(-3, 0, 3), Blocks.COBBLESTONE.defaultBlockState(), 18);
                    var p = world.getConnection().getServerPlayer();
                    p.setGameMode(GameType.SURVIVAL);
                    p.teleportTo(level, base.getX() - 2.5, base.getY() + 1, base.getZ() + 3.5, Set.of(), -90, 40, true);
                    p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(PadComputers.BLOCK));
                    p.inventoryMenu.broadcastChanges();
                });
                ClientWaits.teleported(world);
                ClientWaits.chunksRendered(world.getConnection());
                ClientWaits.waitFor(ctx, c -> c.player != null && c.player.getMainHandItem().is(PadComputers.BLOCK.asItem()));
                ctx.getInput().lookAt(support);
                ClientWaits.waitFor(ctx, c -> c.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(support) && hit.getDirection() == Direction.UP);
                ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
                ClientWaits.waitFor(world.getServer(), server -> server.overworld().getBlockState(control).is(PadComputers.BLOCK));
                world.getServer().runOnServer(server ->
                {
                    var state = server.overworld().getBlockState(control);
                    if (state.getValue(PadComputerBlock.FACING) != Direction.WEST)
                        throw new AssertionError("Outside placement must exercise an outward-facing controller");
                    var p = world.getConnection().getServerPlayer();
                    p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                    p.inventoryMenu.broadcastChanges();
                });
                ClientWaits.waitFor(ctx, c -> c.player.getMainHandItem().isEmpty());
                ctx.getInput().lookAt(control);
                ClientWaits.waitFor(ctx, c -> c.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(control));
                ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
                ClientWaits.terminal(ctx);
                choose(ctx, 3);
                ClientWaits.waitFor(ctx, c -> PreviewRenderer.count(false) == 100);
                choose(ctx, 4);
                ClientWaits.waitFor(ctx, c -> PreviewRenderer.count(true) > 100);
                ctx.runOnClient(c -> c.gui.screen().onClose());
                ctx.getInput().lookAt(base.offset(3, 3, 3));
                ClientWaits.rendered(ctx);
                var visible = new AtomicInteger(-1);
                ctx.runOnClient(c -> Screenshot.takeScreenshot(c.gameRenderer.mainRenderTarget(), image ->
                {
                    try
                    {
                        int cyan = 0;
                        for (int y = 0; y < image.getHeight(); y++)
                            for (int x = 0; x < image.getWidth(); x++)
                            {
                                int color = image.getPixel(x, y);
                                if ((color >> 16 & 255) < 110 && (color >> 8 & 255) > 150 && (color & 255) > 160)
                                    cyan++;
                            }
                        visible.set(cyan);
                    }
                    finally
                    {
                        image.close();
                    }
                }));
                ClientWaits.waitFor(ctx, c -> visible.get() >= 0);
                if (visible.get() < 30)
                    throw new AssertionError("Pad preview must draw visible cyan geometry, got " + visible.get() + " pixels");
                ctx.takeScreenshot("nullspace-pad-and-ship-preview");
                var count = new int[1];
                var alpha = new double[1];
                ctx.runOnClient(c ->
                {
                    count[0] = PreviewRenderer.count(true);
                    alpha[0] = PreviewRenderer.alpha(true);
                });
                world.getServer().runOnServer(server -> server.overworld().setBlock(base.offset(7, 3, 4), Blocks.GOLD_BLOCK.defaultBlockState(), 18));
                ClientWaits.waitFor(ctx, c -> PreviewRenderer.count(true) == count[0] + 1);
                // The fade runs on real time: refreshed geometry must carry on from where it was, never back at the start.
                ctx.runOnClient(c ->
                {
                    if (PreviewRenderer.alpha(true) > alpha[0])
                        throw new AssertionError("Refreshing geometry must not restart the 30-second fade: " + PreviewRenderer.alpha(true) + " after " + alpha[0]);
                });
                world.getServer().runOnServer(server -> server.overworld().setBlock(base.offset(7, 3, 4), Blocks.AIR.defaultBlockState(), 18));
                ClientWaits.waitFor(ctx, c -> PreviewRenderer.count(true) == count[0]);
                ctx.getInput().lookAt(control);
                ClientWaits.waitFor(ctx, c -> c.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(control));
                ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
                ClientWaits.terminal(ctx);
                choose(ctx, 3);
                ClientWaits.waitFor(ctx, c -> PreviewRenderer.count(false) == 0 && PreviewRenderer.count(true) > 0);
                choose(ctx, 4);
                ClientWaits.waitFor(ctx, c -> PreviewRenderer.count(true) == 0);
                ctx.runOnClient(c ->
                {
                    PreviewRenderer.accept(new BuildPreviews.Preview(UUID.randomUUID(), control, c.level.dimension().identifier().toString(), true, 2, new long[]{helm.asLong()}));
                    if (PreviewRenderer.count(true) != 1 || PreviewRenderer.alpha(true) <= 0 || PreviewRenderer.alpha(true) > .004)
                        throw new AssertionError("A near-expiry preview must retain only its remaining fade");
                });
                // Expired overlays disappear without another server packet: wait for the remaining fade to run out.
                ClientWaits.waitFor(ctx, c -> PreviewRenderer.count(true) == 0 && PreviewRenderer.alpha(true) == 0);
                ClientWaits.withoutOverlay(ctx);
                ctx.runOnClient(c ->
                {
                    var t = (TerminalScreen) c.gui.screen();
                    ShipControlTestUi.click(t, 8, 5);
                    t.keyPressed(new KeyEvent(InputConstants.KEY_A, 0, InputConstants.MOD_CONTROL));
                    c.keyboardHandler.textInput(c.getWindow().handle(), "Survival Pad");
                });
                choose(ctx, 2);
                ClientWaits.waitFor(ctx, c -> c.gui.screen() instanceof TerminalScreen t && t.status().startsWith("Registered Survival Pad"));
                ctx.runOnClient(c -> c.gui.screen().onClose());
                var furnacePositions = List.of(base.offset(1, 3, 6), base.offset(2, 3, 6), base.offset(4, 3, 6));
                var snapshots = new CompoundTag[3];
                world.getServer().runOnServer(server ->
                {
                    var level = server.overworld();
                    var blocks = List.of(Blocks.FURNACE, Blocks.BLAST_FURNACE, Blocks.SMOKER);
                    for (int i = 0; i < 3; i++)
                    {
                        var pos = furnacePositions.get(i);
                        level.setBlock(pos, blocks.get(i).defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
                        var furnace = (AbstractFurnaceBlockEntity) level.getBlockEntity(pos);
                        furnace.setItem(0, new ItemStack(i == 2 ? Items.BEEF : Items.IRON_ORE, 32));
                        furnace.setItem(1, new ItemStack(Items.COAL, 4));
                    }
                    var p = world.getConnection().getServerPlayer();
                    p.teleportTo(level, base.getX() + 4.5, base.getY() + 3, base.getZ() + 3.5, Set.of(), 0, 0, true);
                    var cookie = CommonListenerCookie.createInitial(TestPlayers.profile("furnace-guard"), false);
                    guard[0] = new ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation());
                    connection[0] = new Connection(PacketFlow.SERVERBOUND);
                    channel[0] = new EmbeddedChannel(connection[0]);
                    server.getPlayerList().placeNewPlayer(connection[0], guard[0], cookie);
                    guard[0].teleportTo(base.getX() + 3.5, base.getY() + 3, base.getZ() + 4.5);
                    TravelService.failureInjector = stage ->
                    {
                        failureHook.accept(stage);
                        if (stage.equals("PREPARED"))
                            for (int i = 0; i < 3; i++)
                                snapshots[i] = furnace(level, furnacePositions.get(i));
                    };
                });
                ClientWaits.teleported(world);
                ClientWaits.chunksRendered(world.getConnection());
                ClientWaits.waitFor(world.getServer(), server ->
                {
                    try
                    {
                        ShipService.preflight(server.overworld(), helm);
                        return furnace(server.overworld(), furnacePositions.getFirst()).getIntOr("lit_time_remaining", 0) > 0;
                    }
                    catch (NotReady loading)
                    {
                        return false;
                    }
                });
                world.getServer().runOnServer(server -> ShipService.open(world.getConnection().getServerPlayer(), helm, "Live furnace transfer test"));
                ClientWaits.terminal(ctx);
                choose(ctx, 1);
                ClientWaits.waitFor(ctx, c -> c.gui.screen() instanceof TravelScreen);
                var token = new UUID[1];
                world.getServer().runOnServer(server ->
                {
                    connection[0].flushChannel();
                    channel[0].runPendingTasks();
                    Object packet;
                    while ((packet = channel[0].readOutbound()) != null)
                        if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof TravelPackets.Progress progress && !progress.done())
                            token[0] = progress.id();
                    if (token[0] == null)
                        throw new AssertionError("Guard did not receive travel readiness token");
                    TravelService.ready(guard[0], new TravelPackets.Ready(token[0], false));
                });
                ClientWaits.waitFor(ctx, c -> c.level != null && c.level.dimension().equals(TravelService.SPACE));
                ClientWaits.waitFor(world.getServer(), server -> world.getConnection().getServerPlayer().level().dimension().equals(TravelService.SPACE));
                var target = new BlockPos[3];
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    var ship = WorldStore.get(server).at(p.level(), p.blockPosition());
                    var delta = WorldStore.pos(ship, "base").subtract(base.above());
                    for (int i = 0; i < 3; i++)
                    {
                        target[i] = furnacePositions.get(i).offset(delta);
                        if (snapshots[i] == null || !snapshots[i].equals(furnace(p.level(), target[i])))
                            throw new AssertionError("Furnace inventory/cooking/fuel state changed during transfer: " + i);
                    }
                    TravelService.failureInjector = failureHook;
                });
                // A quarantined arrival keeps its furnaces locked, and locked blocks do not tick: check the locks, then let a server tick pass, in which a
                // free furnace would have burned.
                long locked = world.getServer().computeOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    for (int i = 0; i < 3; i++)
                        if (!TransferLocks.locked(p.level(), target[i]))
                            throw new AssertionError("A quarantined furnace is not locked: " + i);
                    return (long) server.getTickCount();
                });
                ClientWaits.waitFor(world.getServer(), server -> server.getTickCount() > locked);
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    if (!TransferLocks.busy(p))
                        throw new AssertionError("Guard must keep arrival quarantined");
                    for (int i = 0; i < 3; i++)
                        if (!snapshots[i].equals(furnace(p.level(), target[i])))
                            throw new AssertionError("A quarantined furnace advanced: " + i);
                    TravelService.ready(guard[0], new TravelPackets.Ready(token[0], true));
                });
                ClientWaits.waitFor(ctx, c -> c.gui.screen() == null);
                world.getServer().runOnServer(server ->
                {
                    server.getPlayerList().remove(guard[0]);
                    guard[0] = null;
                    channel[0].close();
                });
                // Furnaces resume after arrival, burning on the server's next ticks once released.
                ClientWaits.waitFor(world.getServer(), server -> IntStream.range(0, 3).allMatch(i -> furnace(world.getConnection().getServerPlayer().level(), target[i]).getIntOr("lit_time_remaining", 0) < snapshots[i].getIntOr("lit_time_remaining", 0)));
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    ShipService.open(p, WorldStore.pos(WorldStore.get(server).at(p.level(), p.blockPosition()), "controller"), "Return furnace test");
                });
                ClientWaits.terminal(ctx);
                choose(ctx, 3);
                ClientWaits.waitFor(ctx, c -> c.level != null && c.level.dimension().equals(Level.OVERWORLD) && c.gui.screen() == null);
                world.getServer().runOnServer(server ->
                {
                    for (int i = 0; i < 3; i++)
                        if (!(server.overworld().getBlockEntity(MoveTestState.arrived(WorldStore.get(server).at(server.overworld(), world.getConnection().getServerPlayer().blockPosition()), helm, 3).apply(furnacePositions.get(i))) instanceof AbstractFurnaceBlockEntity))
                            throw new AssertionError("Furnace missing after round trip");
                });
            }
            finally
            {
                world.getServer().runOnServer(server ->
                {
                    TravelService.failureInjector = failureHook;
                    if (guard[0] != null)
                    {
                        server.getPlayerList().remove(guard[0]);
                        guard[0] = null;
                    }
                    if (channel[0] != null)
                        channel[0].close();
                });
            }
        }
        ClientTestEvidence.passed(getClass());
    }
}
