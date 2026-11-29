package com.nullandkale.nullspace.content.entity;

import com.nullandkale.nullspace.gameplay.systems.Weightless;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;

/**
 * Our suited crews in vacuum (docs/history/playtest-2026-11-25.md): out of any air in space, outside a hull or in a room that lost its air, they drift
 * after a player they can see, as a suited player flies, instead of floating still. So a wrecked, open derelict is not free to loot by flying in and out.
 * Back in air they walk again. Their gravity is the same as everything else's ({@link Weightless}); this is only how they move without it.
 */
public final class VacuumPursuit
{
    /** Drift speed toward the target, blocks per tick: about 4 blocks a second, slower than a suited player's 5. */
    public static final double SPEED = .2;

    /** How far a target may be and still be chased through vacuum. */
    public static final double RANGE = 24;

    /** True when the mob is in vacuum, weightless: in space, outside every hull's air. */
    public static boolean inVacuum(ServerLevel level, Mob mob)
    {
        return Weightless.at(level, mob);
    }

    /** One server step of the mob's movement in vacuum; call it from the mob's own server step. */
    public static void tick(ServerLevel level, Mob mob)
    {
        if (!inVacuum(level, mob))
            return;
        var target = mob.getTarget();
        if (target == null || !target.isAlive() || mob.distanceTo(target) > RANGE || !mob.hasLineOfSight(target))
        {
            // Drifting to a stop with nobody to chase.
            mob.setDeltaMovement(mob.getDeltaMovement().scale(.9));
            return;
        }
        var toward = target.position().add(0, target.getBbHeight() * .5, 0).subtract(mob.position().add(0, mob.getBbHeight() * .5, 0));
        if (toward.lengthSqr() < 1)
            return;
        mob.getNavigation().stop();
        mob.setDeltaMovement(mob.getDeltaMovement().scale(.6).add(toward.normalize().scale(SPEED * .4)));
        mob.getLookControl().setLookAt(target);
    }

    private VacuumPursuit()
    {
    }
}
