package com.nullandkale.nullspace.dev.gallery;

import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;

import java.util.List;
import java.util.function.Supplier;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;

public final class EnemyGalleryGameTest
{
    @GameTest(maxTicks = 600)
    public void theEnemyGalleryStandsEveryCreatureAtEveryDangerStillAndUnhurtable(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.overworld();
        var origin = EnemyGallery.build(server);
        var box = new AABB(origin.getX(), origin.getY(), origin.getZ(), origin.getX() + 60, origin.getY() + EnemyGallery.HEIGHT, origin.getZ() + 70);
        // The gallery's creatures are the ones standing still that cannot be hurt; a creature the world spawned near it is not the gallery's.
        Supplier<List<Mob>> gallery = () -> HullEntities.inBox(level, Mob.class, box).stream().filter(m -> m.isNoAi() && m.isInvulnerable()).toList();
        var mobs = gallery.get();
        ctx.assertTrue(mobs.size() == EnemyGallery.count(), "The gallery holds " + EnemyGallery.count() + " creatures, found " + mobs.size());
        ctx.assertTrue(mobs.stream().allMatch(m -> m.isPersistenceRequired() && m.getCustomName() == null), "Every creature stays, and has no name tag");
        ctx.assertTrue(mobs.stream().map(m -> m.getType()).distinct().count() >= 10, "At least ten different kinds");
        // Rebuilding replaces the hall: the count does not grow.
        EnemyGallery.build(server);
        ctx.assertTrue(gallery.get().size() == EnemyGallery.count(), "A second build replaces the first");
        gallery.get().forEach(Mob::discard);
        ctx.succeed();
    }
}
