package com.nullandkale.nullspace.worldgen.encounters;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.WornSuits;
import com.nullandkale.nullspace.content.entity.Stowaways;
import com.nullandkale.nullspace.content.entity.SuitedCrew;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Our mobs (docs/design/planet-resources.md, mobs): the suited crews always wear the suit; every one of our mobs, killed by a player, has an even chance
 * at one raw item (raw iron, raw copper, redstone, sand or a stick) on top of its vanilla kin's drops, and the repair bot always drops one; a kill no
 * player made drops none; and a mob's drops belong to the mob, so a vanilla zombie killed on an airless planet drops no raw item.
 */
public final class OurMobsGameTest
{
    private static final List<EntityType<? extends Mob>> OURS = List.of(SuitedCrew.ZOMBIE, SuitedCrew.ZOMBIE_VILLAGER, SuitedCrew.SKELETON, SuitedCrew.STRAY, SuitedCrew.WITHER_SKELETON, Stowaways.GHOST_CREEPER, Stowaways.PALE_SPIDER, Stowaways.PALE_CAVE_SPIDER, Stowaways.PALE_SILVERFISH, Stowaways.VIOLET_SLIME, Stowaways.VIOLET_BLAZE);

    private static final Set<Item> RAW = Set.of(Items.RAW_IRON, Items.RAW_COPPER, Items.REDSTONE, Items.SAND, Items.STICK);

    private static final int KILLS = 24;

    private static Mob spawn(ServerLevel level, EntityType<? extends Mob> type, Vec3 at)
    {
        var mob = type.create(level, EntitySpawnReason.NATURAL);
        mob.setPos(at);
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(BlockPos.containing(at)), EntitySpawnReason.NATURAL, null);
        mob.setNoGravity(true);
        mob.setNoAi(true);
        mob.setPersistenceRequired();
        level.addFreshEntity(mob);
        return mob;
    }

    private static boolean suited(Mob mob)
    {
        var head = mob.getItemBySlot(EquipmentSlot.HEAD);
        return head.is(ModBlocks.HELMET) || head.is(ModBlocks.ARMORED_HELMET);
    }

    /** The raw items lying in a column, taken off the ground. */
    private static List<Item> collect(ServerLevel level, Vec3 at)
    {
        var out = new ArrayList<Item>();
        for (var item : HullEntities.inBox(level, ItemEntity.class, new AABB(at.x - 1.2, at.y - 3, at.z - 1.2, at.x + 1.2, at.y + 3, at.z + 1.2)))
        {
            for (int i = 0; i < item.getItem().getCount(); i++)
                if (RAW.contains(item.getItem().getItem()))
                    out.add(item.getItem().getItem());
            item.discard();
        }
        return out;
    }

    @GameTest(maxTicks = 400)
    public void ourMobsWearTheSuitAndDropRawItemsWhereverTheyDie(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var player = ctx.makeMockServerPlayerInLevel();
        var server = level.getServer();
        var ares = server.getLevel(PlanetSurfaces.dimension(server, "sol_ares"));
        TestWaits.hold(ctx, ares, 0, 0);
        ares.getChunk(0, 0);

        // Each mob dies in its own column: killed by the player KILLS times, and once by no player.
        var columns = new ArrayList<Vec3>();
        for (int t = 0; t < OURS.size() + 2; t++)
            columns.add(Vec3.atBottomCenterOf(ctx.absolutePos(new BlockPos(1 + 3 * t, 4, 1))));
        for (int t = 0; t < OURS.size(); t++)
        {
            var type = OURS.get(t);
            for (int k = 0; k < KILLS; k++)
            {
                var mob = spawn(level, type, columns.get(t));
                if (mob instanceof SuitedCrew.Suited)
                    ctx.assertTrue(suited(mob), type + " wears the suit on Terra too");
                mob.hurtServer(level, level.damageSources().playerAttack(player), 1000f);
            }
        }
        int bot = OURS.size();
        for (int k = 0; k < KILLS; k++)
            spawn(level, SiteThreats.REPAIR_BOT, columns.get(bot)).hurtServer(level, level.damageSources().playerAttack(player), 1000f);
        int unseen = OURS.size() + 1;
        for (int k = 0; k < KILLS; k++)
            spawn(level, SuitedCrew.ZOMBIE, columns.get(unseen)).hurtServer(level, level.damageSources().generic(), 1000f);
        var aresAt = new Vec3(.5, 140, .5);
        for (int k = 0; k < KILLS; k++)
            spawn(ares, EntityTypes.ZOMBIE, aresAt).hurtServer(ares, ares.damageSources().playerAttack(player), 1000f);

        // A mob drops its loot as it dies, inside hurtServer: the items are in the level now.
        {
            var kinds = new HashSet<Item>();
            int raw = 0;
            for (int t = 0; t < OURS.size(); t++)
            {
                var items = collect(level, columns.get(t));
                raw += items.size();
                kinds.addAll(items);
            }
            int kills = OURS.size() * KILLS;
            ctx.assertTrue(kinds.containsAll(RAW), "Together our mobs drop raw iron, raw copper, redstone, sand and sticks: " + kinds);
            ctx.assertTrue(raw > kills * .3 && raw < kills * .7, "About half of the player kills drop one raw item: " + raw + " of " + kills);
            var bots = collect(level, columns.get(bot));
            ctx.assertTrue(bots.size() >= KILLS, "Every repair bot killed by a player drops a raw item: " + bots.size() + " from " + KILLS);
            ctx.assertTrue(collect(level, columns.get(unseen)).isEmpty(), "A kill no player made drops no raw item");
            ctx.assertTrue(collect(ares, aresAt).isEmpty(), "A vanilla zombie killed on an airless planet drops no raw item: drops belong to the mob, not the place");
            ctx.succeed();
        }
    }

    /**
     * Enemies wear the suit in its worn look, so players in a fight can tell each other from them (playtest, December 12); a piece one drops is the suit
     * as a player has it, its look cleaned back.
     */
    @GameTest
    public void suitedEnemiesWearTheWornLookAndTheirDropsAreClean(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var at = Vec3.atBottomCenterOf(ctx.absolutePos(new BlockPos(1, 4, 1)));
        var mob = spawn(level, SuitedCrew.ZOMBIE, at);
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET))
        {
            var piece = mob.getItemBySlot(slot);
            ctx.assertTrue(WornSuits.worn(piece), "The enemy's " + slot.getName() + " shows the worn look: " + piece.get(DataComponents.EQUIPPABLE));
            var dropped = mob.spawnAtLocation(level, piece.copy());
            ctx.assertTrue(dropped != null && dropped.getItem().is(piece.getItem()) && !WornSuits.worn(dropped.getItem()) && dropped.getItem().getComponentsPatch().isEmpty(), "A dropped " + slot.getName() + " is the clean suit: " + (dropped == null ? "none" : dropped.getItem().getComponentsPatch()));
            dropped.discard();
        }
        mob.discard();
        ctx.succeed();
    }
}
