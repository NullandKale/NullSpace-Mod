package com.nullandkale.nullspace.render.entity;

import com.nullandkale.nullspace.content.entity.Stowaways;

import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.monster.slime.SlimeModel;
import net.minecraft.client.model.monster.spider.SpiderModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.entity.layers.EyesLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.CreeperRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.entity.state.SlimeRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;

import com.mojang.blaze3d.vertex.PoseStack;

/**
 * Draws the stowaways ({@link Stowaways}) as the vanilla creatures with the mod's own textures. Nothing here touches the
 * vanilla creatures' textures, so they look the same on planets. The ghost creeper is drawn translucent, the spiders get
 * their own eye glow, and the violet slime gets its own outer shell.
 */
public final class StowawayRenderers
{
    private static Identifier texture(String name)
    {
        return Identifier.parse("nullspace:textures/entity/" + name + ".png");
    }

    private static final Identifier GHOST_CREEPER = texture("ghost_creeper");
    private static final Identifier PALE_SPIDER = texture("pale_spider");
    private static final Identifier PALE_CAVE_SPIDER = texture("pale_cave_spider");
    private static final Identifier PALE_SPIDER_EYES = texture("pale_spider_eyes");
    private static final Identifier PALE_SILVERFISH = texture("pale_silverfish");
    private static final Identifier VIOLET_SLIME = texture("violet_slime");
    private static final Identifier VIOLET_BLAZE = texture("violet_blaze");
    /** The slime and the blaze in grey, for one that came through a warp core's failed containment: drawn tinted in the core's colour. */
    private static final Identifier BREACH_SLIME = texture("breach_slime");
    private static final Identifier BREACH_BLAZE = texture("breach_blaze");

    /** The colour to multiply a breach monster by: opaque, or white for one in its own violet. */
    private static int tint(int color)
    {
        return color == 0 ? -1 : 0xFF000000 | color;
    }

    private static final class TintedSlimeState extends SlimeRenderState
    {
        int color;
    }

    private static final class TintedBlazeState extends LivingEntityRenderState
    {
        int color;
    }

    public static void register()
    {
        EntityRendererRegistry.register(Stowaways.GHOST_CREEPER, GhostCreeper::new);
        EntityRendererRegistry.register(Stowaways.PALE_SPIDER, PaleSpider::new);
        EntityRendererRegistry.register(Stowaways.PALE_CAVE_SPIDER, PaleCaveSpider::new);
        EntityRendererRegistry.register(Stowaways.PALE_SILVERFISH, PaleSilverfish::new);
        EntityRendererRegistry.register(Stowaways.VIOLET_SLIME, VioletSlime::new);
        EntityRendererRegistry.register(Stowaways.VIOLET_BLAZE, VioletBlaze::new);
        // The suited crews look like their vanilla kin; the suit is their armour.
        EntityRendererRegistry.register(com.nullandkale.nullspace.content.entity.SuitedCrew.ZOMBIE, ZombieRenderer::new);
        EntityRendererRegistry.register(com.nullandkale.nullspace.content.entity.SuitedCrew.ZOMBIE_VILLAGER, ZombieVillagerRenderer::new);
        EntityRendererRegistry.register(com.nullandkale.nullspace.content.entity.SuitedCrew.SKELETON, SkeletonRenderer::new);
        EntityRendererRegistry.register(com.nullandkale.nullspace.content.entity.SuitedCrew.STRAY, StrayRenderer::new);
        EntityRendererRegistry.register(com.nullandkale.nullspace.content.entity.SuitedCrew.WITHER_SKELETON, WitherSkeletonRenderer::new);
    }

    /** Grey and half transparent: the body is drawn with blending, which the vanilla creeper's cutout pass would draw solid. */
    private static final class GhostCreeper extends CreeperRenderer
    {
        GhostCreeper(EntityRendererProvider.Context context)
        {
            super(context);
        }

        @Override
        public Identifier getTextureLocation(CreeperRenderState state)
        {
            return GHOST_CREEPER;
        }

        @Override
        protected RenderType getRenderType(CreeperRenderState state, boolean visible, boolean translucent, boolean glowing)
        {
            return visible ? RenderTypes.entityTranslucentCull(GHOST_CREEPER) : super.getRenderType(state, visible, translucent, glowing);
        }
    }

    private static EyesLayer<LivingEntityRenderState, SpiderModel> eyes(RenderLayerParent<LivingEntityRenderState, SpiderModel> parent)
    {
        return new EyesLayer<>(parent)
        {
            @Override
            public RenderType renderType()
            {
                return RenderTypes.eyes(PALE_SPIDER_EYES);
            }
        };
    }

    private static final class PaleSpider extends SpiderRenderer<Stowaways.PaleSpider>
    {
        PaleSpider(EntityRendererProvider.Context context)
        {
            super(context, ModelLayers.SPIDER);
            layers.clear();
            addLayer(eyes(this));
        }

        @Override
        public Identifier getTextureLocation(LivingEntityRenderState state)
        {
            return PALE_SPIDER;
        }
    }

    private static final class PaleCaveSpider extends SpiderRenderer<Stowaways.PaleCaveSpider>
    {
        PaleCaveSpider(EntityRendererProvider.Context context)
        {
            super(context, ModelLayers.CAVE_SPIDER);
            shadowRadius *= 0.7F;
            layers.clear();
            addLayer(eyes(this));
        }

        @Override
        protected void scale(LivingEntityRenderState state, PoseStack pose)
        {
            pose.scale(0.7F, 0.7F, 0.7F);
        }

        @Override
        public Identifier getTextureLocation(LivingEntityRenderState state)
        {
            return PALE_CAVE_SPIDER;
        }
    }

    private static final class PaleSilverfish extends SilverfishRenderer
    {
        PaleSilverfish(EntityRendererProvider.Context context)
        {
            super(context);
        }

        @Override
        public Identifier getTextureLocation(LivingEntityRenderState state)
        {
            return PALE_SILVERFISH;
        }
    }

    private static final class VioletSlime extends SlimeRenderer
    {
        VioletSlime(EntityRendererProvider.Context context)
        {
            super(context);
            layers.clear();
            var outer = new SlimeModel(context.bakeLayer(ModelLayers.SLIME_OUTER));
            addLayer(new RenderLayer<SlimeRenderState, SlimeModel>(this)
            {
                @Override
                public void submit(PoseStack pose, SubmitNodeCollector collector, int light, SlimeRenderState state, float yRot, float xRot)
                {
                    if (state.isInvisible)
                        return;
                    int color = state instanceof TintedSlimeState tinted ? tinted.color : 0;
                    collector.order(1).submitModel(outer, state, pose, RenderTypes.entityTranslucent(color == 0 ? VIOLET_SLIME : BREACH_SLIME), light, LivingEntityRenderer.getOverlayCoords(state, 0F), tint(color), null, state.outlineColor);
                }
            });
        }

        @Override
        public SlimeRenderState createRenderState()
        {
            return new TintedSlimeState();
        }

        @Override
        public void extractRenderState(net.minecraft.world.entity.monster.cubemob.Slime slime, SlimeRenderState state, float partialTicks)
        {
            super.extractRenderState(slime, state, partialTicks);
            if (state instanceof TintedSlimeState tinted)
                tinted.color = slime instanceof Stowaways.Breach breach ? breach.breachColor() : 0;
        }

        @Override
        protected int getModelTint(SlimeRenderState state)
        {
            return state instanceof TintedSlimeState tinted ? tint(tinted.color) : -1;
        }

        @Override
        public Identifier getTextureLocation(SlimeRenderState state)
        {
            return state instanceof TintedSlimeState tinted && tinted.color != 0 ? BREACH_SLIME : VIOLET_SLIME;
        }
    }

    private static final class VioletBlaze extends BlazeRenderer
    {
        VioletBlaze(EntityRendererProvider.Context context)
        {
            super(context);
        }

        @Override
        public LivingEntityRenderState createRenderState()
        {
            return new TintedBlazeState();
        }

        @Override
        public void extractRenderState(net.minecraft.world.entity.monster.Blaze blaze, LivingEntityRenderState state, float partialTicks)
        {
            super.extractRenderState(blaze, state, partialTicks);
            if (state instanceof TintedBlazeState tinted)
                tinted.color = blaze instanceof Stowaways.Breach breach ? breach.breachColor() : 0;
        }

        @Override
        protected int getModelTint(LivingEntityRenderState state)
        {
            return state instanceof TintedBlazeState tinted ? tint(tinted.color) : -1;
        }

        @Override
        public Identifier getTextureLocation(LivingEntityRenderState state)
        {
            return state instanceof TintedBlazeState tinted && tinted.color != 0 ? BREACH_BLAZE : VIOLET_BLAZE;
        }
    }

    private StowawayRenderers()
    {
    }
}
