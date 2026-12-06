package com.nullandkale.nullspace.gameplay.farms;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * A Tree Farm's drone while it is out working (docs/design/planet-farms.md#tree-farm): the repair bot's body in its own colours, friendly, with the repair
 * bot's 16 health. It has no mind of its own: its farm flies it ({@link TreeFarmBlockEntity}), through the canopy it is cutting. It is never saved (its type
 * has no save), so a restart finds every drone back in its farm's slot; one its farm no longer flies goes. One that is killed is lost, and what it carried
 * falls where it died.
 */
public final class Drone extends Mob
{
    /** The farm flying it, on the server; a drone no farm flies leaves the world. */
    private TreeFarmBlockEntity farm;

    public Drone(EntityType<? extends Drone> type, Level level)
    {
        super(type, level);
        setNoGravity(true);
        noPhysics = true;
    }

    public static AttributeSupplier.Builder attributes()
    {
        return Mob.createMobAttributes().add(Attributes.MAX_HEALTH, 16).add(Attributes.FLYING_SPEED, 0.45);
    }

    void workFor(TreeFarmBlockEntity farm)
    {
        this.farm = farm;
    }

    /** Flies a step toward a point, at most {@code speed} blocks, facing where it goes; true once it is there. */
    boolean fly(Vec3 to, double speed)
    {
        var from = position();
        var way = to.subtract(from);
        double length = way.length();
        if (length > 1.0E-4)
        {
            float yaw = (float) (Math.atan2(way.z, way.x) * (180 / Math.PI)) - 90F;
            setYRot(yaw);
            setYHeadRot(yaw);
            setYBodyRot(yaw);
        }
        if (length <= speed)
        {
            setPos(to);
            return true;
        }
        setPos(from.add(way.scale(speed / length)));
        return false;
    }

    @Override
    public void tick()
    {
        noPhysics = true;
        super.tick();
        if (!level().isClientSide() && (farm == null || farm.isRemoved() || !farm.flies(this)))
            discard();
    }

    @Override
    public boolean removeWhenFarAway(double distance)
    {
        return false;
    }

    @Override
    public boolean isPushable()
    {
        return false;
    }

    @Override
    public boolean canBeLeashed()
    {
        return false;
    }

    @Override
    public boolean canBreatheUnderwater()
    {
        return true;
    }
}
