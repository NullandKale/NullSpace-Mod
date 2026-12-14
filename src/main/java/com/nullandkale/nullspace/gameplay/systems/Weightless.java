package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.gameplay.crew.LifeSupport;
import com.nullandkale.nullspace.gameplay.docking.DockingTunnel;
import com.nullandkale.nullspace.gameplay.travel.TravelService;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.VehicleEntity;

/**
 * Gravity in space (docs/design/ship-systems-and-viewports.md, gravity): one rule for everything gravity pulls, a player, a mob, a dropped item, an arrow, a
 * falling block, an experience orb. In the space dimension and out of breathable air (outside every hull, in a room that has lost its air, aboard a vessel
 * whose systems are not set up) nothing has gravity: things keep drifting the way they were going. In a vessel's air, or a docking arm's, its gravity holds.
 * Planets keep their gravity, air or not. The same air decides when a suit flies (LifeSupport), so a player floating out there sees what they drop float
 * beside them. Suited and creative players fly instead and keep their footing where they land; an unsuited player drifts like anything else.
 */
public final class Weightless
{
    /** Its place in the server's life (docs/design/lifecycle.md). */
    private static final ServerSystem<Boolean> SYSTEM = ServerSystem.lifecycle("weightless");

    /** Marks an entity whose gravity this switched off, so only that is switched back on (an entity with no gravity of its own keeps none). */
    static final String TAG = "nullspace_weightless";

    public static void initialize()
    {
        SYSTEM.ticking(ServerContext.Phase.SURVIVAL, server ->
        {
            var level = server.getLevel(TravelService.SPACE);
            if (level != null)
                tick(level);
        });
        // Something new in space (a dropped item, an arrow, a spawned mob) is weightless from its first step, not after a step of falling. Air not yet worked
        // out is left to the next tick; entities loaded with their chunk keep the state they were saved with.
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) ->
        {
            if (level.dimension() != TravelService.SPACE || entity instanceof ServerPlayer || !pulled(entity))
                return;
            var floating = known(level, BlockPos.containing(entity.getEyePosition()));
            if (floating != null)
                update(entity, floating);
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damage) ->
        {
            if (entity instanceof ServerPlayer player)
                keepDeathDrops(player);
        });
    }

    /** How much of a death drop's throw is kept in space: a vanilla throw of up to half a block a tick, slowed by air drag, then drifts about a block. */
    static final double DEATH_DRIFT = 0.05;

    /**
     * What a player drops on dying out of gravity stays where they died (docs/design/ship-systems-and-viewports.md, gravity): with no ground to stop it, the
     * vanilla scatter would carry each stack tens of blocks away, and a body nobody reaches in five minutes would be lost. The drops of this death (just
     * made, around the body) keep a twentieth of their throw and never despawn.
     */
    static void keepDeathDrops(ServerPlayer player)
    {
        var level = player.level();
        if (!at(level, player))
            return;
        for (var item : level.getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(2), item -> item.getAge() == 0))
        {
            item.setDeltaMovement(item.getDeltaMovement().scale(DEATH_DRIFT));
            item.setUnlimitedLifetime();
            update(item, true);
        }
    }

    /** Each entity is looked at every this many ticks, the entities spread over them; something new is looked at as it appears. */
    static final int EVERY = 4;

    /**
     * What gravity moves: players and mobs, dropped items, experience, projectiles, falling blocks, lit TNT and vehicles. Item frames, paintings and armor
     * stands are left alone: they do not fall, and looking at each of them every tick in every ship slowed the server (the release check of November 28).
     */
    static boolean pulled(Entity entity)
    {
        return entity instanceof LivingEntity && !(entity instanceof ArmorStand) || entity instanceof ItemEntity || entity instanceof ExperienceOrb || entity instanceof Projectile || entity instanceof FallingBlockEntity || entity instanceof PrimedTnt || entity instanceof VehicleEntity;
    }

    /**
     * As {@link #at(ServerLevel, BlockPos)}, without working a vessel's air out again: null when its air is not yet known (looked at again later). Working
     * it out for a ship nobody is aboard, for every entity in it, was most of the cost.
     */
    static Boolean known(ServerLevel level, BlockPos pos)
    {
        if (DockingTunnel.walkway(level, pos))
            return false;
        var vessel = WorldStore.get(level.getServer()).at(level, pos);
        if (vessel == null || !ShipSystems.enabled(vessel))
            return true;
        var r = ShipSystems.runtime(level, vessel);
        if (r.dirty || r.air == null)
            return null;
        return !ShipAir.breathable(level, vessel, pos);
    }

    /** True where there is no gravity: in space, out of every vessel's breathable air. */
    public static boolean at(ServerLevel level, BlockPos pos)
    {
        if (level.dimension() != TravelService.SPACE)
            return false;
        if (DockingTunnel.walkway(level, pos))
            return false;
        var vessel = WorldStore.get(level.getServer()).at(level, pos);
        return vessel == null || !ShipSystems.enabled(vessel) || !ShipAir.breathable(level, vessel, pos);
    }

    /** True when an entity is weightless, judged at its eyes (an item's are just above it), as a player's air is. */
    public static boolean at(ServerLevel level, Entity entity)
    {
        return at(level, BlockPos.containing(entity.getEyePosition()));
    }

    static void tick(ServerLevel level)
    {
        long tick = level.getServer().getTickCount();
        for (var entity : level.getAllEntities())
        {
            if (entity == null || entity.isRemoved() || !pulled(entity) || (tick + entity.getId()) % EVERY != 0)
                continue;
            // A flying suit (or creative flight) is its own way of moving: those players are left to LifeSupport.
            boolean flies = entity instanceof ServerPlayer player && (player.isSpectator() || player.isCreative() || LifeSupport.suited(player));
            if (flies)
            {
                update(entity, false);
                continue;
            }
            var floating = known(level, BlockPos.containing(entity.getEyePosition()));
            if (floating != null)
                update(entity, floating);
        }
    }

    /** Switches an entity's gravity off while it is {@code floating} and back on (only if this switched it off) once it is not. */
    static void update(Entity entity, boolean floating)
    {
        boolean ours = entity.entityTags().contains(TAG);
        if (floating)
        {
            if (!entity.isNoGravity())
            {
                entity.setNoGravity(true);
                entity.addTag(TAG);
            }
            // Nothing that drifts has fallen: back in gravity it lands without the fall it never made.
            entity.resetFallDistance();
        }
        else if (ours)
        {
            entity.removeTag(TAG);
            entity.setNoGravity(false);
        }
    }

    private Weightless()
    {
    }
}
