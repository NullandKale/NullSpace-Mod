package com.nullandkale.nullspace.core.mixin;

import com.nullandkale.nullspace.gameplay.claims.ShipClaims;
import com.nullandkale.nullspace.gameplay.combat.ShipCombat;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerExplosion;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerExplosion.class)
public abstract class ShipExplosionMixin
{
    /** Claims: a mob's or an outsider's explosion breaks none of a claimed ship's blocks (docs/design/crews-and-claims.md#raiding). Air still goes. */
    @Inject(method = "calculateExplodedPositions", at = @At("RETURN"))
    private void nullspace$protectClaims(CallbackInfoReturnable<List<BlockPos>> ci)
    {
        ShipClaims.filter((ServerExplosion) (Object) this, ci.getReturnValue());
    }

    @Inject(method = "explode", at = @At("RETURN"))
    private void nullspace$propagateBlast(CallbackInfoReturnable<Integer> ci)
    {
        var explosion = (ServerExplosion) (Object) this;
        ShipCombat.localExplosion(explosion.level(), explosion.center(), explosion.radius(), explosion.getDirectSourceEntity());
        ShipAir.blast(explosion.level(), explosion.center(), explosion.radius());
    }
}
