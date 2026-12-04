package com.nullandkale.nullspace.model.space;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.*;
import net.minecraft.world.phys.Vec3;

public final class SpaceDefinitionGameTest
{
    @GameTest
    public void generatedCompanionsFitTheSurfaceAngularSizeBound(GameTestHelper ctx)
    {
        int companions = 0;
        for (var destination : LocalSpaces.DESTINATIONS)
        {
            var scene = SceneCatalog.region(ctx.getLevel().getServer(), destination.id());
            var bodies = scene.getListOrEmpty("bodies").stream().map(t -> (CompoundTag) t).toList();
            var primary = bodies.stream().filter(b -> b.getStringOr("name", "").equals(destination.name())).findFirst().orElseThrow();
            for (var other : bodies)
                if (other != primary && other.getStringOr("kind", "").equals("moon"))
                {
                    companions++;
                    var center = new Vec3(primary.getDoubleOr("x", 0), primary.getDoubleOr("y", 0), primary.getDoubleOr("z", 0));
                    var position = new Vec3(other.getDoubleOr("x", 0), other.getDoubleOr("y", 0), other.getDoubleOr("z", 0));
                    double near = position.distanceTo(center) - primary.getDoubleOr("radius", 0);
                    ctx.assertTrue(2 * Math.asin(other.getDoubleOr("radius", 0) / near) <= CelestialLayout.MOON_DIAMETER + 1e-10, "Generated companion must fit the surface angular-size bound in " + destination.id());
                }
        }
        ctx.assertTrue(companions > 0, "Generated destinations must contain companions to check");
        ctx.succeed();
    }

    @GameTest
    public void migrationPreservesExistingBodyIdentitiesAndPositions(GameTestHelper ctx)
    {
        var store = WorldStore.get(ctx.getLevel().getServer());
        var original = store.snapshot().get("scene");
        try
        {
            var legacy = new CompoundTag();
            legacy.putInt("version", 1);
            legacy.putLong("seed", 19);
            var bodies = new ListTag();
            var b = new CompoundTag();
            b.putString("id", "test:existing");
            b.putString("kind", "planet");
            b.putString("name", "Saved world");
            b.putDouble("x", 1234.5);
            b.putDouble("radius", 25);
            b.putInt("color", 0xff998877);
            bodies.add(b);
            legacy.put("bodies", bodies);
            store.document("scene", legacy);
            var migrated = SceneCatalog.get(ctx.getLevel().getServer());
            var decoded = SpaceDefinitionCodec.decode(migrated);
            ctx.assertTrue(decoded.bodies().getFirst().id().equals("test:existing") && decoded.bodies().getFirst().center().x == 1234.5, "Migration must preserve stable saved bodies and coordinates");
            ctx.assertTrue(!decoded.volumes().isEmpty() && !decoded.fields().isEmpty() && decoded.bodies().stream().anyMatch(body -> body.kind() == 4), "Migration adds procedural nebula, belt and comet definitions");
            ctx.assertTrue(SceneCatalog.get(ctx.getLevel().getServer()).equals(migrated), "Repeated reads cannot remigrate or reset a scene");
            ctx.succeed();
        }
        finally
        {
            if (original == null)
                store.document("scene", null);
            else
                store.document("scene", original);
            store.save();
        }
    }

}
