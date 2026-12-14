package com.nullandkale.nullspace.render.entity;

import com.nullandkale.nullspace.gameplay.farms.Drone;
import com.nullandkale.nullspace.gameplay.farms.FarmBlocks;

import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;

/** A Tree Farm's drone: the repair bot's body and bob ({@link RepairBotRenderer.Model}) in the farm's colours, lit like it. */
public final class DroneRenderer extends MobRenderer<Drone, LivingEntityRenderState, RepairBotRenderer.Model>
{
    private static final Identifier TEXTURE = Identifier.parse("nullspace:textures/entity/drone.png");

    public static void register()
    {
        EntityRendererRegistry.register(FarmBlocks.DRONE, DroneRenderer::new);
    }

    public DroneRenderer(EntityRendererProvider.Context context)
    {
        super(context, new RepairBotRenderer.Model(context.bakeLayer(RepairBotRenderer.LAYER)), 0.3F);
    }

    @Override
    protected int getBlockLightLevel(Drone entity, BlockPos pos)
    {
        return Math.max(8, super.getBlockLightLevel(entity, pos));
    }

    @Override
    public Identifier getTextureLocation(LivingEntityRenderState state)
    {
        return TEXTURE;
    }

    @Override
    public LivingEntityRenderState createRenderState()
    {
        return new LivingEntityRenderState();
    }
}
