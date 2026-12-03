package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.ClientClosing;

import java.util.Optional;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.server.WorldStem;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A world opens only once the last one has closed ({@link ClientClosing}). The disconnect is counted while it runs; a world load that starts inside it is held
 * and started at the head of the next client tick, which never runs inside a disconnect (its wait draws frames, and Fabric's test code runs between them).
 */
@Mixin(Minecraft.class)
abstract class ClientClosingMixin
{
    @WrapMethod(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V")
    private void nullspace$countClosing(Screen screen, boolean keepResourcePacks, boolean stopSound, Operation<Void> original)
    {
        ClientClosing.entered();
        try
        {
            original.call(screen, keepResourcePacks, stopSound);
        }
        finally
        {
            ClientClosing.left();
        }
    }

    @Inject(method = "doWorldLoad", at = @At("HEAD"), cancellable = true)
    private void nullspace$holdWhileClosing(LevelStorageAccess access, PackRepository packs, WorldStem stem, Optional<GameRules> rules, boolean newWorld, CallbackInfo info)
    {
        if (!ClientClosing.inProgress())
            return;
        ClientClosing.hold(() -> ((Minecraft) (Object) this).doWorldLoad(access, packs, stem, rules, newWorld));
        info.cancel();
    }

    @Inject(method = "runTick", at = @At("HEAD"))
    private void nullspace$loadOnceClosed(boolean advanceGameTime, CallbackInfo info)
    {
        var load = ClientClosing.takeHeld();
        if (load != null)
            load.run();
    }
}
