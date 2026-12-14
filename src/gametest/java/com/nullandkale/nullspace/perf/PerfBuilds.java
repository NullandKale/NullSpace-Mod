package com.nullandkale.nullspace.perf;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.operations.NotReady;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.claims.StationClaims;
import com.nullandkale.nullspace.gameplay.docking.*;
import com.nullandkale.nullspace.gameplay.ownership.*;
import com.nullandkale.nullspace.gameplay.pads.*;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.shipyard.ShipYard;
import com.nullandkale.nullspace.gameplay.shipyard.ShipYardService;
import com.nullandkale.nullspace.gameplay.station.*;
import com.nullandkale.nullspace.gameplay.travel.*;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.worldgen.stations.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** The BUILD workload uses the same services as room kits, delivery beacons and boarding collars. */
final class PerfBuilds implements PerfRun.Operation
{
    private final PerfWorld world;
    private CompoundTag workshop;
    private final BlockPos floor = new BlockPos(7168, 96, 7168);
    private final BlockPos beacon = floor.offset(-1, 1, 1);
    private final BlockPos computer;
    private CompoundTag delivered, pending;
    private boolean furnished, designed;
    private boolean awaitingScrap;
    private boolean awaitingCollar;
    /** What the pending step waits for: the build and its save, or the areas a refused delivery named. */
    private List<Operation> awaiting = List.of();

    @Override
    public List<Operation> awaiting()
    {
        return awaiting;
    }

    /** The operations a vessel's build waits for now: its construction, then the save that releases its journal. */
    private List<Operation> building(CompoundTag vessel)
    {
        var out = new ArrayList<Operation>();
        StationBuilds.begin(world.server(), vessel).ifPresent(out::add);
        BuildJournal.savingOf(world.server(), vessel.getStringOr("id", "")).ifPresent(out::add);
        return out;
    }

    PerfBuilds(PerfWorld world) throws IOException
    {
        this.world = world;
        var level = world.server().overworld();
        ShipYard.buildPad(level, floor, 32, 32, "Perf Delivery");
        for (int x = (floor.getX() - 1) >> 4; x <= (floor.getX() + 32) >> 4; x++)
            for (int z = (floor.getZ() - 1) >> 4; z <= (floor.getZ() + 32) >> 4; z++)
                level.setChunkForced(x, z, true);
        level.setBlock(beacon, ModBlocks.SHIP_BEACON.defaultBlockState(), 18);
        computer = PadRegistry.read(world.server()).stream().filter(p -> p.name().equals("Perf Delivery")).findFirst().orElseThrow().computer();
        world.builder.setGameMode(GameType.CREATIVE);
        world.builder.getInventory().add(new ItemStack(ModBlocks.STATION_MODULE, 64));
        workshop = StationBuilds.queue(world.server(), UUID.nameUUIDFromBytes("perf-workshop".getBytes(StandardCharsets.UTF_8)).toString(), "Perf Workshop", LocalSpaces.HOME, new Vec3(20000, 0, 20000), world.builder.getUUID().toString(), StationBlueprint.deployment(), true);
        // The workshop is fixture setup, rather than a player deploying an inventory kit.
        BuildJournal.resume(level, workshop.getStringOr("buildJournal", "")).step(() ->
        {
            workshop.putBoolean("buildPaid", true);
            StationClaims.hold(world.server(), workshop, world.builder, WorldStore.pos(workshop, "base").offset(StationBlueprint.DEPLOYED_CORE));
            return null;
        });
    }

    boolean prepare()
    {
        workshop = WorldStore.get(world.server()).repository().find(workshop.getStringOr("id", ""));
        if (!StationAccess.ready(workshop))
        {
            awaiting = building(workshop);
            return false;
        }
        // The operator works at these berths during the workload. Ambient construction
        // tickets expire after setup; keep the actual collar hulls available through warm-up.
        for (var station : world.stations.subList(0, Math.min(2, world.stations.size())))
        {
            var level = WorldStore.level(world.server(), station.getStringOr("dimension", ""));
            var bounds = WorldStore.bounds(station);
            for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
                for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
                {
                    level.setChunkForced(x, z, true);
                    level.getChunk(x, z);
                }
        }
        if (!designed)
        {
            // The workshop grows as a Bastion harbor, the design with the most rooms, planned in the background.
            standBy();
            StationPlans.choose(world.builder, workshop, "bastion");
            designed = true;
            return false;
        }
        if (StationPlans.planned(world.server(), workshop) == null)
            return false;
        if (!furnished)
        {
            standBy();
            build();
            furnished = true;
            awaiting = building(workshop);
            return false;
        }
        return true;
    }

    /** The builder stands just off the workshop's corner, out of every room's way. */
    private void standBy()
    {
        var level = WorldStore.level(world.server(), workshop.getStringOr("dimension", ""));
        var base = WorldStore.pos(workshop, "base");
        world.builder.teleportTo(level, base.getX() - 2.5, base.getY() + 1, base.getZ() - 2.5, Set.of(), 0, 0, true);
    }

    /** Builds the next planned room that joins what is built. */
    private void build()
    {
        var planned = StationPlans.planned(world.server(), workshop);
        var next = StationPlans.next(workshop, planned);
        if (next.isEmpty())
            throw new IllegalStateException("The workshop's plan is fully built; use the representative 40/100/300 sizes or shorter phases");
        StationPlans.build(world.builder, workshop, next.getFirst().id());
    }

    @Override
    public String run(int ordinal)
    {
        world.refresh();
        workshop = WorldStore.get(world.server()).repository().find(workshop.getStringOr("id", ""));
        if (awaitingCollar)
        {
            if (BuildJournal.pending(world.server(), world.stations.getFirst().getStringOr("id", "")))
            {
                awaiting = building(world.stations.getFirst());
                return PerfRun.PENDING;
            }
            awaitingCollar = false;
            return collar();
        }
        if (pending != null)
        {
            pending = WorldStore.get(world.server()).repository().find(pending.getStringOr("id", ""));
            if (!StationAccess.ready(pending) || BuildJournal.pending(world.server(), pending.getStringOr("id", "")))
            {
                awaiting = building(pending);
                return PerfRun.PENDING;
            }
            pending = null;
            return "";
        }
        return switch (ordinal % 3)
        {
            case 0 -> room();
            case 1 -> delivery();
            default -> collar();
        };
    }

    private String room()
    {
        standBy();
        build();
        pending = workshop;
        awaiting = building(workshop);
        return PerfRun.PENDING;
    }

    private String delivery()
    {
        var level = world.server().overworld();
        if (awaitingScrap)
        {
            if (TransferLocks.areaBusy(level, new HullScan.Bounds(floor.above(), floor.offset(31, 32, 31))))
                return PerfRun.PENDING;
            awaitingScrap = false;
        }
        world.builder.teleportTo(level, floor.getX() - 2.5, floor.getY() + 1, floor.getZ() + 1.5, Set.of(), 0, 0, true);
        if (delivered != null)
        {
            world.builder.teleportTo(level, computer.getX() + .5, computer.getY() + 1, computer.getZ() + .5, Set.of(), 0, 0, true);
            String selection = UUID.nameUUIDFromBytes(("recall:" + delivered.getStringOr("id", "")).getBytes(StandardCharsets.UTF_8)).toString().replace("-", "");
            String confirmation = ShipScrap.scrap(world.builder, computer, selection);
            String result = ShipScrap.scrap(world.builder, computer, selection);
            if (!result.contains("scrapped"))
                throw new IllegalStateException("Fixture delivery cleanup failed: " + confirmation + "; " + result);
            delivered = null;
            awaitingScrap = true;
            return PerfRun.PENDING;
        }
        world.builder.teleportTo(level, floor.getX() - 2.5, floor.getY() + 1, floor.getZ() + 1.5, Set.of(), 0, 0, true);
        var needs = Operations.collect();
        try
        {
            delivered = ShipYardService.deliver(world.builder, beacon, "rivet_bolt");
            CrewRelease.authorize(delivered, world.builder);
            pending = delivered;
            awaiting = building(delivered);
            return PerfRun.PENDING;
        }
        catch (NotReady loading)
        {
            if (!loading.getMessage().contains("loading"))
                throw loading;
            // Refused while an area loads: run again once the operations it named have finished.
            awaiting = needs.needed();
            return PerfRun.PENDING;
        }
        finally
        {
            needs.close();
        }
    }

    private String collar()
    {
        var source = world.stations.getFirst();
        var target = world.stations.size() > 1 ? world.stations.get(1) : source;
        var level = WorldStore.level(world.server(), source.getStringOr("dimension", ""));
        if (source.contains("dock") && !source.getCompoundOrEmpty("dock").getBooleanOr("tunnelRetracted", false))
        {
            DockingTunnel.retract(world.server(), source.getCompoundOrEmpty("dock"));
            awaitingCollar = true;
            return PerfRun.PENDING;
        }
        RecordJournal.run(world.server(), "perf-collar-link", () ->
        {
            var a = DockingPorts.ports(level, source).getFirst();
            var b = DockingPorts.ports(level, target).get(target == source ? 1 : 0);
            var dock = new CompoundTag();
            dock.putString("source", source.getStringOr("id", ""));
            dock.putString("target", target.getStringOr("id", ""));
            dock.putString("state", "CLAMPED");
            dock.putDouble("gap", 3);
            source.put("dock", dock);
            DockingTunnel.ensure(world.server(), dock, a, b);
            return "";
        });
        pending = source;
        return PerfRun.PENDING;
    }
}
