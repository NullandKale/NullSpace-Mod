package com.nullandkale.nullspace.render.scene;

import com.nullandkale.nullspace.gameplay.scene.ScenePackets;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.optics.SceneCamera;
import com.nullandkale.nullspace.model.space.ScenePose;
import com.nullandkale.nullspace.render.SpaceSettings;
import com.nullandkale.nullspace.render.compute.SpaceComputeRenderer;
import com.nullandkale.nullspace.render.compute.WorldVolumeBridge;
import com.nullandkale.nullspace.ui.screen.SceneScreen;

import java.util.*;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.api.textures.*;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.lwjgl.system.MemoryStack;

/**
 * Composes the same viewport around the real local hull. Native opaque depth protects cockpit
 * geometry.
 */
public final class SpaceSceneRenderer
{
    private static final RenderPipeline COMPOSE = composePipeline();

    private static RenderPipeline composePipeline()
    {
        var pipeline = RenderPipeline.builder();
        pipeline.withLocation(Identifier.parse("nullspace:scene_compose"));
        pipeline.withVertexShader(Identifier.parse("nullspace:core/scene_compose"));
        pipeline.withFragmentShader(Identifier.parse("nullspace:core/scene_compose"));
        pipeline.withBindGroupLayout(BindGroupLayouts.PROJECTION);
        pipeline.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1);
        pipeline.withPrimitiveTopology(PrimitiveTopology.TRIANGLES);
        pipeline.withCull(false);
        pipeline.withDepthStencilState(DepthStencilState.DEFAULT);
        pipeline.withColorTargetState(new ColorTargetState(Optional.empty(), GpuFormat.RGBA8_UNORM, 15));
        return RenderPipelines.register(pipeline.build());
    }

    private static ScenePackets.Frame frame;
    private static CompoundTag cameraScene;
    private static SceneViewport viewport;
    private static GpuBuffer depth;
    private static boolean prepared;
    private static final Matrix4f nativeViewProjection = new Matrix4f();
    /** An operator's debug view of the holding dimension: every real block and entity, and no sky or ship pictures ({@code /nullspace debug holding}). */
    private static boolean holding;

    public static void holdingView(boolean on)
    {
        holding = on;
    }

    public static void update(ScenePackets.Frame next)
    {
        if (frame == null || !frame.lease().equals(next.lease()) || next.revision() > frame.revision())
        {
            frame = next;
            cameraScene = SceneViewport.cameraView(next.scene());
        }
    }

    public static void prepare(Matrix4f worldProjection)
    {
        prepared = false;
        var mc = Minecraft.getInstance();
        if (holding)
            return;
        if (mc.gui.screen() instanceof SceneScreen screen)
        {
            screen.renderFrame();
            return;
        }
        if (frame == null || mc.level == null || (!mc.level.dimension().equals(TravelService.SPACE) && (!frame.scene().getBooleanOr("planetSky", false) || !SpaceSettings.get().planetSky)) || !frame.scene().getStringOr("dimension", "").equals(mc.level.dimension().identifier().toString()))
            return;
        var scene = SceneMotion.resolve(cameraScene);
        var camera = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
        var subjects = scene.getListOrEmpty("subjects");
        var observer = subjects.stream().map(t -> (CompoundTag) t).filter(t -> t.getStringOr("id", "").equals(scene.getStringOr("observer", ""))).findFirst().orElse(null);
        if (observer == null)
            return;
        var origin = BlockPos.of(observer.getLongOr("base", 0));
        if (!scene.getBooleanOr("planetSky", false) && mc.player != null && observerBounds(observer).stream().noneMatch(box -> box.contains(mc.player.position())))
            return;
        var offset = camera.pos.subtract(Vec3.atLowerCornerOf(origin));
        var pose = ScenePose.read(observer);
        if (viewport != null && viewport.target.width != SpaceSettings.width())
        {
            viewport.close();
            viewport = null;
        }
        if (depth == null)
            depth = RenderSystem.getDevice().createBuffer(() -> "Space depth conversion", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, 64);
        if (viewport == null)
        {
            viewport = new SceneViewport(SpaceSettings.width(), SpaceSettings.height());
        }
        boolean zeroOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
        var aligned = SceneCamera.compose(camera.projectionMatrix, worldProjection, camera.viewRotationMatrix, pose.orientation(), zeroOne);
        var shift = aligned.eyeOffset();
        scene.putDouble("cameraX", offset.x + shift.x);
        scene.putDouble("cameraY", offset.y + shift.y);
        scene.putDouble("cameraZ", offset.z + shift.z);
        var sourceProjection = aligned.depthProjection();
        nativeViewProjection.set(aligned.nativeProjection());
        viewport.render(scene, 0, 0, 70, aligned.projection());
        var conversion = new Matrix4f().zero().m00(sourceProjection.m22()).m01(sourceProjection.m32()).m02(camera.projectionMatrix.m22()).m03(camera.projectionMatrix.m32()).m10(zeroOne ? 1 : 0);
        try (var stack = MemoryStack.stackPush())
        {
            var bytes = stack.malloc(64);
            conversion.get(0, bytes);
            RenderSystem.getDevice().createCommandEncoder().writeToBuffer(depth.slice(), bytes);
        }
        prepared = true;
    }

    public static void compose(RenderPass pass)
    {
        if (prepared)
        {
            var sampler = RenderSystem.getSamplerCache().getSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.NEAREST, FilterMode.NEAREST, false);
            pass.setPipeline(RenderSystem.getCompiledPipeline(COMPOSE));
            pass.setUniform("Projection", depth);
            pass.setUniform("Sampler0", viewport.target.getColorTextureView(), sampler);
            pass.setUniform("Sampler1", viewport.target.getDepthTextureView(), sampler);
            pass.draw(3, 1, 0, 0);
            RenderSystem.bindDefaultUniforms(pass);
            var atlas = Minecraft.getInstance().getTextureManager().getTexture(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS);
            pass.setUniform("Sampler0", atlas.getTextureView(), atlas.getSampler());
        }
        MonitorRenderer.compose(pass);
    }

    public static boolean physicalVisible(net.minecraft.world.phys.AABB box)
    {
        var mc = Minecraft.getInstance();
        if (holding || mc.level == null || !mc.level.dimension().equals(TravelService.SPACE))
            return true;
        if (frame == null)
            return mc.player == null || mc.player.getBoundingBox().inflate(104).intersects(box);
        var observer = frame.scene().getListOrEmpty("subjects").stream().map(t -> (CompoundTag) t).filter(t -> t.getStringOr("id", "").equals(frame.scene().getStringOr("observer", ""))).findFirst().orElse(null);
        if (observer == null)
            return mc.player == null || mc.player.getBoundingBox().inflate(104).intersects(box);
        var areas = observerBounds(observer);
        if (mc.player != null && areas.stream().noneMatch(area -> area.contains(mc.player.position())))
            return mc.player.getBoundingBox().inflate(104).intersects(box);
        return areas.stream().anyMatch(area -> area.intersects(box));
    }

    /** The real blocks drawn around the player: the observer's area, and those of vessels joined to it at a dock, each with room for EVA. */
    private static java.util.List<net.minecraft.world.phys.AABB> observerBounds(CompoundTag observer)
    {
        var out = new java.util.ArrayList<net.minecraft.world.phys.AABB>();
        out.add(area(observer));
        for (var tag : observer.getListOrEmpty("joined"))
            out.add(area((CompoundTag) tag));
        return out;
    }

    private static net.minecraft.world.phys.AABB area(CompoundTag vessel)
    {
        var p = BlockPos.of(vessel.getLongOr("base", 0));
        return new net.minecraft.world.phys.AABB(p.getX(), p.getY(), p.getZ(), p.getX() + vessel.getIntOr("width", 32), p.getY() + vessel.getIntOr("height", 32), p.getZ() + vessel.getIntOr("depth", 32)).inflate(72);
    }

    public static SceneViewport viewport()
    {
        return viewport;
    }

    public static boolean readyForScene(String id)
    {
        return prepared && viewport != null && frame != null && id.equals(frame.scene().getStringOr("sceneId", ""));
    }

    private static float fadeStart = Float.MAX_VALUE, fadeEnd = Float.MAX_VALUE;

    /**
     * Where far terrain fades out, in blocks across the ground. With a planet sky vanilla's fog is switched off and the fade is done
     * in the composite instead, into what the sky draws behind the terrain at the same pixel (the ground past the loaded terrain,
     * seen through the air), so no biome-coloured band shows at the edge. Called every frame by the fog mixin; both values are
     * huge when there is nothing to fade.
     */
    public static void chunkFade(float start, float end)
    {
        fadeStart = start;
        fadeEnd = end;
    }

    /** The fade range for a view: the main world's own, and none for monitors and other viewports. */
    public static float[] chunkFadeFor(SpaceComputeRenderer compute)
    {
        boolean main = viewport != null && viewport.compute() == compute && planetSkyReady();
        return main && fadeEnd < 1e6f ? new float[]{fadeStart, fadeEnd} : new float[]{Float.MAX_VALUE, Float.MAX_VALUE};
    }

    /** The simulation time of the newest scene frame the server sent, in seconds of overworld game time; -1 before any. */
    public static double sceneTime()
    {
        return frame == null ? -1 : frame.scene().getDoubleOr("simulationTime", -1);
    }

    public static boolean planetSkyReady()
    {
        return prepared && frame != null && frame.scene().getBooleanOr("planetSky", false);
    }

    public static boolean computeReady()
    {
        return prepared && viewport != null && viewport.compute() != null;
    }

    public static Matrix4f nativeProjection()
    {
        return new Matrix4f(nativeViewProjection);
    }

    public static void initialize()
    {
        SpaceComputeRenderer.initialize();
        MonitorRenderer.initialize();
    }

    public static void close()
    {
        frame = null;
        cameraScene = null;
        prepared = false;
        MonitorRenderer.close();
        ScenePlayers.close();
        SceneViewport.clearSharedMeshes();
        if (viewport != null)
        {
            viewport.close();
            viewport = null;
        }
        if (depth != null)
        {
            depth.close();
            depth = null;
        }
        WorldVolumeBridge.clear();
        SpaceComputeRenderer.clear();
    }

    private SpaceSceneRenderer()
    {
    }
}
