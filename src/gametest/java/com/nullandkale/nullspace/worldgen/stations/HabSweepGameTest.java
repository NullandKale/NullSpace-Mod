package com.nullandkale.nullspace.worldgen.stations;

import com.nullandkale.nullspace.gameplay.habs.HabControllerGameTest;
import com.nullandkale.nullspace.gameplay.habs.HabSystemsGameTest;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.BiConsumer;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * Every rule about built habs, in one sweep: each hab any rule looks at is planned and built once, one a tick, and every rule that looks at it checks it
 * then; then the rules check what they found in all of them. Building a hab is the slow part of a hab test, and the rules look at many of the same habs.
 * As separate tests they built the habs they shared again (December 2026: about a quarter of the builds were repeats), and a cache big enough to keep
 * them held hundreds of thousands of blocks a hab beside every other test of the run.
 * <p>
 * The rules stay with the systems they are about: {@link HabSystemsGameTest#sweep}, {@link HabFurnishingsGameTest#sweep} and
 * {@link HabControllerGameTest#sweep}.
 */
public final class HabSweepGameTest
{
    /**
     * One rule of the sweep: the habs it looks at, what it checks in each built hab (given with the brief it was built from), and what it checks of them
     * all once every hab is built.
     */
    public record Check(List<StationSpec> habs, BiConsumer<StationSpec, HabStructure.Build> each, Runnable end)
    {}

    @GameTest(maxTicks = 600)
    public void everyRuleAboutBuiltHabsHoldsInEachHabItLooksAt(GameTestHelper ctx)
    {
        var checks = new ArrayList<Check>();
        checks.addAll(HabSystemsGameTest.sweep(ctx));
        checks.addAll(HabFurnishingsGameTest.sweep(ctx));
        checks.add(HabControllerGameTest.sweep(ctx));
        var habs = new LinkedHashMap<StationSpec, List<Check>>();
        for (var check : checks)
            for (var spec : check.habs())
                habs.computeIfAbsent(spec, k -> new ArrayList<>()).add(check);
        var left = new ArrayDeque<>(habs.entrySet());
        boolean[] done = {false};
        // A fixture stepped by hand: one hab each tick, checked by every rule that looks at it and then let go.
        TestWaits.eachTick(ctx, () ->
        {
            if (done[0])
                return;
            var next = left.poll();
            if (next == null)
            {
                done[0] = true;
                checks.forEach(check -> check.end().run());
                ctx.succeed();
                return;
            }
            var build = HabStructure.build(HabPlanner.generate(next.getKey()));
            for (var check : next.getValue())
                check.each().accept(next.getKey(), build);
        });
    }
}
