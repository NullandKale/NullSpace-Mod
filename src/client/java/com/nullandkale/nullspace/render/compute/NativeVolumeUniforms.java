package com.nullandkale.nullspace.render.compute;

import com.nullandkale.nullspace.render.scene.SpaceSceneRenderer;

import java.util.*;

import net.minecraft.client.Minecraft;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.backend.opengl.*;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.opengl.GL43C.*;

/**
 * Applies the same cumulative optical field at native transparent fragment depths, including OIT.
 */
public final class NativeVolumeUniforms
{
    private record Locations(int enabled, int sampler, int depth, int info, int inverse, int sky, int fade, int up)
    {}

    private static final Map<Integer, Locations> LOCATIONS = new HashMap<>();
    private static boolean active;
    private static int oldTexture, oldSampler, oldDepth, oldDepthSampler, oldSky, oldSkySampler, skySampler;
    private static long binds;

    public static long binds()
    {
        return binds;
    }

    public static void begin()
    {
        if (active || !SpaceSceneRenderer.computeReady())
            return;
        int unit = glGetInteger(GL_ACTIVE_TEXTURE);
        glActiveTexture(GL_TEXTURE0 + 14);
        oldDepth = glGetInteger(GL_TEXTURE_BINDING_2D);
        oldDepthSampler = glGetIntegeri(GL_SAMPLER_BINDING, 14);
        glBindTexture(GL_TEXTURE_2D, ((GlTexture) SpaceSceneRenderer.viewport().compute().depth().texture()).glId());
        glBindSampler(14, 0);
        glActiveTexture(GL_TEXTURE0 + 15);
        oldTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
        oldSampler = glGetIntegeri(GL_SAMPLER_BINDING, 15);
        glBindTexture(GL_TEXTURE_2D, ((GlTexture) SpaceSceneRenderer.viewport().compute().prefix().texture()).glId());
        glBindSampler(15, 0);
        // The sky drawn behind the scene, for fading far water and glass into it like the opaque terrain.
        if (skySampler == 0)
        {
            skySampler = glGenSamplers();
            glSamplerParameteri(skySampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glSamplerParameteri(skySampler, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glSamplerParameteri(skySampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glSamplerParameteri(skySampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        }
        glActiveTexture(GL_TEXTURE0 + 13);
        oldSky = glGetInteger(GL_TEXTURE_BINDING_2D);
        oldSkySampler = glGetIntegeri(GL_SAMPLER_BINDING, 13);
        glBindTexture(GL_TEXTURE_2D, ((GlTexture) SpaceSceneRenderer.viewport().compute().skyBehind().texture()).glId());
        glBindSampler(13, skySampler);
        glActiveTexture(unit);
        active = true;
    }

    public static void end()
    {
        if (!active)
            return;
        int unit = glGetInteger(GL_ACTIVE_TEXTURE);
        glActiveTexture(GL_TEXTURE0 + 14);
        glBindTexture(GL_TEXTURE_2D, oldDepth);
        glBindSampler(14, oldDepthSampler);
        glActiveTexture(GL_TEXTURE0 + 15);
        glBindTexture(GL_TEXTURE_2D, oldTexture);
        glBindSampler(15, oldSampler);
        glActiveTexture(GL_TEXTURE0 + 13);
        glBindTexture(GL_TEXTURE_2D, oldSky);
        glBindSampler(13, oldSkySampler);
        glActiveTexture(unit);
        active = false;
    }

    public static void apply(int program)
    {
        if (program == 0)
            return;
        var locations = LOCATIONS.computeIfAbsent(program, p -> new Locations(glGetUniformLocation(p, "NullSpaceVolumeEnabled"), glGetUniformLocation(p, "NullSpaceVolume"), glGetUniformLocation(p, "NullSpaceDepth"), glGetUniformLocation(p, "NullSpaceVolumeInfo"), glGetUniformLocation(p, "NullSpaceInverseView"), glGetUniformLocation(p, "NullSpaceSky"), glGetUniformLocation(p, "NullSpaceFade"), glGetUniformLocation(p, "NullSpaceUp")));
        if (locations.enabled < 0)
            return;
        boolean enabled = active && SpaceSceneRenderer.computeReady();
        glUniform1f(locations.enabled, enabled ? 1 : 0);
        if (!enabled)
            return;
        var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        glUniform1i(locations.sampler, 15);
        glUniform1i(locations.depth, 14);
        glUniform4f(locations.info, target.width, target.height, RenderSystem.getDevice().getDeviceInfo().isZZeroToOne() ? 1 : 0, SpaceComputeRenderer.SLICES);
        var compute = SpaceSceneRenderer.viewport().compute();
        var fade = SpaceSceneRenderer.chunkFadeFor(compute);
        var up = compute.surfaceUp();
        if (locations.sky >= 0)
            glUniform1i(locations.sky, 13);
        if (locations.fade >= 0)
            glUniform4f(locations.fade, fade[0] < 1e6f ? fade[0] : 0, fade[1] < 1e6f ? fade[1] : 0, 0, 0);
        if (locations.up >= 0)
            glUniform3f(locations.up, up.x(), up.y(), up.z());
        try (var stack = MemoryStack.stackPush())
        {
            glUniformMatrix4fv(locations.inverse, false, SpaceSceneRenderer.nativeProjection().invert().get(stack.mallocFloat(16)));
        }
        binds++;
    }

    public static void remove(int program)
    {
        LOCATIONS.remove(program);
    }

    public static void clear()
    {
        end();
        if (skySampler != 0)
            glDeleteSamplers(skySampler);
        skySampler = 0;
        LOCATIONS.clear();
        binds = 0;
    }

    private NativeVolumeUniforms()
    {
    }
}
