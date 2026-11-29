package com.nullandkale.nullspace.content.entity;

import com.nullandkale.nullspace.worldgen.encounters.SiteThreats;

import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.skeleton.Stray;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;

/**
 * The lost crews of wrecked ships (docs/design/planet-resources.md, mobs): a zombie, a zombie villager, a skeleton, a stray and a wither skeleton that
 * always wear the space suit, as vanilla has the Husk and the Stray. They are our mobs, not regular ones: they walk the airless planets and derelicts, and
 * their drops are their own loot tables', wherever they die ({@code data/nullspace/loot_table/entities/suited_*.json}). Each dresses itself in the suit
 * when it spawns, by any path ({@link SiteThreats#suit}), and a suited zombie never breaks doors, which would let it vent the rooms.
 */
public final class SuitedCrew
{
    /** A mob that wears the suit from its first tick; a site's crew code does not dress it again. */
    public interface Suited
    {
    }

    public static final class SuitedZombie extends Zombie implements Suited
    {
        public SuitedZombie(EntityType<? extends Zombie> type, Level level)
        {
            super(type, level);
        }

        @Override
        protected void customServerAiStep(net.minecraft.server.level.ServerLevel level)
        {
            super.customServerAiStep(level);
            VacuumPursuit.tick(level, this);
        }

        @Override
        public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty, EntitySpawnReason reason, SpawnGroupData data)
        {
            var result = super.finalizeSpawn(level, difficulty, reason, data);
            setCanBreakDoors(false);
            SiteThreats.suit(this, difficulty);
            return result;
        }
    }

    public static final class SuitedZombieVillager extends ZombieVillager implements Suited
    {
        public SuitedZombieVillager(EntityType<? extends ZombieVillager> type, Level level)
        {
            super(type, level);
        }

        @Override
        protected void customServerAiStep(net.minecraft.server.level.ServerLevel level)
        {
            super.customServerAiStep(level);
            VacuumPursuit.tick(level, this);
        }

        @Override
        public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty, EntitySpawnReason reason, SpawnGroupData data)
        {
            var result = super.finalizeSpawn(level, difficulty, reason, data);
            setCanBreakDoors(false);
            SiteThreats.suit(this, difficulty);
            return result;
        }
    }

    public static final class SuitedSkeleton extends Skeleton implements Suited
    {
        public SuitedSkeleton(EntityType<? extends Skeleton> type, Level level)
        {
            super(type, level);
        }

        @Override
        protected void customServerAiStep(net.minecraft.server.level.ServerLevel level)
        {
            super.customServerAiStep(level);
            VacuumPursuit.tick(level, this);
        }

        @Override
        public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty, EntitySpawnReason reason, SpawnGroupData data)
        {
            var result = super.finalizeSpawn(level, difficulty, reason, data);
            SiteThreats.suit(this, difficulty);
            return result;
        }
    }

    public static final class SuitedStray extends Stray implements Suited
    {
        public SuitedStray(EntityType<? extends Stray> type, Level level)
        {
            super(type, level);
        }

        @Override
        protected void customServerAiStep(net.minecraft.server.level.ServerLevel level)
        {
            super.customServerAiStep(level);
            VacuumPursuit.tick(level, this);
        }

        @Override
        public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty, EntitySpawnReason reason, SpawnGroupData data)
        {
            var result = super.finalizeSpawn(level, difficulty, reason, data);
            SiteThreats.suit(this, difficulty);
            return result;
        }
    }

    public static final class SuitedWitherSkeleton extends WitherSkeleton implements Suited
    {
        public SuitedWitherSkeleton(EntityType<? extends WitherSkeleton> type, Level level)
        {
            super(type, level);
        }

        @Override
        protected void customServerAiStep(net.minecraft.server.level.ServerLevel level)
        {
            super.customServerAiStep(level);
            VacuumPursuit.tick(level, this);
        }

        @Override
        public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty, EntitySpawnReason reason, SpawnGroupData data)
        {
            var result = super.finalizeSpawn(level, difficulty, reason, data);
            SiteThreats.suit(this, difficulty);
            return result;
        }
    }

    private static <T extends Entity> EntityType<T> register(String id, EntityType.EntityFactory<T> factory, EntityType<?> like, boolean fire)
    {
        var key = ResourceKey.create(Registries.ENTITY_TYPE, Identifier.parse("nullspace:" + id));
        var size = like.getDimensions();
        var builder = EntityType.Builder.of(factory, MobCategory.MONSTER).sized(size.width(), size.height()).eyeHeight(size.eyeHeight()).clientTrackingRange(8);
        if (fire)
            builder = builder.fireImmune();
        return Registry.register(BuiltInRegistries.ENTITY_TYPE, key, builder.build(key));
    }

    public static final EntityType<SuitedZombie> ZOMBIE = register("suited_zombie", SuitedZombie::new, EntityTypes.ZOMBIE, false);
    public static final EntityType<SuitedZombieVillager> ZOMBIE_VILLAGER = register("suited_zombie_villager", SuitedZombieVillager::new, EntityTypes.ZOMBIE_VILLAGER, false);
    public static final EntityType<SuitedSkeleton> SKELETON = register("suited_skeleton", SuitedSkeleton::new, EntityTypes.SKELETON, false);
    public static final EntityType<SuitedStray> STRAY = register("suited_stray", SuitedStray::new, EntityTypes.STRAY, false);
    public static final EntityType<SuitedWitherSkeleton> WITHER_SKELETON = register("suited_wither_skeleton", SuitedWitherSkeleton::new, EntityTypes.WITHER_SKELETON, true);

    public static void initialize()
    {
        for (var type : java.util.List.of(ZOMBIE, ZOMBIE_VILLAGER, SKELETON, STRAY, WITHER_SKELETON))
            Stowaways.place(type, false);
        FabricDefaultAttributeRegistry.register(ZOMBIE, Zombie.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_VILLAGER, Zombie.createAttributes());
        FabricDefaultAttributeRegistry.register(SKELETON, AbstractSkeleton.createAttributes());
        FabricDefaultAttributeRegistry.register(STRAY, AbstractSkeleton.createAttributes());
        FabricDefaultAttributeRegistry.register(WITHER_SKELETON, AbstractSkeleton.createAttributes());
    }

    private SuitedCrew()
    {
    }
}
