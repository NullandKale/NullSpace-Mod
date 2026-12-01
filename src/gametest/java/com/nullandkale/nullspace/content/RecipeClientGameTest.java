package com.nullandkale.nullspace.content;

import com.nullandkale.nullspace.content.machine.MachineMenus;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.dev.RecipeLab;
import com.nullandkale.nullspace.dev.ShipLab;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.pads.PadComputers;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.systems.SystemsConsole;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.MachineTestUi;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.testing.SurvivalCrafting;
import com.nullandkale.nullspace.ui.screen.MachineScreen;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;

import java.util.*;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.client.gui.screens.inventory.*;
import net.minecraft.core.*;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;

import com.mojang.blaze3d.platform.InputConstants;

/**
 * Real chest screens, a paid native crafting transaction, and a crafted powered ship round trip.
 */
public final class RecipeClientGameTest implements FabricClientGameTest
{
    @Override
    public void runTest(ClientGameTestContext context)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(context))
        {
            var gallery = world.getServer().computeOnServer(RecipeLab::ensure);
            var boardChest = gallery.chest(RecipeLab.RECIPES.indexOf("circuit_board"));
            world.getServer().runOnServer(server ->
            {
                var at = boardChest;
                var player = world.getConnection().getServerPlayer();
                player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                player.teleportTo(server.overworld(), at.getX() + .5, at.getY(), at.getZ() - 2.5, Set.of(), 0, 0, true);
            });
            ClientWaits.chunksRendered(world.getConnection());
            context.getInput().lookAt(boardChest);
            ClientWaits.waitFor(context, c -> c.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit && hit.getBlockPos().equals(boardChest), 100);
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof ContainerScreen, 200);
            context.runOnClient(c ->
            {
                var screen = (ContainerScreen) c.gui.screen();
                var menu = screen.getMenu();
                if (!menu.getSlot(RecipeLab.OUTPUT_SLOT).getItem().is(ModBlocks.CIRCUIT_BOARD) || menu.getSlot(RecipeLab.OUTPUT_SLOT).getItem().getCount() != 4)
                    throw new AssertionError("Recipe chest must show the real four-board output");
                if (!menu.getSlot(1).getItem().is(Items.COPPER_INGOT) || !menu.getSlot(2).getItem().is(Items.REDSTONE_TORCH) || !menu.getSlot(11).getItem().is(Items.OAK_PLANKS))
                    throw new AssertionError("Chest screen must show the 3x3 board pattern");
            });
            context.takeScreenshot("nullspace-recipe-chest");
            context.runOnClient(c -> c.player.closeContainer());
            ClientWaits.waitFor(context, c -> c.gui.screen() == null, 200);
            world.getServer().runOnServer(server ->
            {
                var player = world.getConnection().getServerPlayer();
                player.getInventory().clearContent();
                player.getInventory().add(new ItemStack(Items.COPPER_INGOT, 4));
                player.getInventory().add(new ItemStack(Items.REDSTONE_TORCH, 2));
                player.getInventory().add(new ItemStack(Items.REDSTONE, 2));
                player.getInventory().add(new ItemStack(Items.OAK_PLANKS));
                player.inventoryMenu.broadcastChanges();
            });
            context.getInput().lookAt(boardChest.offset(2, 0, 0));
            ClientWaits.waitFor(context, c -> c.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit && hit.getBlockPos().equals(boardChest.offset(2, 0, 0)), 100);
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof CraftingScreen, 200);
            // Pick up each hotbar stack, place one per corresponding cell, then return any remainder.
            context.runOnClient(c ->
            {
                int[] sources = {37, 38, 39, 40};
                int[][] destinations = {{1, 3, 7, 9}, {2, 8}, {4, 6}, {5}};
                for (int i = 0; i < sources.length; i++)
                {
                    c.gameMode.handleContainerInput(c.player.containerMenu.containerId, sources[i], 0, ContainerInput.PICKUP, c.player);
                    for (int slot : destinations[i])
                        c.gameMode.handleContainerInput(c.player.containerMenu.containerId, slot, 1, ContainerInput.PICKUP, c.player);
                    if (!c.player.containerMenu.getCarried().isEmpty())
                        c.gameMode.handleContainerInput(c.player.containerMenu.containerId, sources[i], 0, ContainerInput.PICKUP, c.player);
                }
            });
            ClientWaits.waitFor(context, c -> c.player.containerMenu.getSlot(0).getItem().is(ModBlocks.CIRCUIT_BOARD), 200);
            context.takeScreenshot("nullspace-shaped-crafting");
            context.runOnClient(c -> c.gameMode.handleContainerInput(c.player.containerMenu.containerId, 0, 0, ContainerInput.QUICK_MOVE, c.player));
            // Wait for the server to have made the craft, not for ticks or for the client's own view of it: on a busy machine five ticks were not enough,
            // and the client showed the boards before the server had them.
            String crafted = "";
            for (int tick = 0; tick < 200; tick++)
            {
                crafted = world.getServer().computeOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    boolean done = p.getInventory().countItem(ModBlocks.CIRCUIT_BOARD) == 4 && !p.containerMenu.getSlot(0).hasItem();
                    return (done ? "done: " : "") + p.getInventory().countItem(ModBlocks.CIRCUIT_BOARD) + " boards, output " + p.containerMenu.getSlot(0).getItem();
                });
                if (crafted.startsWith("done: "))
                    break;
                context.waitTick();
            }
            String seen = crafted;
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                if (p.getInventory().countItem(ModBlocks.CIRCUIT_BOARD) != 4 || p.containerMenu.getSlot(0).hasItem())
                    throw new AssertionError("Real survival click must craft exactly four boards and consume ingredients: " + seen);
                p.closeContainer();
            });
            ClientWaits.waitFor(context, c -> c.gui.screen() == null, 200);
            var base = world.getServer().computeOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                var at = boardChest.offset(2, 0, 0);
                SurvivalCrafting.starter(p, at);
                var home = ShipLab.ensure(server);
                var level = server.overworld();
                level.setBlock(home.offset(0, 3, 1), Blocks.STONE.defaultBlockState(), 18);
                level.setBlock(home.offset(6, 3, 1), Blocks.STONE.defaultBlockState(), 18);
                Block[] hardware = {ModBlocks.GENERATOR, ModBlocks.BATTERY, ModBlocks.AIR_SUPPLY};
                SurvivalCrafting.take(p, PadComputers.BLOCK.asItem());
                SurvivalCrafting.take(p, ModBlocks.COMPUTER.asItem());
                level.setBlock(home.offset(6, 3, 3), ModBlocks.COMPUTER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.WEST), 18);
                SurvivalCrafting.take(p, ModBlocks.ENGINE.asItem());
                level.setBlock(home.offset(0, 3, 3), ModBlocks.ENGINE.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.WEST), 18);
                for (int i = 0; i < hardware.length; i++)
                {
                    SurvivalCrafting.take(p, hardware[i].asItem());
                    level.setBlock(home.offset(1 + i, 3, 6), hardware[i].defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
                }
                p.setItemSlot(EquipmentSlot.HEAD, SurvivalCrafting.take(p, ModBlocks.HELMET));
                p.setItemSlot(EquipmentSlot.CHEST, SurvivalCrafting.take(p, ModBlocks.CHEST));
                p.setItemSlot(EquipmentSlot.LEGS, SurvivalCrafting.take(p, ModBlocks.LEGS));
                p.setItemSlot(EquipmentSlot.FEET, SurvivalCrafting.take(p, ModBlocks.BOOTS));
                p.teleportTo(level, home.getX() + 4.5, home.getY() + 3, home.getZ() + 3.5, Set.of(), 90, 0, true);
                SystemsConsole.action(p, home.offset(6, 3, 3), ComputerTerminal.Action.UPGRADE);
                p.getInventory().add(new ItemStack(Items.COAL, 8));
                MachineMenus.open(p, home.offset(1, 3, 6));
                return home;
            });
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof MachineScreen screen && screen.getMenu().reading.getStringOr("mode", "").equals("generator"), 200);
            MachineTestUi.shiftItem(context, Items.COAL);
            context.runOnClient(c -> c.gui.screen().onClose());
            ClientWaits.serverClosed(context);
            ClientWaits.forTime(context, 40, "the crafted battery charging from the generator");
            world.getServer().runOnServer(server ->
            {
                var ship = ShipTopology.resolve(server.overworld(), base.offset(6, 3, 3));
                if (ship.getCompoundOrEmpty("systems").getListOrEmpty("devices").stream().map(t -> (net.minecraft.nbt.CompoundTag) t).filter(t -> t.getStringOr("type", "").equals("nullspace:battery")).noneMatch(t -> t.getIntOr("energy", 0) > 0))
                    throw new AssertionError("Crafted empty battery must charge before launch");
                ShipService.open(world.getConnection().getServerPlayer(), base.offset(6, 3, 3), "Crafted ship ready");
            });
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && t.status().startsWith("Crafted ship ready"), 200);
            send(context, ComputerTerminal.Action.LAUNCH);
            ClientWaits.waitFor(context, c -> c.level != null && c.level.dimension().equals(TravelService.SPACE) && c.gui.screen() == null, 6000);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                var ship = WorldStore.get(server).at(p.level(), p.blockPosition());
                ShipService.open(p, WorldStore.pos(ship, "controller"), "Crafted ship return");
            });
            ClientWaits.terminal(context);
            send(context, ComputerTerminal.Action.LAND);
            ClientWaits.waitFor(context, c -> c.level != null && c.level.dimension().equals(Level.OVERWORLD) && c.gui.screen() == null, 6000);
        }
        catch (java.io.IOException error)
        {
            throw new java.io.UncheckedIOException(error);
        }
        ClientTestEvidence.passed(getClass());
    }

    private static void send(ClientGameTestContext context, ComputerTerminal.Action action)
    {
        ClientWaits.actionsReady(context);
        ShipControlTestUi.action(context, ShipControl.Action.valueOf(action.name()));
    }
}
