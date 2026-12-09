package com.nullandkale.nullspace.render.block;

import com.nullandkale.nullspace.gameplay.warpcore.WarpCoreBlockEntity;
import com.nullandkale.nullspace.gameplay.warpcore.WarpCores;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;

import com.mojang.blaze3d.vertex.PoseStack;
import org.jspecify.annotations.Nullable;

/**
 * Draws a lit warp core's beam with the vanilla beacon beam ({@link BeaconRenderer#submitBeaconBeam}): straight up in the colours the stained
 * glass gives it, ending at the solid block that stops it, or running on into the sky as a beacon's does when nothing stops it.
 */
public final class WarpCoreRenderer implements BlockEntityRenderer<WarpCoreBlockEntity, WarpCoreRenderer.State>
{
    /** How far an unstopped beam is drawn, as a beacon's. */
    private static final int SKY = BeaconRenderer.MAX_RENDER_Y;

    public static void register()
    {
        BlockEntityRenderers.register(WarpCores.CORE, context -> new WarpCoreRenderer());
    }

    public static final class State extends BlockEntityRenderState
    {
        List<WarpCoreBlockEntity.Section> sections = List.of();
        boolean open;
        float animation, radius = 1;
    }

    @Override
    public State createRenderState()
    {
        return new State();
    }

    @Override
    public void extractRenderState(WarpCoreBlockEntity core, State state, float partialTicks, Vec3 camera, ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress)
    {
        BlockEntityRenderer.super.extractRenderState(core, state, partialTicks, camera, breakProgress);
        state.sections = core.sections();
        state.open = core.open();
        state.animation = core.getLevel() != null ? Math.floorMod(core.getLevel().getGameTime(), 40) + partialTicks : 0;
        float distance = (float) camera.subtract(Vec3.atCenterOf(state.blockPos)).horizontalDistance();
        var player = Minecraft.getInstance().player;
        state.radius = player != null && player.isScoping() ? 1 : Math.max(1, distance / 96F);
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera)
    {
        // The first section is the core block itself: the beam starts on top of it.
        int start = 1;
        for (int i = 0; i < state.sections.size(); i++)
        {
            var section = state.sections.get(i);
            int height = i == 0 ? section.height() - 1 : section.height();
            if (i == state.sections.size() - 1 && state.open)
                height = SKY;
            if (height > 0)
                BeaconRenderer.submitBeaconBeam(pose, collector, BeaconRenderer.BEAM_LOCATION, 1, state.animation, start, height, section.color(), BeaconRenderer.SOLID_BEAM_RADIUS * state.radius, BeaconRenderer.BEAM_GLOW_RADIUS * state.radius);
            start += height;
        }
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

    @Override
    public boolean shouldRender(WarpCoreBlockEntity core, Vec3 camera)
    {
        return Vec3.atCenterOf(core.getBlockPos()).multiply(1, 0, 1).closerThan(camera.multiply(1, 0, 1), getViewDistance());
    }
}
