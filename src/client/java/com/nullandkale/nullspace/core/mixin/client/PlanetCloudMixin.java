package com.nullandkale.nullspace.core.mixin.client;

import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.render.scene.SpaceSceneRenderer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CloudRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Minecraft's own cloud layer gives way to ours: under a planet sky our clouds are drawn instead, and in space there are no world clouds at all. Space drew
 * vanilla's grid of grey cloud boxes over everything; against black space they were invisible, but over a planet filling the window, coming in to land,
 * they showed as a grid of dark squares across the whole planet (the live session of November 27).
 */
@Mixin(CloudRenderer.class)
public abstract class PlanetCloudMixin
{
    @Inject(method = {"render(Lnet/minecraft/client/CloudStatus;Lcom/mojang/renderpearl/api/commands/RenderPass;)V", "renderOit"}, at = @At("HEAD"), cancellable = true)
    private void nullspace$clouds(CallbackInfo ci)
    {
        var level = Minecraft.getInstance().level;
        if (level != null && level.dimension() == TravelService.SPACE || SpaceSceneRenderer.planetSkyReady() && SpaceSceneRenderer.computeReady())
            ci.cancel();
    }
}
