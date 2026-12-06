package com.nullandkale.nullspace.render.block;

import com.nullandkale.nullspace.gameplay.farms.FarmBlocks;
import com.nullandkale.nullspace.gameplay.farms.MiningLaserBlockEntity;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;

import com.mojang.blaze3d.vertex.PoseStack;
import org.jspecify.annotations.Nullable;

/**
 * A Mining Laser's beam: for a second after each shot, a red beam from the laser's lens down to the floor of the shaft, drawn as vanilla draws a beacon's
 * (docs/design/planet-farms.md#mining-laser).
 */
public final class LaserBeamRenderer implements BlockEntityRenderer<MiningLaserBlockEntity, LaserBeamRenderer.State>
{
    private static final int COLOR = 0xffff5c3c;

    public static void register()
    {
        BlockEntityRenderers.register(FarmBlocks.LASER, LaserBeamRenderer::new);
    }

    public static final class State extends BlockEntityRenderState
    {
        float animationTime;
        int depth;
        boolean firing;
    }

    public LaserBeamRenderer(BlockEntityRendererProvider.Context context)
    {
    }

    @Override
    public State createRenderState()
    {
        return new State();
    }

    @Override
    public void extractRenderState(MiningLaserBlockEntity laser, State state, float partialTicks, Vec3 camera, ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress)
    {
        BlockEntityRenderer.super.extractRenderState(laser, state, partialTicks, camera, breakProgress);
        long now = laser.getLevel() == null ? 0 : laser.getLevel().getGameTime();
        state.firing = laser.firedAt() != Long.MIN_VALUE && now - laser.firedAt() >= 0 && now - laser.firedAt() < MiningLaserBlockEntity.BEAM_TICKS && laser.beamDepth() > 0;
        state.depth = laser.beamDepth();
        state.animationTime = Math.floorMod(now, 40) + partialTicks;
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera)
    {
        // From the lens on the laser's underside down to the shaft's floor: a beam whose height is negative runs downward.
        if (state.firing)
            BeaconRenderer.submitBeaconBeam(pose, collector, BeaconRenderer.BEAM_LOCATION, 1F, state.animationTime, 0, -state.depth, COLOR, 0.15F, 0.2F);
    }

    @Override
    public boolean shouldRenderOffScreen()
    {
        return true;
    }

    @Override
    public int getViewDistance()
    {
        return Minecraft.getInstance().options.getEffectiveRenderDistance() * 16;
    }
}
