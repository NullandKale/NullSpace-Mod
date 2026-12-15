package com.nullandkale.nullspace.gameplay.habs;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.dev.gallery.HabGallery;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.worldgen.encounters.DerelictLoot;
import com.nullandkale.nullspace.worldgen.shipgen.Spec.Maker;
import com.nullandkale.nullspace.worldgen.stations.HabFurnishingsGameTest;
import com.nullandkale.nullspace.worldgen.stations.HabPlanner;
import com.nullandkale.nullspace.worldgen.stations.HabSweepGameTest;
import com.nullandkale.nullspace.worldgen.stations.StationPlan.Use;
import com.nullandkale.nullspace.worldgen.stations.StationSpec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PressurePlateBlock;

/**
 * The systems of a hab beyond its rooms: doors that only power opens, the depth ramp of crew and stock, the written logs, and the new rooms and
 * layout forms as built.
 */
public final class HabSystemsGameTest
{
    @GameTest(maxTicks = 300)
    public void aDoorPanelSignalsOnlyWhileAGeneratorOfTheHabHasFuelAndFuelIsBurnedToOpenIt(GameTestHelper ctx)
    {
        for (int x = 0; x < 6; x++)
            for (int z = 0; z < 4; z++)
                ctx.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
        var generator = new BlockPos(1, 2, 1);
        var panel = new BlockPos(4, 2, 1);
        ctx.setBlock(generator, ModBlocks.GENERATOR);
        ctx.setBlock(panel, HabDoors.PANEL);
        var level = ctx.getLevel();
        var machine = (MachineBlockEntity) level.getBlockEntity(ctx.absolutePos(generator));
        ctx.assertTrue(machine != null && machine.generator(), "A generator stands in the test");
        ctx.assertTrue(HabDoors.link(level, ctx.absolutePos(panel), List.of(ctx.absolutePos(generator))), "The panel has a block entity to link");
        ctx.assertTrue(!HabDoors.powered(level, ctx.absolutePos(panel)), "A hab with no fuel in its generators has no power");
        var zombie = ctx.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(4, 2, 1));
        // The panel judges whoever stands in it during that one's own tick: wait for the zombie to stand on it, then for one tick of it standing there.
        int[] landed = {-1};
        TestWaits.until(ctx, () ->
        {
            if (landed[0] < 0 && zombie.onGround() && zombie.blockPosition().equals(ctx.absolutePos(panel)))
                landed[0] = zombie.tickCount;
            return landed[0] >= 0 && zombie.tickCount > landed[0];
        }, () ->
        {
            ctx.assertTrue(!level.getBlockState(ctx.absolutePos(panel)).getValue(PressurePlateBlock.POWERED), "Somebody standing on a panel does nothing without power");
            machine.setItem(3, new ItemStack(Items.COAL, 4));
            ctx.assertTrue(HabDoors.powered(level, ctx.absolutePos(panel)), "Coal in a generator gives the hab power");
            int before = machine.available();
            TestWaits.describing(ctx, () -> "the powered panel signalling under the zombie");
            TestWaits.until(ctx, () -> level.getBlockState(ctx.absolutePos(panel)).getValue(PressurePlateBlock.POWERED), () ->
            {
                ctx.assertTrue(level.getBlockState(ctx.absolutePos(panel)).getValue(PressurePlateBlock.POWERED), "With power the panel signals under somebody's feet");
                ctx.assertTrue(machine.available() < before, "Opening a door burned some fuel: " + before + " then " + machine.available());
                ctx.succeed();
            });
        });
    }

    /**
     * This class's rules for {@link HabSweepGameTest}, which builds each hab once for every rule that looks at it: every powered door has a panel each
     * side and the others a stone plate, and the machine hall is never behind one; the depth ramp puts more crew and better stock on the deeper floors
     * and none in the lobby; the logs are written and the lecterns that hold them are in the rooms; and the camera wall, the gallery, the quarantine ward
     * and the ore store are built and the key rooms have a camera.
     */
    public static List<HabSweepGameTest.Check> sweep(GameTestHelper ctx)
    {
        return List.of(poweredDoors(ctx), depthRamp(ctx), logs(ctx), keyRooms(ctx));
    }

    private static HabSweepGameTest.Check poweredDoors(GameTestHelper ctx)
    {
        // The gallery's brief for each form and maker (it searches out a seed that gives the form).
        var forms = new LinkedHashMap<StationSpec, HabPlanner.Form>();
        for (var form : HabPlanner.Form.values())
            for (var maker : Maker.values())
                forms.put(HabGallery.spec(maker, form == HabPlanner.Form.RING || form == HabPlanner.Form.BEADS ? StationSpec.Size.STANDARD : StationSpec.Size.COMPACT, form), form);
        int[] checked = {0};
        return new HabSweepGameTest.Check(List.copyOf(forms.keySet()), (spec, build) ->
        {
            var form = forms.get(spec);
            var hab = build.hab();
            // (The seed asked for gives the form unless that form failed for it and the hab fell back to the arms: that one is not this form's to check.)
            if (hab.form() != form)
                return;
            var blocks = build.plan().blocks();
            var label = form + " " + spec.maker();
            ctx.assertTrue(HabPlanner.problems(hab).isEmpty(), label + ": " + HabPlanner.problems(hab));
            boolean controllerDoor = false;
            for (var door : hab.plan().doors())
            {
                var sideA = blocks.get(door.at().relative(door.through()));
                var sideB = blocks.get(door.at().relative(door.through().getOpposite()));
                boolean powered = hab.powered().contains(door);
                // Two open rooms are one room: their door is an opening, with no plate.
                if (hab.open().contains(door))
                {
                    ctx.assertTrue(sideA == null || !sideA.is(Blocks.STONE_PRESSURE_PLATE), label + ": an opening between open rooms has no plate");
                    continue;
                }
                if (powered)
                {
                    ctx.assertTrue(sideA != null && sideA.is(HabDoors.PANEL) && sideB != null && sideB.is(HabDoors.PANEL), label + ": a powered door has a panel on each side");
                    controllerDoor |= hab.plan().room(door.a()).use() == Use.CONTROLLER_ROOM || hab.plan().room(door.b()).use() == Use.CONTROLLER_ROOM;
                }
                else
                    ctx.assertTrue(sideA != null && sideA.is(Blocks.STONE_PRESSURE_PLATE) && sideB != null && sideB.is(Blocks.STONE_PRESSURE_PLATE), label + ": an ordinary door has a stone plate on each side: " + sideA + " " + sideB);
            }
            ctx.assertTrue(controllerDoor, label + ": the controller room's door is powered");
            var open = HabPlanner.reachableUnpowered(hab);
            for (var room : hab.plan().rooms(Use.MACHINE_HALL))
                ctx.assertTrue(open.contains(room.id()), label + ": the machine hall can be reached without power");
            if (form == HabPlanner.Form.RING)
                ctx.assertTrue(hab.powered().size() >= 3, label + ": a ring is closed by a powered door on each level, besides the controller's");
            checked[0]++;
        },
            // (Each maker can make each form, so the brief the gallery searches out has the form asked for.)
            () -> ctx.assertTrue(checked[0] >= HabPlanner.Form.values().length * 2, "Most forms of most makers were checked: " + checked[0]));
    }

    private static HabSweepGameTest.Check depthRamp(GameTestHelper ctx)
    {
        var specs = new ArrayList<StationSpec>();
        for (var maker : Maker.values())
            for (long seed = 1; seed <= 4; seed++)
                specs.add(new StationSpec(maker, StationSpec.Purpose.RESEARCH, StationSpec.Size.STANDARD, StationSpec.Condition.OPERATIONAL, seed));
        int[] rooms = new int[4], crew = new int[4];
        return new HabSweepGameTest.Check(specs, (spec, build) ->
        {
            var hab = build.hab();
            long seed = spec.seed();
            for (var room : hab.plan().rooms())
                if (room.use() != Use.CORRIDOR && room.use() != Use.ARRIVAL)
                    rooms[HabDepth.dangerOf(hab, room)]++;
            var spawns = HabDepth.plan(hab, BlockPos.ZERO, seed);
            for (var spawn : spawns)
            {
                ctx.assertTrue(spawn.danger() >= 1 && spawn.danger() == HabDepth.dangerOf(hab, hab.plan().room(spawn.room())), "Crew stand only on floors below the lobby, at their floor's danger");
                crew[spawn.danger()]++;
            }
            for (var controller : hab.plan().rooms(Use.CONTROLLER_ROOM))
            {
                long guards = spawns.stream().filter(s -> s.room().equals(controller.id())).count();
                ctx.assertTrue(guards == HabDepth.dangerOf(hab, controller), "The controller room has a guard for each danger level: " + guards + " at " + HabDepth.dangerOf(hab, controller));
            }
            for (var room : hab.plan().rooms(Use.BUNK_ROOM))
                ctx.assertTrue(spawns.stream().filter(s -> s.room().equals(room.id()) && s.kind() == 0).count() <= 2, "A dormitory holds one or two of the crew at most, never a row");
            // The stock: every chest takes a table that exists, at the tier of its floor, and the controller room's chest is the treasure.
            var points = build.plan().points();
            for (var assignment : HabDepth.assignments(hab, BlockPos.ZERO, points, seed, "test"))
                ctx.assertTrue(HabSystemsGameTest.class.getResource("/data/nullspace/loot_table/site/" + assignment.table() + ".json") != null, "The loot table " + assignment.table() + " exists");
            for (var spot : DerelictLoot.spots(points))
                if (spot.use().equals("controller_room"))
                    ctx.assertTrue(HabDepth.assignments(hab, BlockPos.ZERO, points, seed, "test").stream().anyMatch(a -> a.table().startsWith("treasure_")), "The controller room holds the treasure");
        }, () ->
        {
            ctx.assertTrue(rooms[1] > 0 && rooms[2] > 0 && rooms[3] > 0 && rooms[0] == 0, "Rooms by danger: " + Arrays.toString(rooms));
            double one = crew[1] / (double) rooms[1], two = crew[2] / (double) rooms[2], three = crew[3] / (double) rooms[3];
            ctx.assertTrue(one < two && two < three, "Crew per room rises with depth: " + one + ", " + two + ", " + three);
        });
    }

    private static HabSweepGameTest.Check logs(GameTestHelper ctx)
    {
        var specs = new ArrayList<StationSpec>();
        for (var maker : Maker.values())
            specs.add(new StationSpec(maker, StationSpec.Purpose.HABITATION, StationSpec.Size.STANDARD, StationSpec.Condition.OPERATIONAL, 2));
        int[] lecterns = {0};
        return new HabSweepGameTest.Check(specs, (spec, build) ->
        {
            var made = build.plan();
            for (var log : made.points("log"))
            {
                ctx.assertTrue(made.blocks().get(log.pos()) != null && made.blocks().get(log.pos()).is(Blocks.LECTERN), "A log is marked on a lectern: " + made.blocks().get(log.pos()));
                lecterns[0]++;
            }
        }, () ->
        {
            for (var kind : List.of("family 7", "chapel 3", "machine 12", "controller 5"))
            {
                var book = HabLogs.book(kind);
                var content = book.get(DataComponents.WRITTEN_BOOK_CONTENT);
                ctx.assertTrue(content != null && content.pages().size() >= 2, kind + " is a written book of at least two pages");
            }
            ctx.assertTrue(lecterns[0] >= 6, "Logs lie in the hab's rooms: " + lecterns[0]);
        });
    }

    private static HabSweepGameTest.Check keyRooms(GameTestHelper ctx)
    {
        var specs = new ArrayList<StationSpec>();
        for (var maker : Maker.values())
            for (var purpose : new StationSpec.Purpose[]{StationSpec.Purpose.RESEARCH, StationSpec.Purpose.SECURITY, StationSpec.Purpose.INDUSTRY, StationSpec.Purpose.HABITATION, StationSpec.Purpose.AGRICULTURE})
                for (long seed = 1; seed <= 2; seed++)
                    specs.add(new StationSpec(maker, purpose, StationSpec.Size.STANDARD, StationSpec.Condition.OPERATIONAL, seed));
        // Camera walls, galleries, wards, ore stores; homes, shrines, apiaries.
        int[] found = new int[7];
        return new HabSweepGameTest.Check(specs, (spec, build) ->
        {
            var furnished = HabFurnishingsGameTest.checkRooms(ctx, build);
            found[4] += furnished[0];
            found[5] += furnished[1];
            found[6] += furnished[2];
            var hab = build.hab();
            var blocks = build.plan().blocks();
            for (var room : hab.plan().rooms())
            {
                var i = room.interior();
                int monitors = 0, bars = 0, ore = 0, cameras = 0;
                for (int x = i.x0(); x <= i.x1(); x++)
                    for (int y = i.y0(); y <= i.y1(); y++)
                        for (int z = i.z0(); z <= i.z1(); z++)
                        {
                            var state = blocks.get(new BlockPos(x, y, z));
                            if (state == null)
                                continue;
                            if (state.is(ModBlocks.MONITOR))
                                monitors++;
                            else if (state.is(Blocks.IRON_BARS))
                                bars++;
                            else if (state.is(Blocks.IRON_ORE) || state.is(Blocks.COPPER_ORE) || state.is(Blocks.COAL_ORE))
                                ore++;
                            else if (state.is(ModBlocks.CAMERA))
                                cameras++;
                        }
                var label = spec.maker() + " " + spec.purpose() + " " + spec.seed() + " " + room.id();
                switch (room.use())
                {
                    case OPERATIONS ->
                    {
                        ctx.assertTrue(monitors >= 6, label + ": a camera wall of screens: " + monitors);
                        found[0]++;
                    }
                    case OBSERVATION ->
                    {
                        ctx.assertTrue(monitors >= 6, label + ": a gallery wall of screens: " + monitors);
                        found[1]++;
                    }
                    case INFIRMARY ->
                    {
                        if (bars > 0)
                            found[2]++;
                    }
                    case CARGO_HOLD ->
                    {
                        ctx.assertTrue(ore >= 4, label + ": piles of ore: " + ore);
                        found[3]++;
                    }
                    case MACHINE_HALL, CONTROLLER_ROOM -> ctx.assertTrue(cameras >= 1, label + ": a camera: " + cameras);
                    default ->
                        {
                    }
                }
            }
        }, () ->
        {
            ctx.assertTrue(found[0] > 0 && found[1] > 0 && found[2] > 0 && found[3] > 0, "Camera walls " + found[0] + ", galleries " + found[1] + ", wards " + found[2] + ", ore stores " + found[3]);
            ctx.assertTrue(found[4] > 0 && found[5] > 0 && found[6] > 0, "Homes " + found[4] + ", shrines " + found[5] + ", apiaries " + found[6]);
        });
    }

    @GameTest(maxTicks = 100)
    public void beadedArmsHaveAShortFirstPassage(GameTestHelper ctx)
    {
        // Beads: on every arm there is a level whose first passage off the hall is short (the others clear the crossing arm's plaza with a long one).
        int arms = 0;
        for (var maker : Maker.values())
        {
            var hab = HabPlanner.generate(HabGallery.spec(maker, StationSpec.Size.STANDARD, HabPlanner.Form.BEADS));
            if (hab.form() != HabPlanner.Form.BEADS)
                continue;
            var hub = hab.entry();
            var shortest = new EnumMap<Direction, Integer>(Direction.class);
            for (var door : hab.plan().doors())
            {
                boolean first = door.a().equals(hub.id());
                if (!first && !door.b().equals(hub.id()))
                    continue;
                var other = hab.plan().room(first ? door.b() : door.a());
                if (other.use() != Use.CORRIDOR)
                    continue;
                var arm = first ? door.through() : door.through().getOpposite();
                shortest.merge(arm, Math.max(other.w(), other.d()), Math::min);
            }
            for (var entry : shortest.entrySet())
            {
                ctx.assertTrue(entry.getValue() <= 12, maker + ": an arm to the " + entry.getKey() + " has a short first passage: " + entry.getValue());
                arms++;
            }
        }
        ctx.assertTrue(arms >= 6, "Arms checked: " + arms);
        ctx.succeed();
    }
}
