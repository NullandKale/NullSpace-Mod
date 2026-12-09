package com.nullandkale.nullspace.gameplay.warpcore;

import com.nullandkale.nullspace.content.entity.Stowaways;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.claims.Power;
import com.nullandkale.nullspace.gameplay.claims.ShipClaims;
import com.nullandkale.nullspace.gameplay.claims.StationClaims;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.Set;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** The warp core (docs/design/warp-core.md): its power, relighting, containment and its breach, cracked sockets, claims and neutral ground. */
public final class WarpCoreGameTest
{
    /** A test station in space, unclaimed, with its systems set up and fuelled. */
    private static CompoundTag station(GameTestHelper ctx)
    {
        var level = ctx.getLevel().getServer().getLevel(TravelService.SPACE);
        var s = StationGameTest.fixture(ctx, level, false);
        s.putString("owner", "");
        return s;
    }

    /** Where a core stands on the station's roof above its Station Core: touching the hull, its beam out in the vacuum. */
    private static BlockPos roof(ServerLevel level, CompoundTag s)
    {
        var controller = WorldStore.pos(s, "controller");
        var top = WorldStore.bounds(s).max().getY();
        for (int y = top - 1; y > controller.getY(); y--)
        {
            var at = new BlockPos(controller.getX(), y, controller.getZ());
            if (!level.getBlockState(at).isAir())
                return at.above();
        }
        throw new IllegalStateException("The station has no roof above its core");
    }

    private static void place(ServerLevel level, CompoundTag s, BlockPos at, boolean lit)
    {
        level.setBlock(at, WarpCores.WARP_CORE.defaultBlockState().setValue(WarpCores.LIT, lit), 3);
        if (level.getBlockEntity(at) instanceof WarpCoreBlockEntity core)
            core.trace(level);
        ShipSystems.changed(level, at, false);
        ShipSystems.stepNow(level, s);
    }

    private static void done(GameTestHelper ctx, ServerLevel level, CompoundTag s, ServerPlayer... players)
    {
        for (var entity : com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, Entity.class, WorldStore.bounds(s).box().inflate(4).expandTowards(0, 256, 0)).stream().filter(e -> e instanceof Stowaways.Breach).toList())
            entity.discard();
        for (var p : players)
            level.getServer().getPlayerList().remove(p);
        StationGameTest.cleanup(level, s);
    }

    @GameTest(maxTicks = 200)
    public void aLitCorePowersAStationAndARelitOneAgain(GameTestHelper ctx)
    {
        var level = ctx.getLevel().getServer().getLevel(TravelService.SPACE);
        var s = station(ctx);
        var p = StationGameTest.survivalPlayer(ctx);
        try
        {
            // The station's output: its generators' and its cores'. (Whether the power is drawn depends on demand.)
            int before = ShipSystems.powerDisplay(level, s)[5];
            var at = roof(level, s);
            place(level, s, at, true);
            ctx.assertTrue(ShipSystems.cores(level, s).contains(at) && WarpCores.power(level, s, ShipSystems.cores(level, s)) == WarpCores.POWER, "A lit core on the hull is one of the station's cores and gives " + WarpCores.POWER + " power");
            ctx.assertTrue(ShipSystems.powerDisplay(level, s)[5] == before + WarpCores.POWER, "The station's output grows by the core's power");
            var endurance = com.nullandkale.nullspace.gameplay.systems.SystemsView.rows(level, s, WorldStore.pos(s, "controller")).stream().filter(row -> row.id().equals("endurance")).findFirst().orElseThrow().name();
            ctx.assertTrue(endurance.startsWith("Power without end") || endurance.startsWith("Power: nothing draws"), "The page tells that a lit core's power never runs out: " + endurance);
            place(level, s, at, false);
            ctx.assertTrue(WarpCores.power(level, s, ShipSystems.cores(level, s)) == 0 && ShipSystems.powerDisplay(level, s)[5] == before, "A burnt-out core gives nothing");
            p.teleportTo(level, at.getX() + .5, at.getY() + 1, at.getZ() + 1.5, Set.of(), 0, 0, true);
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.NETHER_STAR));
            var hit = new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false);
            level.getBlockState(at).useItemOn(p.getMainHandItem(), level, p, InteractionHand.MAIN_HAND, hit);
            ctx.assertTrue(WarpCores.lit(level.getBlockState(at)) && p.getMainHandItem().isEmpty(), "A nether star relights a burnt-out core and is used up");
            ShipSystems.stepNow(level, s);
            ctx.assertTrue(WarpCores.power(level, s, ShipSystems.cores(level, s)) == WarpCores.POWER, "The relit core powers the station again");
            ctx.succeed();
        }
        finally
        {
            done(ctx, level, s, p);
        }
    }

    @GameTest(maxTicks = 1200)
    public void airInTheBeamLetsMonstersThroughAsASpawnerUntilItIsSealed(GameTestHelper ctx)
    {
        var level = ctx.getLevel().getServer().getLevel(TravelService.SPACE);
        var s = station(ctx);
        var controller = WorldStore.pos(s, "controller");
        var at = controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING));
        place(level, s, at, true);
        var core = (WarpCoreBlockEntity) level.getBlockEntity(at);
        // The room's air fills from its supply; the beam rises through it to the ceiling.
        TestWaits.until(ctx, () ->
        {
            core.trace(level);
            return WarpCores.leak(level, s, core) != null;
        }, () ->
        {
            try
            {
                var leak = WarpCores.leak(level, s, core);
                int color = core.color();
                int spawned = 0;
                for (int wave = 0; wave < 3; wave++)
                    spawned += WarpCores.breach(level, s, leak, color);
                var monsters = com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, Entity.class, WorldStore.bounds(s).box()).stream().filter(e -> e instanceof Stowaways.Breach).toList();
                ctx.assertTrue(spawned > 0 && spawned <= WarpCores.MOST_NEARBY && WarpCores.nearby(level, s, leak) <= WarpCores.MOST_NEARBY, "Breach monsters come through, no more than " + WarpCores.MOST_NEARBY + " in the room: " + spawned);
                ctx.assertTrue(monsters.stream().allMatch(m -> ((Stowaways.Breach) m).breachColor() == (color & 0xFFFFFF)), "They take the beam's colour");
                // Spawner rules: the room's count is the cap, so monsters that leave it make room for more (out above the station, where cleanup finds them).
                for (var m : monsters)
                    m.teleportTo(m.getX(), WorldStore.bounds(s).max().getY() + 100, m.getZ());
                ctx.assertTrue(WarpCores.breach(level, s, leak, color) > 0, "Monsters that left the room do not hold the breach shut");
                for (var cell : core.beamCells())
                    if (WorldStore.bounds(s).contains(cell) && level.getBlockState(cell).isAir())
                        level.setBlock(cell, Blocks.GLASS.defaultBlockState(), 3);
                ShipSystems.stepNow(level, s);
                core.trace(level);
                ctx.assertTrue(WarpCores.leak(level, s, core) == null, "Glass in the beam seals it: containment holds");
                ctx.succeed();
            }
            finally
            {
                done(ctx, level, s);
            }
        });
    }

    @GameTest(maxTicks = 200)
    public void aLitCoreBrokenOutCracksItsSocketUntilABlockFillsIt(GameTestHelper ctx)
    {
        var level = ctx.getLevel().getServer().getLevel(TravelService.SPACE);
        var s = station(ctx);
        var p = StationGameTest.survivalPlayer(ctx);
        var at = roof(level, s);
        place(level, s, at, true);
        p.teleportTo(level, at.getX() + .5, at.getY() + 1, at.getZ() + 1.5, Set.of(), 0, 0, true);
        p.gameMode.destroyBlock(at);
        ctx.assertTrue(level.getBlockState(at).isAir() && WarpCores.cracks(s).contains(at), "Breaking out a lit core leaves a cracked socket");
        level.setBlock(at, Blocks.STONE.defaultBlockState(), 3);
        TestWaits.nextPass(ctx, "warp-core-sockets", () ->
        {
            try
            {
                ctx.assertTrue(WarpCores.cracks(s).isEmpty(), "A block put in the socket seals it");
                place(level, s, at.above(), false);
                p.gameMode.destroyBlock(at.above());
                ctx.assertTrue(WarpCores.cracks(s).isEmpty(), "A burnt-out core leaves no crack");
                ctx.succeed();
            }
            finally
            {
                done(ctx, level, s, p);
            }
        });
    }

    @GameTest(maxTicks = 200)
    public void aStationIsClaimedWithALitCoreAndTakingTheCoreOutEndsTheClaim(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var s = station(ctx);
        var p = StationGameTest.survivalPlayer(ctx);
        var outsider = StationGameTest.survivalPlayer(ctx);
        try
        {
            // An outsider with no more power than the claim holds at cannot raid it.
            Power.set(server, p.getUUID(), 10);
            Power.set(server, outsider.getUUID(), 0);
            var controller = WorldStore.pos(s, "controller");
            var inside = Vec3.atBottomCenterOf(controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING)));
            p.teleportTo(level, inside.x, inside.y, inside.z, Set.of(), 0, 0, true);
            outsider.teleportTo(level, inside.x, inside.y, inside.z, Set.of(), 0, 0, true);
            ctx.assertTrue(StationClaims.claimReason(p, s).contains("lit warp core"), "A station without a lit core cannot be claimed");
            var at = roof(level, s);
            place(level, s, at, true);
            String claimed = StationClaims.claim(p, s);
            ctx.assertTrue(claimed.startsWith("You claimed") && ShipClaims.claimed(server, s) && WorldStore.pos(s, "heart").equals(at), "Claimed with its lit core as the heart: " + claimed);
            ctx.assertTrue(StationAccess.builder(p, s) && !StationAccess.builder(outsider, s) && !StationAccess.mayEdit(outsider, controller.above()), "The claim's crew build; an outsider cannot");
            ctx.assertTrue(StationClaims.claimReason(outsider, s).startsWith("Already claimed"), "A claimed station cannot be claimed again");
            p.teleportTo(level, at.getX() + .5, at.getY() + 1, at.getZ() + 1.5, Set.of(), 0, 0, true);
            p.gameMode.destroyBlock(at);
            ctx.assertTrue(!ShipClaims.claimed(server, s) && s.getStringOr("owner", "").isEmpty() && StationAccess.mayEdit(outsider, controller.above()), "Taking out the warp core ends the claim and opens the station");
            ctx.succeed();
        }
        finally
        {
            done(ctx, level, s, p, outsider);
        }
    }

    @GameTest(maxTicks = 200)
    public void solsStationIsNeutralGround(GameTestHelper ctx)
    {
        var level = ctx.getLevel().getServer().getLevel(TravelService.SPACE);
        var s = station(ctx);
        var p = StationGameTest.survivalPlayer(ctx);
        try
        {
            s.putString("populationRole", "orbital");
            s.putString("localSpace", LocalSpaces.HOME);
            var controller = WorldStore.pos(s, "controller");
            var inside = Vec3.atBottomCenterOf(controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING)));
            p.teleportTo(level, inside.x, inside.y, inside.z, Set.of(), 0, 0, true);
            ctx.assertTrue(WarpCores.neutral(s) && !ShipClaims.governs(s), "Sol's station is neutral ground, under nobody's claim");
            ctx.assertTrue(!StationAccess.mayEdit(p, controller.above()) && StationAccess.mayUse(p, controller), "Anyone uses it; nobody changes it");
            ctx.assertTrue(StationClaims.claimReason(p, s).contains("neutral ground"), "Nobody can claim it");
            var at = controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING));
            place(level, s, at, true);
            var core = (WarpCoreBlockEntity) level.getBlockEntity(at);
            core.trace(level);
            ctx.assertTrue(WarpCores.status(level, at, level.getBlockState(at)).contains("Containment holds"), "Its core never fails containment");
            ctx.succeed();
        }
        finally
        {
            done(ctx, level, s, p);
        }
    }
}
