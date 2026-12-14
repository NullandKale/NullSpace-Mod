package com.nullandkale.nullspace.gameplay.docking;

import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.docking.DockingMotion;
import com.nullandkale.nullspace.model.space.ScenePose;

import java.util.Optional;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.Vec3;

/**
 * Docking states a test starts from, made by the game's own code with only the flight skipped: a step of a long test that needs a docked ship gets one even
 * when the step before it, which flew there, failed (see ClientPhases). Call these on the server thread.
 */
public final class DockingFixtures
{
    /** Whether {@code ship} is clamped at {@code station} with its berth set up: no docking operation still running on it. */
    public static boolean docked(MinecraftServer server, String ship, String station)
    {
        var own = DockingService.find(server, ship);
        if (own == null)
            return false;
        var d = own.getCompoundOrEmpty("dock");
        return d.getStringOr("state", "").equals("CLAMPED") && d.getStringOr("target", "").equals(station) && DockingManeuver.dockingOf(server, ship).isEmpty();
    }

    /**
     * Docks {@code ship} at the port of {@code station} whose controller is {@code port}, from two blocks out: the real docking request, then the final
     * glide, the clamp, the join and the arm, all done by the docking operation that is returned (wait for it). A ship already docked there is left as it
     * is (no operation); a dock it has that is not set up is released first. {@code pilot} is put at the ship's helm and moves with the hull.
     */
    public static Optional<Operation> atBerth(MinecraftServer server, ServerPlayer pilot, String ship, String station, BlockPos port)
    {
        return atBerth(server, pilot, ship, station, port, 2);
    }

    /** As {@link #atBerth(MinecraftServer, ServerPlayer, String, String, BlockPos)}, gliding in from {@code out} blocks out along the port's normal. */
    public static Optional<Operation> atBerth(MinecraftServer server, ServerPlayer pilot, String ship, String station, BlockPos port, double out)
    {
        if (docked(server, ship, station))
            return Optional.empty();
        var own = DockingService.find(server, ship);
        var host = DockingService.find(server, station);
        if (own.contains("dock"))
            DockingManeuver.release(server, own, "Test fixture: docking again from the berth");
        var level = server.getLevel(TravelService.SPACE);
        var helm = WorldStore.pos(own, "controller");
        var front = helm.relative(level.getBlockState(helm).getValue(HorizontalDirectionalBlock.FACING));
        pilot.teleportTo(level, front.getX() + .5, front.getY(), front.getZ() + .5, Set.of(), 0, 0, true);
        var ready = DockingManeuver.request(pilot, own, station, port.subtract(WorldStore.pos(host, "base")));
        if (!ready.ready())
            throw new AssertionError("The docking fixture's request was refused: " + ready.message());
        var source = DockingPorts.firstPort(level, own);
        var target = DockingPorts.readPort(level, host, port, true);
        var d = own.getCompoundOrEmpty("dock");
        var goal = DockingManeuver.matingPose(own, source, host, target, d.getDoubleOr("gap", .05));
        var hostPose = SceneService.pose(host);
        var normal = hostPose.toUniverse(DockingMotion.normal(target.facing())).subtract(hostPose.position());
        SceneService.setPose(own, new ScenePose(goal.position().add(normal.scale(out)), goal.orientation()));
        stage(d, "CONNECTING");
        return DockingManeuver.begin(server, own);
    }

    /**
     * Sets a dock to a stage of its maneuver, as a test's starting point: a saved record as a crash or a reload left it (the recovery tests), or the stage a
     * step-by-step test begins from (driven on with DockingManeuver.stepNow). The one place a test writes a dock's stage; anything else reaches a stage
     * through a request and the docking operation ({@link #atBerth}).
     */
    public static void stage(CompoundTag dock, String state)
    {
        dock.putString("state", state);
    }

    /** Puts {@code player} aboard {@code vessel} as its crew, at {@code at}, with {@code home} as the ship they return to: as a boarding leaves them. */
    public static void aboard(ServerPlayer player, CompoundTag home, CompoundTag vessel, Vec3 at)
    {
        player.closeContainer();
        Boarding.crew(player, home, vessel, false);
        player.teleportTo(player.level(), at.x, at.y, at.z, Set.of(), player.getYRot(), 0, true);
    }

    private DockingFixtures()
    {
    }
}
