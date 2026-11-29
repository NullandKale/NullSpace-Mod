package com.nullandkale.nullspace.core.mixin;

import com.nullandkale.nullspace.content.entity.Stowaways;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.entity.monster.Blaze;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** A violet blaze trails violet smoke where a blaze trails grey: the particle a blaze spawns each tick, swapped for the violet blaze alone. */
@Mixin(Blaze.class)
public abstract class VioletBlazeSmokeMixin
{
    @ModifyArg(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"), index = 0)
    private ParticleOptions nullspace$violetSmoke(ParticleOptions particle)
    {
        return (Object) this instanceof Stowaways.VioletBlaze ? Stowaways.VioletBlaze.SMOKE : particle;
    }
}
