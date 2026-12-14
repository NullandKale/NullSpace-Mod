package com.nullandkale.nullspace.core.mixin;

import com.nullandkale.nullspace.gameplay.claims.ShipClaims;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.Level;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Claims: a TNT lit with no igniter (by redstone, by another blast, from a dispenser) is charged as it is lit to whoever placed its block, or to the
 * owner of the claim it was lit in, so its blast breaks what that player's crew may break (docs/design/crews-and-claims.md#raiding).
 */
@Mixin(PrimedTnt.class)
public abstract class ClaimTntMixin
{
    @Inject(method = "<init>(Lnet/minecraft/world/level/Level;DDDLnet/minecraft/world/entity/LivingEntity;)V", at = @At("RETURN"))
    private void nullspace$chargeIgniter(Level level, double x, double y, double z, LivingEntity owner, CallbackInfo ci)
    {
        if (owner == null && level instanceof ServerLevel server)
            ShipClaims.primed((PrimedTnt) (Object) this, server);
    }
}
