package com.nullandkale.nullspace.gameplay.start;

import com.nullandkale.nullspace.content.BrokenMachines;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.render.effects.AirViewRenderer;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.mixin.TeleportAwaitAccessor;
import com.nullandkale.nullspace.ui.screen.StartScreen;
import com.nullandkale.nullspace.ui.screen.WorldStartAccess;
import com.nullandkale.nullspace.ui.screen.WorldStartDefaults;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import net.fabricmc.fabric.api.client.gametest.v1.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.components.tabs.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.input.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import com.mojang.blaze3d.platform.InputConstants;

/**
 * Actual Create New World with the crash-landing start chosen: the player ends on Terra beside a wrecked ship, with its machines
 * broken. The photographs are the review: the cabin the player wakes in, the wreck from two sides, and each broken machine up close.
 */
public final class CrashStartClientGameTest implements FabricClientGameTest
{
    private record Shot(String name, Vec3 eye, Vec3 target)
    {}

    private static void click(Screen screen, String label)
    {
        var button = screen.children().stream().filter(AbstractButton.class::isInstance).map(AbstractButton.class::cast).filter(b -> b.getMessage().getString().equals(label)).findFirst().orElseThrow(() -> new AssertionError("Missing button: " + label + "; visible: " + screen.children()));
        if (!button.active)
            throw new AssertionError("Disabled button: " + label);
        screen.mouseClicked(new MouseButtonEvent(button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
    }

    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        var failure = new AtomicReference<Throwable>();
        // Offer what players are offered (the other client tests get the plain start), and only for this screen.
        c.runOnClient(mc ->
        {
            WorldStartDefaults.playersDefault(true);
            CreateWorldScreen.openFresh(mc, () -> mc.gui.setScreen(new TitleScreen()));
        });
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof CreateWorldScreen);
        c.runOnClient(mc ->
        {
            var screen = (CreateWorldScreen) mc.gui.screen();
            WorldStartDefaults.playersDefault(false);
            screen.getUiState().setName("NullSpace crash-start test");
            screen.getUiState().setSeed("20261104");
            var tabs = screen.children().stream().filter(MenuTabBar.class::isInstance).map(MenuTabBar.class::cast).findFirst().orElseThrow();
            tabs.selectTab(3, false);
            // The crash on Terra in the tiny starter is what a new world offers first: no clicks needed.
            if (!((WorldStartAccess) screen).nullspace$start().equals(WorldStartSettings.NEW_WORLD) || !WorldStartSettings.NEW_WORLD.equals(new WorldStartSettings(true, WorldStartSettings.DEFAULT.ship(), true, false, "terra")))
                throw new AssertionError("Create New World must offer the crash landing on Terra first: " + ((WorldStartAccess) screen).nullspace$start());
            if (screen.children().stream().filter(AbstractButton.class::isInstance).map(AbstractButton.class::cast).noneMatch(b -> b.getMessage().getString().equals("Start: Crash-landed")))
                throw new AssertionError("The Start button shows the crash landing");
        });
        c.takeScreenshot("nullspace-crash-start-options");
        // Opened a second time in one client, world creation can still be loading its data packs behind a message screen: wait until it is back.
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof CreateWorldScreen);
        c.runOnClient(mc -> click(mc.gui.screen(), "Create New World"));
        ClientWaits.waitFor(c, mc ->
        {
            if (mc.gui.screen() instanceof ConfirmScreen screen)
                screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast).filter(b -> Set.of("Proceed", "Yes").contains(b.getMessage().getString())).findFirst().ifPresent(b -> click(screen, b.getMessage().getString()));
            return mc.getSingleplayerServer() != null && mc.level != null && mc.player != null && mc.player.level() == mc.level && !(mc.gui.screen() instanceof LevelLoadingScreen);
        });
        // The start finishes a few ticks after login: the ship is built in orbit, lands on Terra's pad, and is wrecked.
        var done = new AtomicBoolean();
        var looking = new AtomicBoolean();
        var shots = new AtomicReference<List<Shot>>();
        // One look at the server's record of the start at a time, the next once the last has been answered.
        ClientWaits.until(c, () -> done.get() || failure.get() != null, "the crash start finishing: the ship built, landed and wrecked", () ->
        {
            if (!looking.compareAndSet(false, true))
                return;
            c.runOnClient(mc -> mc.getSingleplayerServer().execute(() ->
            {
                try
                {
                    var server = mc.getSingleplayerServer();
                    var player = server.getPlayerList().getPlayers().getFirst();
                    var record = WorldStore.get(server).section("spaceStarts").getCompoundOrEmpty(player.getUUID().toString());
                    if (!record.getBooleanOr("completed", false))
                        return;
                    if (!WorldStartSettings.read(server.getWorldPath(LevelResource.ROOT).resolve(WorldStartSettings.FILE)).equals(new WorldStartSettings(true, WorldStartSettings.DEFAULT.ship(), true, false, "terra")))
                        throw new AssertionError("The crash choice was not written into the new world");
                    var ship = WorldStore.get(server).repository().find(record.getStringOr("ship", ""));
                    if (ship == null || !player.level().dimension().equals(Level.OVERWORLD) || !ship.getStringOr("dimension", "").equals(Level.OVERWORLD.identifier().toString()))
                        throw new AssertionError("The crash start did not leave the ship and the player on Terra");
                    var level = server.overworld();
                    var bounds = WorldStore.bounds(ship);
                    var broken = new ArrayList<BlockPos>();
                    for (var at : BlockPos.betweenClosed(bounds.min(), bounds.max()))
                        if (BrokenMachines.broken(level.getBlockState(at)))
                            broken.add(at.immutable());
                    if (broken.isEmpty())
                        throw new AssertionError("No machine is broken");
                    // Even on Terra, where the air outside is breathable, the bridge keeps its own air: the generator nearest the helm and an air supply survive.
                    var controller = WorldStore.pos(ship, "controller");
                    var generators = new ArrayList<BlockPos>();
                    boolean air = false;
                    for (var at : BlockPos.betweenClosed(bounds.min(), bounds.max()))
                    {
                        var state = level.getBlockState(at);
                        if (state.is(ModBlocks.GENERATOR) || state.is(BrokenMachines.GENERATOR))
                            generators.add(at.immutable());
                        air |= state.is(ModBlocks.AIR_SUPPLY);
                    }
                    generators.sort(Comparator.comparingDouble(p -> p.distSqr(controller)));
                    if (generators.isEmpty() || !level.getBlockState(generators.getFirst()).is(ModBlocks.GENERATOR) || !air)
                        throw new AssertionError("A crash on Terra must still leave the bridge a working generator and air supply");
                    var center = new Vec3((bounds.min().getX() + bounds.max().getX() + 1) / 2.0, (bounds.min().getY() + bounds.max().getY()) / 2.0, (bounds.min().getZ() + bounds.max().getZ() + 1) / 2.0);
                    var list = new ArrayList<Shot>();
                    double reach = Math.max(bounds.max().getX() - bounds.min().getX(), bounds.max().getZ() - bounds.min().getZ()) * .5 + 12;
                    list.add(new Shot("nullspace-crash-wreck-front", center.add(0, 7, -reach), center));
                    list.add(new Shot("nullspace-crash-wreck-side", center.add(reach, 7, 0), center));
                    list.add(new Shot("nullspace-crash-wreck-back", center.add(0, 8, reach), center));
                    for (int i = 0; i < Math.min(4, broken.size()); i++)
                    {
                        var at = broken.get(i * broken.size() / Math.min(4, broken.size()));
                        // Stand in an open cell beside the wreck, looking at it.
                        Vec3 stand = null;
                        for (var side : Direction.Plane.HORIZONTAL)
                        {
                            var near = at.relative(side);
                            if (level.getBlockState(near).isAir() && level.getBlockState(near.above()).isAir())
                            {
                                stand = Vec3.atBottomCenterOf(near).add(0, 1.62, 0).add(Vec3.atLowerCornerOf(side.getUnitVec3i()).scale(.3));
                                break;
                            }
                        }
                        if (stand != null)
                            list.add(new Shot("nullspace-crash-broken-" + i, stand, Vec3.atCenterOf(at)));
                    }
                    var frames = HullEntities.inBox(level, ItemFrame.class, new AABB(bounds.min().getX(), bounds.min().getY(), bounds.min().getZ(), bounds.max().getX() + 1, bounds.max().getY() + 1, bounds.max().getZ() + 1));
                    if (!frames.isEmpty())
                    {
                        var frame = frames.getFirst();
                        var look = frame.position();
                        list.add(new Shot("nullspace-crash-frames", look.add(frame.getDirection().getStepX() * 2.2, 0, frame.getDirection().getStepZ() * 2.2), look));
                    }
                    // The suit on its stand by the helm, seen from where the player wakes (docs/design/first-hour.md).
                    var helm = controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING));
                    var suit = HullEntities.inBox(level, ArmorStand.class, new AABB(bounds.min().getX(), bounds.min().getY(), bounds.min().getZ(), bounds.max().getX() + 1, bounds.max().getY() + 1, bounds.max().getZ() + 1)).stream().filter(a -> a.getItemBySlot(EquipmentSlot.HEAD).is(ModBlocks.HELMET)).findFirst();
                    if (suit.isEmpty())
                        throw new AssertionError("The suit stands on an armor stand by the helm");
                    list.add(new Shot("nullspace-crash-suit", Vec3.atBottomCenterOf(helm).add(0, 1.62, 0), suit.get().position().add(0, 1, 0)));
                    shots.set(list);
                    done.set(true);
                }
                catch (Throwable error)
                {
                    failure.set(error);
                }
                finally
                {
                    looking.set(false);
                }
            }));
        });
        if (failure.get() != null)
            throw new AssertionError("Crash start validation failed", failure.get());
        if (!done.get())
            throw new AssertionError("The crash start never finished");
        // The cover goes up once vanilla's own terrain screen closes, which can be after the server has finished the start.
        // The start cover hides the spawn while the wreck is built.
        ClientWaits.until(c, () -> c.computeOnClient(mc -> StartScreen.covers()) > 0, "the start cover going up", () ->
        {});
        ClientWaits.waitFor(c, mc -> mc.gui.screen() == null && mc.level != null && mc.player != null && mc.level.dimension().equals(Level.OVERWORLD) && !mc.level.getBlockState(mc.player.blockPosition().below()).isAir());
        ClientWaits.rendered(c);
        // The wrecks' smoke builds up on screen: a large puff from a third of their ticks, each rising for a few seconds.
        ClientWaits.forTime(c, 60, "the wrecks' smoke building up");
        c.takeScreenshot("nullspace-crash-cabin");
        // The air view in the wrecked cabin: grey fog, thinning toward the breaches (docs/design/ship-systems-and-viewports.md, seeing the air).
        c.runOnClient(mc -> AirViewRenderer.set(true));
        // The air view draws the field the server sends twice a second: wait for the first, then for it on screen.
        ClientWaits.waitFor(c, mc -> AirViewRenderer.drawing());
        ClientWaits.rendered(c);
        c.takeScreenshot("nullspace-crash-air-view");
        c.runOnClient(mc -> AirViewRenderer.set(false));
        c.runOnClient(mc ->
        {
            if (!mc.gui.hud.isHidden())
                mc.gui.hud.toggle();
        });
        for (var shot : shots.get())
        {
            c.runOnClient(mc -> mc.getSingleplayerServer().execute(() ->
            {
                ServerPlayer player = mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst();
                player.setGameMode(GameType.CREATIVE);
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
                var look = shot.target().subtract(shot.eye());
                float yaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
                float pitch = (float) -Math.toDegrees(Math.atan2(look.y, Math.sqrt(look.x * look.x + look.z * look.z)));
                player.teleportTo(mc.getSingleplayerServer().overworld(), shot.eye().x, shot.eye().y - 1.62, shot.eye().z, Set.of(), yaw, pitch, true);
            }));
            // At the shot once the client has taken the teleport (the server no longer awaits it, and the player is there), then drawn (the wrecks' smoke runs
            // all the while).
            ClientWaits.waitFor(c, mc -> mc.player != null && mc.player.getEyePosition().distanceToSqr(shot.eye()) < 1 && ((TeleportAwaitAccessor) mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst().connection).nullspace$awaitingPosition() == null);
            ClientWaits.rendered(c);
            c.takeScreenshot(shot.name());
        }
        ClientWaits.closeWorld(c);
        ClientTestEvidence.passed(getClass());
    }
}
