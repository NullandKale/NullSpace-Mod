package com.nullandkale.nullspace.gameplay.shipyard;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.SpaceMaterials;
import com.nullandkale.nullspace.core.ChunkHolds;
import com.nullandkale.nullspace.core.operations.NotReady;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.ownership.CrewRelease;
import com.nullandkale.nullspace.gameplay.ownership.ShipStorage;
import com.nullandkale.nullspace.gameplay.ownership.ShipStorageGameTest;
import com.nullandkale.nullspace.gameplay.ownership.ShipTitles;
import com.nullandkale.nullspace.gameplay.pads.PadComputers;
import com.nullandkale.nullspace.gameplay.pads.PadRegistry;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.gameplay.ship.ShipMessages;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.systems.SystemsUpgrade;
import com.nullandkale.nullspace.gameplay.travel.BuildJournal;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestVessels;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets;
import com.nullandkale.nullspace.worldgen.ships.ShipBlueprints;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.stream.StreamSupport;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.*;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

public final class ShipYardGameTest
{
    private static CompoundTag delivered(ServerPlayer player, BlockPos beacon, String preset)
    {
        // The tests call this once their pads' areas have loaded (see later), so the delivery runs at once.
        var server = player.level().getServer();
        var result = ShipYardService.deliver(player, beacon, preset);
        BuildJournal.flushPending(server);
        return result;
    }

    @GameTest(maxTicks = 300)
    public void plantedCatalogRoomsKeepTheirSoilAndWaterAfterFluidTicks(GameTestHelper ctx)
    {
        var planted = new LinkedHashMap<BlockPos, Map<BlockPos, BlockState>>();
        for (var preset : ShipBlueprints.PRESETS)
        {
            var blocks = ShipBlueprints.blocks(preset);
            if (blocks.values().stream().noneMatch(s -> s.is(Blocks.WATER)))
                continue;
            var f = fixture(ctx, 32, 32);
            var origin = ShipBlueprints.origin(preset, PadComputers.inspect(ctx.getLevel(), f.beacon()).pad(), 32);
            planted.put(origin, blocks);
            for (var entry : blocks.entrySet())
                ctx.getLevel().setBlock(origin.offset(entry.getKey()), entry.getValue(), 18);
            for (var entry : blocks.entrySet())
                if (entry.getValue().is(Blocks.WATER))
                    ctx.getLevel().scheduleTick(origin.offset(entry.getKey()), Fluids.WATER, 1);
        }
        ctx.assertTrue(!planted.isEmpty(), "Exercise actual fixed catalog designs containing water");
        // The planted water spills, if it is going to, through its fluid ticks: wait until none is left scheduled anywhere round the ships. The soil's own
        // rule is its random tick, which comes rarely: give each block of it one now, as the world would.
        var level = ctx.getLevel();
        TestWaits.describing(ctx, () -> "the planted water's scheduled fluid ticks running out");
        TestWaits.until(ctx, () -> planted.keySet().stream().noneMatch(origin -> StreamSupport.stream(BlockPos.betweenClosed(origin.offset(-1, -1, -1), origin.offset(32, 32, 32)).spliterator(), false).anyMatch(at -> level.getFluidTicks().hasScheduledTick(at, Fluids.WATER) || level.getFluidTicks().hasScheduledTick(at, Fluids.FLOWING_WATER))), () ->
        {
            for (var ship : planted.entrySet())
                for (var entry : ship.getValue().entrySet())
                    if (entry.getValue().is(Blocks.FARMLAND))
                    {
                        var at = ship.getKey().offset(entry.getKey());
                        level.getBlockState(at).randomTick(level, at, level.getRandom());
                    }
            for (var ship : planted.entrySet())
            {
                var origin = ship.getKey();
                var blocks = ship.getValue();
                for (var entry : blocks.entrySet())
                    if (entry.getValue().is(Blocks.FARMLAND))
                        ctx.assertTrue(ctx.getLevel().getBlockState(origin.offset(entry.getKey())).is(Blocks.FARMLAND), "Farm soil survives furnishing and native ticks");
                    else if (entry.getValue().is(Blocks.WATER))
                    {
                        var fluid = level.getFluidState(origin.offset(entry.getKey()));
                        ctx.assertTrue(fluid.is(FluidTags.WATER) && fluid.isSource(), "Every planted source remains in its channel at " + entry.getKey());
                    }
                for (var at : BlockPos.betweenClosed(origin.offset(-1, -1, -1), origin.offset(32, 32, 32)))
                    if (ctx.getLevel().getFluidState(at).is(FluidTags.WATER))
                        ctx.assertTrue(blocks.getOrDefault(at.subtract(origin), Blocks.AIR.defaultBlockState()).is(Blocks.WATER), "Water stays in its planted channel at " + at);
            }
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 300)
    public void tinyCatalogDeliveryFitsSixteenBlockPads(GameTestHelper ctx)
    {
        var fixtures = new LinkedHashMap<ShipBlueprints.Preset, Fixture>();
        for (var preset : ShipBlueprints.PRESETS.stream().filter(ShipBlueprints.Preset::tiny).toList())
            fixtures.put(preset, fixture(ctx, 16, 16));
        later(ctx, () ->
        {
            for (var entry : fixtures.entrySet())
            {
                var preset = entry.getKey();
                var f = entry.getValue();
                var ship = delivered(f.player(), f.beacon(), preset.id());
                ctx.assertTrue(ship.getStringOr("blueprint", "").equals(preset.id()), "Beacon delivers the requested tiny design");
                ctx.assertTrue(FuelSystem.available(ctx.getLevel(), ship) > 0 && ShipSystems.enabled(ship), "Compact delivery is fueled and powered");
                var scan = ShipService.inspect(ctx.getLevel(), WorldStore.pos(ship, "controller")).scan();
                ctx.assertTrue(scan.blocks().size() == ShipBlueprints.blocks(preset).size(), "Compact pad does not join the hull to its computer or beacon");
            }
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 600)
    public void tinyShipStorageReturnsCargoAndConsumesItsTitleOnACompactPad(GameTestHelper ctx)
    {
        var f = fixture(ctx, 16, 16);
        var player = ShipStorageGameTest.player(ctx, 323);
        var computer = f.base().offset(-1, 1, 8);
        player.teleportTo(ctx.getLevel(), computer.getX() - .5, computer.getY(), computer.getZ() + .5, Set.of(), -90, 0, true);
        // Delivery, storage and recall are each one operation: every step runs when the one before it is over.
        later(ctx, () ->
        {
            // A player in survival pays for the ship (shipyard.md: prices).
            player.getInventory().add(new ItemStack(SpaceMaterials.GREEN_GEM_BLOCK.asItem(), ShipBlueprints.get("rivet_spark").price()));
            var ship = delivered(player, f.beacon(), "rivet_spark");
            CrewRelease.authorize(ship, player);
            String id = ship.getStringOr("id", "");
            String selection = ShipStorage.candidates(player, computer).getFirst().id().replace("-", "");
            var origin = WorldStore.pos(ship, "controller").subtract(ShipBlueprints.get("rivet_spark").helm());
            ((Container) ctx.getLevel().getBlockEntity(origin.offset(7, 1, 7))).setItem(0, new ItemStack(Items.DIAMOND, 7));
            String notice = ShipStorage.store(player, computer, selection, null);
            ctx.assertTrue(notice.startsWith("Storing"), notice);
            TestWaits.onCurrent(ctx, ShipStorage.RECALL, id, () ->
            {
                var stored = WorldStore.get(ctx.getLevel().getServer()).repository().find(id);
                ctx.assertTrue(ShipTitles.stored(stored), "Tiny ship reaches storage");
                ctx.assertTrue(ShipTitles.holds(player, stored), "Storage awards its title");
                String response = ShipStorage.request(player, computer, selection, null);
                ctx.assertTrue(response.startsWith("Recall requested"), response);
                TestWaits.onCurrent(ctx, ShipStorage.RECALL, id, () ->
                {
                    var current = WorldStore.get(ctx.getLevel().getServer()).repository().find(id);
                    ctx.assertTrue(!ShipTitles.stored(current), "Deployment returns the same tiny identity");
                    ctx.assertTrue(!ShipTitles.holds(player, current), "Deployment consumes the carried matching title");
                    ctx.assertTrue(ShipSystems.connected(ctx.getLevel(), current).stream().map(ctx.getLevel()::getBlockEntity).filter(Container.class::isInstance).map(Container.class::cast).anyMatch(c -> c.countItem(Items.DIAMOND) == 7), "Cargo survives rotated compact-pad deployment");
                    var port = DockingPorts.firstPort(ctx.getLevel(), current);
                    ctx.assertTrue(port != null && port.facing() == Direction.WEST, "Main entrance faces the west Pad Computer");
                    ctx.getLevel().getServer().getPlayerList().remove(player);
                    ctx.succeed();
                });
            });
        });
    }

    @GameTest(maxTicks = 300)
    public void dismantlingShipAndReplacingBeaconFreesPadWithoutReusingItsSavedIdentity(GameTestHelper ctx)
    {
        var f = fixture(ctx, HAULER, 32);
        later(ctx, () ->
        {
            var level = ctx.getLevel();
            var server = level.getServer();
            var store = WorldStore.get(server);
            var old = delivered(f.player(), f.beacon(), "rivet_hauler");
            String id = old.getStringOr("id", "");
            var bounds = WorldStore.bounds(old);
            for (var at : BlockPos.betweenClosed(bounds.min(), bounds.max()))
            {
                level.removeBlockEntity(at);
                level.setBlock(at, Blocks.AIR.defaultBlockState(), 18);
            }
            // The item frames of a designed ship come off with its walls.
            for (var entity : HullEntities.inBox(level, Entity.class, bounds.box()).stream().filter(e -> !(e instanceof Player)).toList())
                entity.discard();
            level.setBlock(f.beacon(), Blocks.AIR.defaultBlockState(), 18);
            level.setBlock(f.beacon(), ModBlocks.SHIP_BEACON.defaultBlockState(), 18);
            // A remnant outside the smaller replacement blueprint still prevents wiping the old
            // record.
            var remnant = bounds.max();
            level.setBlock(remnant, Blocks.IRON_BLOCK.defaultBlockState(), 18);
            ctx.assertTrue(ShipYardService.preview(f.player(), f.beacon(), "rivet_bolt").readiness() == 0, "A larger ship's remaining construction cannot be discarded for a smaller delivery");
            ctx.assertTrue(store.repository().find(id) != null, "Blocked delivery keeps original metadata");
            level.setBlock(remnant, Blocks.AIR.defaultBlockState(), 18);
            var offline = new CompoundTag();
            offline.putString("id", UUID.randomUUID().toString());
            old.getListOrEmpty("crew").add(offline);
            var offlineMessage = ShipYardService.preview(f.player(), f.beacon(), "rivet_bolt").message();
            ctx.assertTrue(offlineMessage.contains("offline players aboard"), "An offline passenger is never silently evicted: " + offlineMessage);
            old.getListOrEmpty("crew").clear();
            old.put("dock", new CompoundTag());
            ctx.assertTrue(ShipYardService.preview(f.player(), f.beacon(), "rivet_bolt").readiness() == 0, "A docking connection is never erased by delivery");
            old.remove("dock");
            ctx.assertTrue(ShipYardService.preview(f.player(), f.beacon(), "rivet_bolt").readiness() == 1, "An entirely dismantled ship no longer occupies its pad, even with its saved record");
            ctx.assertTrue(store.repository().find(id) != null, "Preview does not delete ship records");
            var replacement = delivered(f.player(), f.beacon(), "rivet_bolt");
            ctx.assertTrue(!replacement.getStringOr("id", "").equals(id) && store.repository().find(id) == null, "Delivery replaces the obsolete assignment with a fresh identity");
            var disk = WorldStore.read(store.storeFile());
            ctx.assertTrue(disk.getListOrEmpty("ships").stream().noneMatch(t -> ((CompoundTag) t).getStringOr("id", "").equals(id)), "Released assignment stays removed after saving");
            rejects(ctx, () -> delivered(f.player(), f.beacon(), "rivet_bolt"), "Clear the pad");
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 300)
    public void deliveryTakesItsPriceInGreenGemBlocksOnlyWhenTheShipStands(GameTestHelper ctx)
    {
        var f = fixture(ctx, 32, 32);
        // A real player in survival: the fixture's mock player is always in creative, which pays nothing.
        var buyer = ShipStorageGameTest.player(ctx, 325);
        buyer.teleportTo(ctx.getLevel(), f.base().getX() - 2.5, f.base().getY() + 1, f.base().getZ() + 1.5, Set.of(), 0, 0, true);
        later(ctx, () ->
        {
            var level = ctx.getLevel();
            var gems = SpaceMaterials.GREEN_GEM_BLOCK.asItem();
            var spark = ShipBlueprints.get("rivet_spark");
            ctx.assertTrue(spark.price() == 16 && ShipBlueprints.get("endgame_testbed").price() == 256, "A tiny ship costs 16 green gem blocks and the Endgame Testbed 256");
            ctx.assertTrue(ShipYardService.preview(f.player(), f.beacon(), spark.id()).message().contains("free in creative"), "A creative player is shown that they pay nothing");
            buyer.getInventory().clearContent();
            buyer.getInventory().add(new ItemStack(gems, 15));
            var shortOf = ShipYardService.preview(buyer, f.beacon(), spark.id());
            ctx.assertTrue(shortOf.readiness() == 0 && shortOf.message().contains("you carry 15") && shortOf.message().contains("Bring 1 more"), "The beacon shows the price, what the buyer carries and what is missing: " + shortOf.message());
            rejects(ctx, () -> delivered(buyer, f.beacon(), spark.id()), "Bring 1 more");
            ctx.assertTrue(buyer.getInventory().countItem(gems) == 15, "A buyer who carries too few keeps them all");
            buyer.getInventory().add(new ItemStack(gems, 6));
            var pad = PadComputers.inspect(level, f.beacon()).pad();
            var blocker = new BlockPos((pad.minX() + pad.maxX()) / 2, pad.y() + 1, (pad.minZ() + pad.maxZ()) / 2);
            level.setBlock(blocker, Blocks.STONE.defaultBlockState(), 18);
            rejects(ctx, () -> delivered(buyer, f.beacon(), spark.id()), "Clear the pad");
            ctx.assertTrue(buyer.getInventory().countItem(gems) == 21, "A delivery refused for its pad takes nothing");
            level.setBlock(blocker, Blocks.AIR.defaultBlockState(), 18);
            var ship = delivered(buyer, f.beacon(), spark.id());
            ctx.assertTrue(ship.getStringOr("blueprint", "").equals(spark.id()), "The paid ship is delivered");
            ctx.assertTrue(buyer.getInventory().countItem(gems) == 5, "Exactly the price is taken once the ship stands");
            ctx.getLevel().getServer().getPlayerList().remove(buyer);
            ctx.succeed();
        });
    }

    private record Fixture(BlockPos base, BlockPos beacon, ServerPlayer player)
    {}

    /** The pad widths the two designs these tests deliver need. */
    private static final int BOLT = ShipBlueprints.get("rivet_bolt").width(), HAULER = ShipBlueprints.get("rivet_hauler").width();

    private static Fixture fixture(GameTestHelper ctx, int width, int depth)
    {
        return fixture(ctx, ctx.getLevel(), 70, width, depth);
    }

    /** A registered pad with a Ship Beacon beside it and a player at the beacon, in {@code level} at height {@code y}. */
    private static Fixture fixture(GameTestHelper ctx, ServerLevel level, int y, int width, int depth)
    {
        var base = TestPlaces.ground(ctx, y);
        for (int x = -1; x <= width; x++)
            for (int z = -1; z <= depth; z++)
                level.getChunk(base.offset(x, 0, z));
        try
        {
            ShipYard.buildPad(level, base, width, depth, "YardTest " + UUID.randomUUID().toString().substring(0, 8));
        }
        catch (IOException error)
        {
            throw new RuntimeException(error);
        }
        for (int x = (base.getX() - 1) >> 4; x <= (base.getX() + width) >> 4; x++)
            for (int z = (base.getZ() - 1) >> 4; z <= (base.getZ() + depth) >> 4; z++)
                ChunkHolds.hold(level, x, z);
        var beacon = base.offset(-1, 1, 1);
        level.setBlock(beacon, ModBlocks.SHIP_BEACON.defaultBlockState(), 18);
        var player = ctx.makeMockServerPlayerInLevel();
        player.teleportTo(level, base.getX() - 2.5, base.getY() + 1, base.getZ() + 1.5, Set.of(), 0, 0, true);
        PADS.computeIfAbsent(ctx, ignored -> new ArrayList<>()).add(new PadArea(level, new HullScan.Bounds(base.offset(-1, 0, -1), base.offset(width, 64, depth))));
        return new Fixture(base, beacon, player);
    }

    @FunctionalInterface
    private interface Checked
    {
        void run() throws Exception;
    }

    /** Every pad a test has made, with the sky above it: the delivery area whose creatures and items must load first. */
    private static final Map<GameTestHelper, List<PadArea>> PADS = Collections.synchronizedMap(new WeakHashMap<>());

    private record PadArea(ServerLevel level, HullScan.Bounds bounds)
    {}

    /** Runs {@code action} once every pad of this test has its creatures and items (an area-load operation for each pad). */
    private static void later(GameTestHelper ctx, Checked action)
    {
        var loads = new ArrayList<Operation>();
        for (var pad : List.copyOf(PADS.getOrDefault(ctx, List.of())))
            loads.add(HullEntities.load(pad.level(), pad.bounds()));
        TestWaits.onAll(ctx, loads, () ->
        {
            try
            {
                action.run();
            }
            catch (Exception error)
            {
                throw new RuntimeException(error);
            }
        });
    }

    private static void rejects(GameTestHelper ctx, Runnable action, String text)
    {
        try
        {
            action.run();
            throw new AssertionError("Expected rejection: " + text);
        }
        catch (NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException expected)
        {
            ctx.assertTrue(expected.getMessage().toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT)), "Friendly rejection should explain " + text + ": " + expected.getMessage());
        }
    }

    @GameTest(maxTicks = 500)
    public void everyBlueprintIsConnectedSealedWalkableAndHasClearEngines(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        int i = 0;
        for (var p : ShipBlueprints.PRESETS)
        {
            var f = fixture(ctx, 32, 32);
            var pad = PadComputers.inspect(level, f.beacon()).pad();
            var at = ShipBlueprints.origin(p, pad, 32);
            var plan = ShipBlueprints.blocks(p);
            ctx.assertTrue(plan.equals(ShipBlueprints.blocks(p)), "Blueprints are deterministic");
            for (var entry : plan.entrySet())
                level.setBlock(at.offset(entry.getKey()), entry.getValue(), 18);
            var scan = HullScan.inspect(level, at.offset(p.helm()), pad, true);
            var attached = new HashSet<>(scan.blocks());
            var loose = plan.entrySet().stream().filter(e -> !attached.contains(at.offset(e.getKey()))).limit(6).map(e -> e.getKey().toShortString() + " " + e.getValue().getBlock().getName().getString()).toList();
            ctx.assertTrue(scan.blocks().size() == plan.size(), "Every block is attached on " + p.name() + ": " + (plan.size() - scan.blocks().size()) + " loose, such as " + loose);
            for (var supplyAt : scan.blocks())
                if (level.getBlockState(supplyAt).is(ModBlocks.AIR_SUPPLY))
                {
                    var outlet = supplyAt.relative(level.getBlockState(supplyAt).getValue(HorizontalDirectionalBlock.FACING));
                    ctx.assertTrue(level.getBlockState(outlet).isAir(), "Air supply outlet is clear on " + p.name() + " at " + supplyAt + " -> " + outlet + ": " + level.getBlockState(outlet));
                }
            ctx.assertTrue(scan.pressure().breathable(scan.boarding()), "Bridge has sealed standing room on " + p.name());
            ctx.assertTrue(scan.blocks().stream().filter(pos -> ModBlocks.navigation(level.getBlockState(pos))).count() == 1, "Each preset has exactly one helm");
            for (var block : List.of(ModBlocks.GENERATOR, ModBlocks.BATTERY, ModBlocks.AIR_SUPPLY, ModBlocks.TERMINAL, ModBlocks.LOCAL_SCANNER, ModBlocks.CAMERA, ModBlocks.MONITOR))
                ctx.assertTrue(scan.blocks().stream().anyMatch(pos -> level.getBlockState(pos).is(block)), p.name() + " includes " + ShipMessages.block(block));
            var ship = ShipTopology.resolve(level, at.offset(p.helm()));
            try
            {
                for (var position : scan.blocks())
                    FuelSystem.provision(level, position, 64);
                SystemsUpgrade.upgrade(level, ship);
                ShipSystems.stepNow(level, ship);
                var ports = DockingPorts.ports(level, ship);
                ctx.assertTrue(ports.size() == 1, p.name() + " includes one valid docking airlock");
                var port = DockingPorts.firstPort(level, ship);
                ctx.assertTrue(port.facing() == Direction.NORTH && port.anchors().size() >= 2 && level.getBlockState(port.outer()).getBlock() instanceof DoorBlock && port.inner().equals(port.outer()) && level.getBlockState(port.outer().below()).is(ModBlocks.DOCKING_BASE), p.name() + " has a powered compact docking door with a single base");
            }
            finally
            {
                TestVessels.remove(level.getServer(), ship);
            }
        }
        ctx.succeed();
    }

    @GameTest(maxTicks = 500)
    public void exactSizePadsKeepComputersOnAllFourEdgesDisconnectedFromTheHull(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        for (var preset : ShipBlueprints.PRESETS)
        {
            var f = fixture(ctx, preset.width(), preset.depth());
            for (var local : List.of(new BlockPos(preset.width() / 2, 1, -1), new BlockPos(preset.width(), 1, preset.depth() / 2), new BlockPos(preset.width() / 2, 1, preset.depth())))
                level.setBlock(f.base().offset(local), PadComputers.BLOCK.defaultBlockState(), 18);
            var pad = PadComputers.inspect(level, f.beacon()).pad();
            var origin = ShipBlueprints.origin(preset, pad, 32);
            for (var entry : ShipBlueprints.blocks(preset).entrySet())
                level.setBlock(origin.offset(entry.getKey()), entry.getValue(), 18);
            var scan = HullScan.inspect(level, origin.offset(preset.helm()), pad, true);
            ctx.assertTrue(scan.blocks().stream().noneMatch(at -> level.getBlockState(at).is(PadComputers.BLOCK) || level.getBlockState(at).is(ModBlocks.SHIP_BEACON)), "Minimum-sized " + preset.name() + " never captures its ground controllers");
        }
        ctx.succeed();
    }

    @GameTest(maxTicks = 500)
    public void reregisteredPadRetainsUpgradedShipIdentityAndPreflightState(GameTestHelper ctx)
    {
        var f = fixture(ctx, HAULER, 32);
        later(ctx, () ->
        {
            var player = f.player();
            var level = player.level();
            var server = level.getServer();
            var ship = delivered(player, f.beacon(), "rivet_hauler");
            var id = ship.getStringOr("id", "");
            var helm = WorldStore.pos(ship, "controller");
            var savedSystems = ship.getCompoundOrEmpty("systems").copy();
            String name = ship.getStringOr("home", "");
            ctx.assertTrue(name.equals(player.getPlainTextName() + "'s " + ShipBlueprints.get("rivet_hauler").name()), "A bought ship is named for its buyer and design, not its pad: " + name);
            var pads = PadRepository.get(server);
            var oldPad = pads.id(ship.getStringOr("homeId", ""));
            var replacement = new PadRegistry.Pad(UUID.randomUUID().toString(), "Re-registered yard", oldPad.dimension(), oldPad.computer(), oldPad.bounds());
            pads.replace(pads.all().stream().map(p -> p.id().equals(oldPad.id()) ? replacement : p).toList());
            LongSupplier records = () -> WorldStore.get(server).ships().stream().filter(t -> ((CompoundTag) t).getStringOr("id", "").equals(id)).count();
            for (int attempt = 0; attempt < 8; attempt++)
            {
                var resolved = ShipTopology.resolve(level, helm);
                var inspected = ShipService.preflight(level, helm);
                ctx.assertTrue(resolved == ship && inspected.vessel() == ship && resolved.getStringOr("id", "").equals(id) && resolved.getStringOr("homeId", "").equals(replacement.id()) && resolved.getCompoundOrEmpty("systems").equals(savedSystems) && records.getAsLong() == 1, "Repeated engineering/preflight lookup keeps one upgraded identity after" + " re-registration");
            }
            // In the December 12 playtest two ships on pads named alike were both called "Landing pad 2".
            ctx.assertTrue(ship.getStringOr("home", "").equals(name), "A ship keeps its name when its pad changes: " + ship.getStringOr("home", ""));
            WorldStore.get(server).save();
            var disk = WorldStore.read(WorldStore.get(server).storeFile());
            var persisted = disk.getListOrEmpty("ships").stream().map(t -> (CompoundTag) t).filter(t -> t.getStringOr("id", "").equals(id)).findFirst().orElseThrow();
            ctx.assertTrue(persisted.getCompoundOrEmpty("systems").equals(savedSystems), "Battery, air, device identities and allocations survive the real save");
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 500)
    public void freeDeliveryCreatesOnePersistentPoweredShipAndNeverReplacesIt(GameTestHelper ctx) throws IOException
    {
        var f = fixture(ctx, HAULER, 32);
        later(ctx, () ->
        {
            var p = f.player();
            int xp = p.experienceLevel;
            var ship = delivered(p, f.beacon(), "rivet_hauler");
            ctx.assertTrue(p.experienceLevel == xp && p.getInventory().isEmpty(), "No money, experience or materials are consumed");
            ctx.assertTrue(ShipSystems.enabled(ship), "Delivered ships have finite systems enabled");
            var generators = ShipSystems.equipment(p.level(), ship).stream().filter(at -> p.level().getBlockState(at).is(ModBlocks.GENERATOR)).toList();
            ctx.assertTrue(!generators.isEmpty() && generators.stream().allMatch(at -> p.level().getBlockEntity(at) instanceof Container machine && machine.getItem(3).is(Items.COAL) && machine.getItem(3).getCount() == FuelSystem.STARTING_COAL), "Every generator of a bought ship holds the starting coal, like a starting ship's (playtest, December 12: they held 64)");
            ctx.assertTrue(DockingPorts.firstPort(p.level(), ship).anchors().size() >= 2, "The actual delivered ship has an operational powered docking airlock");
            ctx.assertTrue(ship.getStringOr("blueprint", "").equals("rivet_hauler"), "Selected design is persisted");
            var before = ship.copy();
            rejects(ctx, () -> delivered(p, f.beacon(), "rivet_bolt"), "clear");
            ctx.assertTrue(before.equals(ship), "A second call preserves the delivered ship");
            var saved = WorldStore.read(WorldStore.get(p.level().getServer()).storeFile());
            ctx.assertTrue(saved.getListOrEmpty("ships").stream().anyMatch(tag -> ((CompoundTag) tag).getStringOr("id", "").equals(ship.getStringOr("id", ""))), "Ship identity survives real compressed NBT");
            ctx.succeed();
        });
    }

    /**
     * A ship bought on another planet is in that planet's local space: its helm plans from there. In the December 12 playtest a ship bought on Naridia I took
     * Terra's (the default), offered Sol / Terra as near, and stopped in orbit when the jump turned out to be out of range.
     */
    @GameTest(maxTicks = 500)
    public void aShipBoughtOnAnotherPlanetIsInThatPlanetsLocalSpace(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        String zone = LocalSpaces.destinations(server).stream().map(LocalSpaces.Destination::id).filter(id -> !id.equals(LocalSpaces.HOME)).filter(id -> PlanetSurfaces.dimension(server, id) != null && server.getLevel(PlanetSurfaces.dimension(server, id)) != null).findFirst().orElseThrow(() -> new AssertionError("Some planet other than Terra has a surface"));
        var planet = server.getLevel(PlanetSurfaces.dimension(server, zone));
        // High enough to clear any mountain of the planet's terrain, low enough for the delivery's sky.
        var f = fixture(ctx, planet, 250, BOLT, 32);
        later(ctx, () ->
        {
            var ship = delivered(f.player(), f.beacon(), "rivet_bolt");
            ctx.assertTrue(ship.getStringOr("localSpace", "").equals(zone), "The bought ship is in " + zone + ", where it stands: " + ship.getStringOr("localSpace", "(none, which reads as Terra)"));
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 100)
    public void obstructionsFluidsEntitiesAndBadSizesRejectBeforeAnyConstruction(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var f = fixture(ctx, BOLT, 32);
        later(ctx, () ->
        {
            rejects(ctx, () -> delivered(f.player(), f.beacon(), "rivet_ranger"), "needs");
            var obstruction = f.base().offset(4, 60, 4);
            level.setBlock(obstruction, Blocks.GLASS.defaultBlockState(), 18);
            rejects(ctx, () -> delivered(f.player(), f.beacon(), "rivet_bolt"), "Glass");
            ctx.assertTrue(level.getBlockState(obstruction).is(Blocks.GLASS), "High glass is preserved");
            level.setBlock(obstruction, Blocks.AIR.defaultBlockState(), 18);
            var wet = f.base().offset(4, 1, 4);
            level.setBlock(wet, Blocks.WATER.defaultBlockState(), 18);
            rejects(ctx, () -> delivered(f.player(), f.beacon(), "rivet_bolt"), "Water");
            level.setBlock(wet, Blocks.AIR.defaultBlockState(), 18);
            var pig = EntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
            pig.setPos(wet.getX() + .5, wet.getY(), wet.getZ() + .5);
            level.addFreshEntity(pig);
            rejects(ctx, () -> delivered(f.player(), f.beacon(), "rivet_bolt"), "Pig");
            pig.discard();
            ctx.assertTrue(level.getBlockState(wet).isAir(), "Rejected deliveries place no hull blocks");
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 500)
    public void interruptedDeliveryRollsBackItsHullAndRecordsWithoutDuplicateShips(GameTestHelper ctx) throws IOException
    {
        var f = fixture(ctx, BOLT, 32);
        later(ctx, () ->
        {
            var old = ShipYardService.placementObserver;
            try
            {
                ShipYardService.placementObserver = count ->
                {
                    if (count == 7)
                        throw new IllegalStateException("injected placement interruption");
                };
                try
                {
                    delivered(f.player(), f.beacon(), "rivet_bolt");
                    throw new AssertionError("Expected injected interruption");
                }
                catch (IllegalStateException expected)
                {
                    ctx.assertTrue(expected.getMessage().contains("injected"), "Placement seam reached");
                }
            }
            finally
            {
                ShipYardService.placementObserver = old;
            }
            var store = WorldStore.get(f.player().level().getServer());
            var disk = WorldStore.read(store.storeFile());
            var preset = ShipBlueprints.get("rivet_bolt");
            var origin = ShipBlueprints.origin(preset, PadComputers.inspect(f.player().level(), f.beacon()).pad(), 32);
            for (var at : ShipBlueprints.blocks(preset).keySet())
                ctx.assertTrue(f.player().level().getBlockState(origin.offset(at)).isAir(), "Rollback clears every partially placed hull block");
            var ship = delivered(f.player(), f.beacon(), "rivet_bolt");
            String order = ship.getStringOr("shipyardOrder", "");
            ctx.assertTrue(store.ships().stream().filter(t -> ((CompoundTag) t).getStringOr("shipyardOrder", "").equals(order)).count() == 1, "The retried delivery makes exactly one ship");
            ctx.succeed();
        });
    }

    @GameTest
    public void beaconSessionsRejectForgedCatalogsCrossPlayerUseAndHelmActions(GameTestHelper ctx)
    {
        var f = fixture(ctx, BOLT, 32);
        var opened = ComputerTerminal.issue(f.player(), f.beacon(), "Ready", "shipyard", "rivet_bolt");
        ctx.assertTrue(opened.destinations().size() == ShipBlueprints.PRESETS.size(), "Server owns all offered designs");
        rejects(ctx, () -> ComputerTerminal.authorize(f.player(), new TerminalPackets.Request(opened.session(), ComputerTerminal.Action.LAUNCH, "", "", -1)), "controller");
        rejects(ctx, () -> ComputerTerminal.authorize(f.player(), new TerminalPackets.Request(opened.session(), ComputerTerminal.Action.SHIP_BUY, "forged", "", -1)), "catalog");
        var other = ctx.makeMockServerPlayerInLevel();
        rejects(ctx, () -> ComputerTerminal.authorize(other, new TerminalPackets.Request(opened.session(), ComputerTerminal.Action.SHIP_BUY, "rivet_bolt", "", -1)), "session");
        var accepted = ComputerTerminal.authorize(f.player(), new TerminalPackets.Request(opened.session(), ComputerTerminal.Action.SHIP_QUOTE, "rivet_hauler", "", -1));
        ctx.assertTrue(accepted.argument().equals("rivet_hauler"), "Rejected forgeries do not consume the legitimate session");
        f.player().level().setBlock(f.beacon(), Blocks.STONE.defaultBlockState(), 18);
        rejects(ctx, () -> ComputerTerminal.authorize(f.player(), new TerminalPackets.Request(opened.session(), ComputerTerminal.Action.SHIP_BUY, "rivet_bolt", "", -1)), "changed");
        ctx.succeed();
    }

    @GameTest(maxTicks = 1000)
    public void showroomIsAdditiveHasAllLaunchableShipsAndPreservesEditsOnRevisit(GameTestHelper ctx) throws IOException
    {
        var server = ctx.getLevel().getServer();
        var yard = ShipYard.ensure(server);
        var level = server.overworld();
        for (int index = 0; index < ShipBlueprints.PRESETS.size(); index++)
        {
            var base = yard.pad(index);
            var preset = ShipBlueprints.PRESETS.get(index);
            var pad = new PadScanner.Pad(base.getX(), base.getX() + 31, base.getY(), base.getZ(), base.getZ() + 31);
            HullScan.inspect(level, ShipBlueprints.origin(preset, pad, 32).offset(preset.helm()), pad, true);
        }
        for (int index = 0; index < 3; index++)
        {
            var base = yard.delivery(index);
            ctx.assertTrue(level.getBlockState(base.offset(10, 1, 10)).isAir(), "Delivery bay starts empty");
            ctx.assertTrue(level.getBlockState(base.offset(-1, 1, 1)).is(ModBlocks.SHIP_BEACON), "Delivery bay includes beacon");
        }
        var edited = yard.delivery(0).offset(2, 1, 2);
        level.setBlock(edited, Blocks.DIAMOND_BLOCK.defaultBlockState(), 18);
        ctx.assertTrue(ShipYard.ensure(server).equals(yard) && level.getBlockState(edited).is(Blocks.DIAMOND_BLOCK), "Visits never regenerate player changes");
        ctx.succeed();
    }

    @GameTest(maxTicks = 100)
    public void facingNeverChangesThePadAndStandingInsidePreventsDelivery(GameTestHelper ctx)
    {
        var f = fixture(ctx, BOLT, 32);
        later(ctx, () ->
        {
            var level = ctx.getLevel();
            var bounds = PadComputers.inspect(level, f.beacon()).pad();
            for (var direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST))
            {
                level.setBlock(f.beacon(), ModBlocks.SHIP_BEACON.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, direction), 18);
                ctx.assertTrue(PadComputers.inspect(level, f.beacon()).pad().equals(bounds), "Beacon facing is cosmetic");
            }
            f.player().teleportTo(level, f.base().getX() + 3.5, f.base().getY() + 1, f.base().getZ() + 3.5, Set.of(), 0, 0, true);
            rejects(ctx, () -> delivered(f.player(), f.beacon(), "rivet_bolt"), "Move");
            f.player().teleportTo(level, f.base().getX() - 2.5, f.base().getY() + 1, f.base().getZ() + 1.5, Set.of(), 0, 0, true);
            level.setBlock(f.base().offset(-1, 0, 4), Blocks.AIR.defaultBlockState(), 18);
            rejects(ctx, () -> delivered(f.player(), f.beacon(), "rivet_bolt"), "cobblestone");
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 500)
    public void failedIntentSaveNeverStartsBuildingAndCanBeRetried(GameTestHelper ctx)
    {
        var f = fixture(ctx, BOLT, 32);
        later(ctx, () ->
        {
            var store = WorldStore.get(f.player().level().getServer());
            var file = store.storeFile();
            store.save();
            var previous = WorldStore.writeObserver;
            try
            {
                WorldStore.writeObserver = progress ->
                {
                    if (progress.stage().equals("PREPARED") && progress.file().getParent().getFileName().toString().equals("transfers"))
                        throw new IllegalStateException("intent disk failure");
                };
                try
                {
                    delivered(f.player(), f.beacon(), "rivet_bolt");
                    throw new AssertionError("Delivery must stop when the intent cannot be saved");
                }
                catch (IllegalStateException expected)
                {
                    ctx.assertTrue(expected.getMessage().equals("intent disk failure"), "Original save failure is reported");
                }
            }
            finally
            {
                WorldStore.writeObserver = previous;
            }
            var preset = ShipBlueprints.get("rivet_bolt");
            var origin = ShipBlueprints.origin(preset, PadComputers.inspect(f.player().level(), f.beacon()).pad(), 32);
            for (var at : ShipBlueprints.blocks(preset).keySet())
                ctx.assertTrue(f.player().level().getBlockState(origin.offset(at)).isAir(), "No ship blocks are placed before a durable intent");
            var delivered = delivered(f.player(), f.beacon(), "rivet_bolt");
            ctx.assertTrue(delivered.getStringOr("blueprint", "").equals("rivet_bolt"), "Buyer can retry after storage recovers");
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 500)
    public void failedSharedSaveKeepsTheHullLockedUntilTheSameDeliveryCanCommit(GameTestHelper ctx)
    {
        var f = fixture(ctx, BOLT, 32);
        later(ctx, () ->
        {
            var server = f.player().level().getServer();
            var store = WorldStore.get(server);
            var delivered = ShipYardService.deliver(f.player(), f.beacon(), "rivet_bolt");
            String id = delivered.getStringOr("id", "");
            var previous = WorldStore.writeObserver;
            var injected = new AtomicBoolean();
            try
            {
                WorldStore.writeObserver = progress ->
                {
                    if (progress.file().getFileName().toString().startsWith("ships-") && injected.compareAndSet(false, true))
                        throw new IllegalStateException("shared save disk failure");
                };
                boolean failed = false;
                try
                {
                    BuildJournal.flushPending(server);
                }
                catch (IllegalStateException expected)
                {
                    failed = expected.getMessage().equals("shared save disk failure");
                }
                ctx.assertTrue(failed && injected.get(), "The real shared save reports its injected failure");
            }
            finally
            {
                WorldStore.writeObserver = previous;
            }
            ctx.assertTrue(store.repository().find(id) != null, "A failed shared save keeps the delivery");
            ctx.assertTrue(BuildJournal.pending(server, id), "The uncommitted delivery stays locked for retry");
            var preset = ShipBlueprints.get("rivet_bolt");
            var origin = ShipBlueprints.origin(preset, PadComputers.inspect(f.player().level(), f.beacon()).pad(), 32);
            for (var entry : ShipBlueprints.blocks(preset).entrySet())
                ctx.assertTrue(f.player().level().getBlockState(origin.offset(entry.getKey())).equals(entry.getValue()), "A temporary save failure never tears down a delivered hull");
            BuildJournal.flushPending(server);
            ctx.assertTrue(!BuildJournal.pending(server, id), "A successful retry releases the same delivery");
            var disk = WorldStore.read(store.storeFile());
            ctx.assertTrue(disk.getListOrEmpty("ships").stream().anyMatch(t -> ((CompoundTag) t).getStringOr("id", "").equals(id)), "The original identity is durable after retry");
            ctx.succeed();
        });
    }
}
