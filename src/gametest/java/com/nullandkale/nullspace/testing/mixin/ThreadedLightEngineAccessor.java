package com.nullandkale.nullspace.testing.mixin;

import java.util.concurrent.atomic.AtomicBoolean;

import net.minecraft.server.level.ThreadedLevelLightEngine;

import com.mojang.datafixers.util.Pair;
import it.unimi.dsi.fastutil.objects.ObjectList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The light engine's queued tasks and its scheduled flag, so a test can tell when a light change has been worked through (see {@code TestWaits.lit}). */
@Mixin(ThreadedLevelLightEngine.class)
public interface ThreadedLightEngineAccessor
{
    @Accessor("lightTasks")
    ObjectList<Pair<?, Runnable>> nullspace$lightTasks();

    @Accessor("scheduled")
    AtomicBoolean nullspace$scheduled();
}
