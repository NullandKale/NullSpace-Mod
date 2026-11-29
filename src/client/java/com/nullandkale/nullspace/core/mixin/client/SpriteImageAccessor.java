package com.nullandkale.nullspace.core.mixin.client;

import net.minecraft.client.renderer.texture.SpriteContents;

import com.mojang.blaze3d.platform.NativeImage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A block texture's pixels, for the colour the ground past the loaded terrain is drawn in ({@code GroundPalette}). */
@Mixin(SpriteContents.class)
public interface SpriteImageAccessor
{
    @Accessor("originalImage")
    NativeImage nullspace$image();
}
