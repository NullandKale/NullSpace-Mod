package com.nullandkale.nullspace.worldgen.encounters;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.entity.RepairBot;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.navigation.Jumps;
import com.nullandkale.nullspace.gameplay.navigation.StarSystems;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;

import java.util.*;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

/**
 * Visual review: the repair bot, the five suited crew types and both space suits side by side, then the view
 * from orbit at each kind of galaxy feature (nebula, asteroid field, rogue planet, pulsar, black
 * hole).
 */
public final class DerelictThreatsClientGameTest implements FabricClientGameTest
{
    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        // A world whose galaxy has the pulsar, a rogue planet and an asteroid field (the black hole
        // and nebula were reviewed in an earlier world).
        long seed = 0;
        for (; seed < 100_000; seed++)
        {
            var types = new HashSet<GalaxyPlan.FeatureType>();
            for (var f : GalaxyPlan.generate(seed).features())
                types.add(f.type());
            if (types.contains(GalaxyPlan.FeatureType.PULSAR) && types.contains(GalaxyPlan.FeatureType.ROGUE_PLANET) && types.contains(GalaxyPlan.FeatureType.ASTEROID_FIELD))
                break;
        }
        String worldSeed = Long.toString(seed);
        try (var world = ClientWaits.world(c, builder -> builder.adjustSettings(s -> s.setSeed(worldSeed))))
        {
            ClientWaits.chunksRendered(world.getConnection());
            world.getServer().runOnServer(server ->
            {
                var level = server.overworld();
                var floor = new BlockPos(40, 120, 40);
                for (int x = -4; x <= 12; x++)
                    for (int z = -6; z <= 6; z++)
                        level.setBlock(floor.offset(x, 0, z), Blocks.SMOOTH_STONE.defaultBlockState(), 18);
                var lineup = new ArrayList<Mob>();
                lineup.add(SiteThreats.REPAIR_BOT.create(level, EntitySpawnReason.COMMAND));
                // The suited crews, our own mob types, each dressed as it spawns.
                for (var type : java.util.List.of(com.nullandkale.nullspace.content.entity.SuitedCrew.ZOMBIE, com.nullandkale.nullspace.content.entity.SuitedCrew.ZOMBIE_VILLAGER, com.nullandkale.nullspace.content.entity.SuitedCrew.SKELETON, com.nullandkale.nullspace.content.entity.SuitedCrew.STRAY, com.nullandkale.nullspace.content.entity.SuitedCrew.WITHER_SKELETON))
                    lineup.add(SiteThreats.crew(level, type));
                double x = floor.getX() - 2.5;
                for (var mob : lineup)
                {
                    mob.setNoAi(true);
                    mob.snapTo(x, floor.getY() + (mob instanceof RepairBot ? 1.6 : 1), floor.getZ() + 0.5, 180, 0);
                    mob.setYHeadRot(180);
                    mob.setYBodyRot(180);
                    level.addFreshEntity(mob);
                    x += 2;
                }
                for (int i = 0; i < 2; i++)
                {
                    var stand = EntityTypes.ARMOR_STAND.create(level, EntitySpawnReason.COMMAND);
                    boolean armored = i == 1;
                    stand.setItemSlot(EquipmentSlot.HEAD, new ItemStack(armored ? ModBlocks.ARMORED_HELMET : ModBlocks.HELMET));
                    stand.setItemSlot(EquipmentSlot.CHEST, new ItemStack(armored ? ModBlocks.ARMORED_CHEST : ModBlocks.CHEST));
                    stand.setItemSlot(EquipmentSlot.LEGS, new ItemStack(armored ? ModBlocks.ARMORED_LEGS : ModBlocks.LEGS));
                    stand.setItemSlot(EquipmentSlot.FEET, new ItemStack(armored ? ModBlocks.ARMORED_BOOTS : ModBlocks.BOOTS));
                    stand.snapTo(x, floor.getY() + 1, floor.getZ() + 0.5, 180, 0);
                    level.addFreshEntity(stand);
                    x += 2;
                }
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.SPECTATOR);
                p.teleportTo(level, floor.getX() + 4.5, floor.getY() + 2.4, floor.getZ() - 7.5, Set.of(), 0, 12, true);
            });
            ClientWaits.arrived(c, world);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-derelict-threats");
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                // Close up on the repair bot and the lost crew, from the side.
                p.teleportTo(server.overworld(), 36.5, 122.3, 37.0, Set.of(), -60, 15, true);
            });
            ClientWaits.arrived(c, world);
            ClientWaits.faced(c, world);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-derelict-threats-back");

            // One orbit per feature type, seen from a ship parked in that zone.
            var seen = new HashSet<GalaxyPlan.FeatureType>();
            List<GalaxyPlan.Feature> features = world.getServer().computeOnServer(server -> StarSystems.galaxy(server).features());
            for (var feature : features)
            {
                if (!seen.add(feature.type()))
                    continue;
                String[] id = {""};
                world.getServer().runOnServer(server ->
                {
                    var space = server.getLevel(TravelService.SPACE);
                    var ship = StationGameTest.fixture(space, true);
                    ship.putString("localSpace", feature.id());
                    id[0] = ship.getStringOr("id", "");
                    // Where a ship actually arrives in this zone, level and facing the scene.
                    ship.putDouble("arrivalAltitude", 0);
                    var arrival = Jumps.arrivalOrigin(server, ship);
                    com.nullandkale.nullspace.testing.TestPlaces.sceneAt(ship, new net.minecraft.world.phys.Vec3(arrival.x, arrival.y, arrival.z));
                    ship.putDouble("simYaw", 0);
                    ship.putDouble("simPitch", 0);
                    ship.putDouble("simRoll", 0);
                    // Above the hull, looking out at the feature.
                    var top = WorldStore.bounds(ship).max();
                    var p = world.getConnection().getServerPlayer();
                    // Crew of the parked ship, so standing outside its hull stays tethered.
                    var member = new net.minecraft.nbt.CompoundTag();
                    member.putString("id", p.getUUID().toString());
                    ship.getListOrEmpty("crew").add(member);
                    if (!ship.contains("crew"))
                    {
                        var crew = new net.minecraft.nbt.ListTag();
                        crew.add(member);
                        ship.put("crew", crew);
                    }
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(space, top.getX() - 3.5, top.getY() + 3, top.getZ() - 3.5, Set.of(), 30, -8, true);
                    p.getAbilities().flying = true;
                    p.onUpdateAbilities();
                });
                ClientWaits.arrived(c, world);
                ClientWaits.rendered(c);
                for (int heading = 0; heading < 6; heading++)
                {
                    // Four level headings, then straight up and straight down.
                    float yaw = 30 + (heading % 4) * 90;
                    float pitch = heading < 4 ? -8 : heading == 4 ? -89 : 89;
                    world.getServer().runOnServer(server ->
                    {
                        var p = world.getConnection().getServerPlayer();
                        p.teleportTo(p.level(), p.getX(), p.getY(), p.getZ(), Set.of(), yaw, pitch, true);
                    });
                    ClientWaits.faced(c, world);
                    ClientWaits.rendered(c);
                    c.takeScreenshot("nullspace-feature-orbit-" + feature.type().name().toLowerCase(Locale.ROOT) + "-" + heading);
                }
                world.getServer().runOnServer(server ->
                {
                    var ship = WorldStore.get(server).repository().find(id[0]);
                    if (ship != null)
                        com.nullandkale.nullspace.testing.TestVessels.remove(server, ship);
                });
            }
            ClientTestEvidence.passed(getClass());
        }
    }
}
