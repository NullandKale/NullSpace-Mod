package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.sound.ShipSounds;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.testing.TestPads;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

/**
 * A breached cabin on an airless world hisses at the breach. A suited crew member breathing from the suit hears only the quiet suit chime; once the suit is off
 * and their air runs out, the low-air alarm sounds.
 */
public final class AirSoundsGameTest
{
    /** The loops this test's player hears: other tests' ships play theirs on the same server. */
    private static List<ShipSounds.Loop> loops(MinecraftServer server, ServerPlayer listener)
    {
        var out = new ArrayList<ShipSounds.Loop>();
        AirSounds.loops(server, loop ->
        {
            // A loop without a listener list is heard by whoever is near it.
            if (loop.listeners() != null ? loop.listeners().contains(listener) : loop.level() == listener.level() && loop.at().distanceTo(listener.position()) < 64)
                out.add(loop);
        });
        return out;
    }

    private static void suit(ServerPlayer player, boolean on)
    {
        var parts = new net.minecraft.world.item.Item[]{com.nullandkale.nullspace.content.ModBlocks.HELMET, com.nullandkale.nullspace.content.ModBlocks.CHEST, com.nullandkale.nullspace.content.ModBlocks.LEGS, com.nullandkale.nullspace.content.ModBlocks.BOOTS};
        var slots = new net.minecraft.world.entity.EquipmentSlot[]{net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET};
        for (int i = 0; i < parts.length; i++)
            player.setItemSlot(slots[i], on ? new net.minecraft.world.item.ItemStack(parts[i]) : net.minecraft.world.item.ItemStack.EMPTY);
    }

    /**
     * The live session of November 27: a fully built ship hissed from the first moment of a new game, with nothing broken. A space start aboard the dev script's
     * ship, left to run its air, must be quiet: no breach, no filling once its rooms are full.
     */
    @GameTest(maxTicks = 1450)
    public void aFreshlyStartedShipInSpaceIsQuiet(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var player = ctx.makeMockServerPlayerInLevel();
        var ship = com.nullandkale.nullspace.gameplay.start.SpaceStart.start(player, new com.nullandkale.nullspace.gameplay.start.WorldStartSettings(true, "halcyon_horizon"));
        ctx.assertTrue(ship != null, "The space start builds its ship");
        var level = (net.minecraft.server.level.ServerLevel) player.level();
        var state = new String[]{"starting"};
        TestWaits.describing(ctx, () -> state[0]);
        // Left to run its air until every room is full and nothing is filling: then it must be quiet and sealed.
        TestWaits.until(ctx, () ->
        {
            var r = ShipSystems.runtime(level, ship);
            state[0] = "player in " + player.level().dimension().identifier() + " at " + player.blockPosition() + ", air steps " + r.airStep + ", rooms " + r.rooms.stream().map(room -> ShipAir.roomPercent(r, room.cells()[0]) + "%").toList();
            return !r.rooms.isEmpty() && r.rooms.stream().allMatch(room -> ShipAir.roomPercent(r, room.cells()[0]) >= 100);
        }, () ->
        {
            var r = ShipSystems.runtime(level, ship);
            var noisy = loops(server, player).stream().filter(l -> l.key().startsWith("air.")).toList();
            var leaking = new ArrayList<String>();
            for (int i = 0; i < r.rooms.size(); i++)
            {
                var room = r.rooms.get(i);
                if (room.leaks() > 0)
                {
                    var grid = ShipSystems.grid(ship);
                    int cell = room.cells()[0];
                    leaking.add("room " + i + " of " + room.cells().length + " cells, " + room.leaks() + " open faces, " + ShipAir.roomPercent(r, cell) + "% air, first cell " + WorldStore.pos(ship, "base").offset(grid.x(cell), grid.y(cell), grid.z(cell)).toShortString());
                }
            }
            var exterior = r.flows.stream().filter(f -> f.exterior()).limit(6).map(f -> "cell " + f.cell() + " amount " + f.amount()).toList();
            ctx.assertTrue(noisy.isEmpty() && leaking.isEmpty(), "A freshly started ship with nothing broken is quiet and sealed: sounds " + noisy.stream().map(l -> l.key() + " " + l.cue() + " at " + l.at()).toList() + ", leaking rooms " + leaking + ", exterior flows " + exterior + " of " + r.flows.stream().filter(f -> f.exterior()).count());
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 2400)
    public void aBreachHissesSuitAirChimesAndOnlySuffocatingSoundsTheAlarm(GameTestHelper ctx) throws Exception
    {
        var server = ctx.getLevel().getServer();
        var luna = server.getLevel(PlanetSurfaces.dimension(server, "sol_luna"));
        var base = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 150);
        var helm = ShipTestFixture.build(luna, base);
        TestPads.register(luna, base.offset(-1, 1, 3), new PadScanner.Pad(base.getX(), base.getX() + 7, base.getY(), base.getZ(), base.getZ() + 7), "Air sound test");
        var ship = ShipTopology.resolve(luna, helm);
        SystemsUpgrade.upgrade(luna, ship);
        var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(com.nullandkale.nullspace.testing.TestPlayers.profile("air-crew"), false);
        var crew = new ServerPlayer(server, ctx.getLevel(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        server.getPlayerList().placeNewPlayer(connection, crew, cookie);
        crew.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        // Alive through the thin air, so the alarm has someone to warn (the alarm skips creative players).
        crew.getAbilities().invulnerable = true;
        crew.onUpdateAbilities();
        crew.teleportTo(luna, base.getX() + 3.5, base.getY() + 3, base.getZ() + 2.5, Set.of(), 0, 0, true);
        var ear = BlockPos.containing(crew.getEyePosition());
        // Once the cabin holds air, open a hole in its wall.
        TestWaits.until(ctx, () -> ShipAir.oxygen(luna, ship, ear) >= 60, () ->
        {
            ctx.assertTrue(loops(server, crew).stream().noneMatch(l -> l.key().startsWith("air.breach:") || l.key().startsWith("alarm.") || l.key().startsWith("air.suit:")), "A sealed cabin full of air is quiet: " + loops(server, crew).stream().map(ShipSounds.Loop::key).toList());
            // A suit with a canister of air: whatever the ship's air line does, the suit keeps them breathing.
            suit(crew, true);
            crew.getInventory().add(new net.minecraft.world.item.ItemStack(com.nullandkale.nullspace.content.ModBlocks.AIR_CANISTER));
            luna.setBlock(base.offset(6, 4, 2), Blocks.AIR.defaultBlockState(), 3);
            TestWaits.until(ctx, () -> loops(server, crew).stream().anyMatch(l -> l.key().startsWith("air.breach:") && (l.cue().equals("air.hiss") || l.cue().equals("air.leak")) && l.at() != null), () ->
            {
                ctx.assertTrue(loops(server, crew).stream().noneMatch(l -> l.key().startsWith("alarm.")), "A breach sounds no alarm of its own: " + loops(server, crew).stream().map(ShipSounds.Loop::key).toList());
                var breach = loops(server, crew).stream().filter(l -> l.key().startsWith("air.breach:")).findFirst().orElseThrow();
                ctx.assertTrue(breach.at().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(base.offset(6, 4, 2))) < 2, "The hiss comes from the breach: " + breach.at());
                // Once the room air is too thin to breathe, the suited crew member breathes from the suit and hears its quiet chime, alone.
                TestWaits.until(ctx, () -> loops(server, crew).stream().anyMatch(l -> l.key().equals("air.suit:" + crew.getUUID()) && l.listeners().equals(List.of(crew)) && l.at() == null), () ->
                {
                    ctx.assertTrue(loops(server, crew).stream().noneMatch(l -> l.key().startsWith("alarm.lowair:")), "Suit air is not an alarm: " + loops(server, crew).stream().map(ShipSounds.Loop::key).toList());
                    // Without the suit their air runs out: only then does the alarm sound, in place of the chime.
                    suit(crew, false);
                    TestWaits.until(ctx, () -> loops(server, crew).stream().anyMatch(l -> l.key().equals("alarm.lowair:" + crew.getUUID()) && l.listeners().equals(List.of(crew)) && l.at() == null), () ->
                    {
                        ctx.assertTrue(com.nullandkale.nullspace.gameplay.crew.LifeSupport.oxygen(crew).orElse(100) < AirSounds.DYING, "The alarm waits until the player is suffocating: " + com.nullandkale.nullspace.gameplay.crew.LifeSupport.oxygen(crew));
                        ctx.assertTrue(loops(server, crew).stream().noneMatch(l -> l.key().equals("air.suit:" + crew.getUUID())), "Without a suit there is no suit chime");
                        // Once the cabin has emptied the hiss stops (the live session of November 27): what the Air Supply trickles in slips out unheard.
                        TestWaits.until(ctx, () -> ShipAir.roomPercent(ShipSystems.runtime(luna, ship), ShipSystems.local(ship, ear)) < AirSounds.AUDIBLE_AIR - 2, () ->
                        {
                            ctx.assertTrue(loops(server, crew).stream().noneMatch(l -> l.key().startsWith("air.breach:") || l.key().startsWith("air.refill:")), "An emptied room is silent: " + loops(server, crew).stream().map(ShipSounds.Loop::key).toList());
                            server.getPlayerList().remove(crew);
                            com.nullandkale.nullspace.testing.TestVessels.remove(server, ship);
                            ctx.succeed();
                        });
                    });
                });
            });
        });
    }

    @GameTest(maxTicks = 2650)
    public void anAirSupplyIsHeardOnlyWhileItPushesAir(GameTestHelper ctx) throws Exception
    {
        var server = ctx.getLevel().getServer();
        var luna = server.getLevel(PlanetSurfaces.dimension(server, "sol_luna"));
        var base = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 150);
        var helm = ShipTestFixture.build(luna, base);
        TestPads.register(luna, base.offset(-1, 1, 3), new PadScanner.Pad(base.getX(), base.getX() + 7, base.getY(), base.getZ(), base.getZ() + 7), "Air supply sound test");
        var ship = ShipTopology.resolve(luna, helm);
        SystemsUpgrade.upgrade(luna, ship);
        String refill = "air.refill:" + ship.getStringOr("id", "") + ":";
        var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(com.nullandkale.nullspace.testing.TestPlayers.profile("air-listener"), false);
        var crew = new ServerPlayer(server, ctx.getLevel(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        server.getPlayerList().placeNewPlayer(connection, crew, cookie);
        crew.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        crew.getAbilities().invulnerable = true;
        crew.onUpdateAbilities();
        crew.teleportTo(luna, base.getX() + 3.5, base.getY() + 3, base.getZ() + 2.5, Set.of(), 0, 0, true);
        // A wait that never finishes says what it saw instead of timing out silently.
        var state = new String[]{"starting"};
        TestWaits.describing(ctx, () -> state[0]);
        var supplies = ShipSystems.connected(luna, ship).stream().filter(p -> luna.getBlockState(p).is(com.nullandkale.nullspace.content.ModBlocks.AIR_SUPPLY)).toList();
        // The fixture's cabin starts full: empty it, so the supply has a room to fill.
        ShipSystems.stepNow(luna, ship);
        java.util.Arrays.fill(ShipSystems.runtime(luna, ship).air, 0);
        // Filling the empty cabin, the supply is heard; switched off, it is silent though the room's air still settles around its outlet.
        TestWaits.until(ctx, () ->
        {
            var r = ShipSystems.runtime(luna, ship);
            state[0] = "cabin air " + ShipAir.oxygen(luna, ship, BlockPos.containing(crew.getEyePosition())) + "%, supplies " + supplies.stream().map(p -> p.toShortString() + " output " + ShipSystems.supplyOutput(luna, ship, p) + " room " + ShipAir.roomPercent(r, ShipSystems.local(ship, p.relative(luna.getBlockState(p).getValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING)))) + "%").toList() + ", loops " + loops(server, crew).stream().map(ShipSounds.Loop::key).toList();
            return loops(server, crew).stream().anyMatch(l -> l.key().startsWith(refill) && l.cue().equals("air.refill") && l.volume() > 0);
        }, () ->
        {
            for (var supply : supplies)
                ShipSystems.setEnabled(luna, ship, supply, false);
            // The switch takes effect on the ship systems' next pass, and the loops a player hears are decided on the ship sounds' pass after it.
            TestWaits.nextPass(ctx, "ship-systems", () -> TestWaits.nextPass(ctx, "ship-sounds", () ->
            {
                ctx.assertTrue(loops(server, crew).stream().noneMatch(l -> l.key().startsWith(refill)), "A switched-off supply is silent: " + loops(server, crew).stream().map(ShipSounds.Loop::key).toList());
                ctx.assertTrue(AirSounds.outputLoudness(SpatialAirOutput.LOW) < AirSounds.outputLoudness(SpatialAirOutput.NORMAL) && AirSounds.outputLoudness(SpatialAirOutput.NORMAL) < AirSounds.outputLoudness(SpatialAirOutput.HIGH), "A supply sounds louder the more it puts out");
                server.getPlayerList().remove(crew);
                com.nullandkale.nullspace.testing.TestVessels.remove(server, ship);
                ctx.succeed();
            }));
        });
    }

    /** Air Supply outputs at levels 1, 4 and 8. */
    private static final class SpatialAirOutput
    {
        static final int LOW = com.nullandkale.nullspace.model.air.SpatialAir.output(1), NORMAL = com.nullandkale.nullspace.model.air.SpatialAir.output(4), HIGH = com.nullandkale.nullspace.model.air.SpatialAir.output(8);
    }
}
