package com.nullandkale.nullspace.gameplay.rocks;

import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** What rocks hold by zone ({@link RockYield}): TNT's whole supply in a nebula, metals in fields and clusters, coal on rogue planets; size sets yield and hits. */
class RockYieldTest
{
    @Test
    void eachZoneHasItsKindOfRock()
    {
        assertEquals(RockYield.Kind.NEBULA, RockYield.kind(GalaxyPlan.FeatureType.NEBULA));
        assertEquals(RockYield.Kind.ROGUE, RockYield.kind(GalaxyPlan.FeatureType.ROGUE_PLANET));
        assertEquals(RockYield.Kind.METAL, RockYield.kind(GalaxyPlan.FeatureType.ASTEROID_FIELD));
        assertEquals(RockYield.Kind.METAL, RockYield.kind(null), "a star system's clusters");
        for (var type : GalaxyPlan.FeatureType.values())
            assertNotNull(RockYield.kind(type));
    }

    @Test
    void aNebulaGivesGunpowderAndSandInTntsRatio()
    {
        var totals = new HashMap<String, Integer>();
        for (long seed = 0; seed < 4000; seed++)
            RockYield.drops(RockYield.Kind.NEBULA, 10, seed).forEach((id, n) -> totals.merge(id, n, Integer::sum));
        assertEquals(Set.of("minecraft:gunpowder", "minecraft:sand"), totals.keySet(), "everything TNT is made of, from one kind of zone");
        double ratio = totals.get("minecraft:gunpowder") / (double) totals.get("minecraft:sand");
        assertEquals(5 / 4., ratio, .08, "five gunpowder to four sand, as a stack of TNT takes");
    }

    @Test
    void metalsAndRogueRocksHoldOnlyTheirOwnItems()
    {
        var metal = new HashMap<String, Integer>();
        var rogue = new HashMap<String, Integer>();
        for (long seed = 0; seed < 2000; seed++)
        {
            RockYield.drops(RockYield.Kind.METAL, 12, seed).forEach((id, n) -> metal.merge(id, n, Integer::sum));
            RockYield.drops(RockYield.Kind.ROGUE, 12, seed).forEach((id, n) -> rogue.merge(id, n, Integer::sum));
        }
        assertEquals(Set.of("minecraft:raw_iron", "minecraft:raw_copper", "minecraft:raw_gold", "minecraft:gravel"), metal.keySet());
        assertEquals(Set.of("minecraft:coal", "minecraft:lapis_lazuli", "minecraft:redstone", "minecraft:diamond"), rogue.keySet());
        assertTrue(rogue.get("minecraft:coal") > 5 * rogue.get("minecraft:diamond"), "coal, with a diamond now and then");
    }

    @Test
    void biggerRocksHoldMoreTakeMoreHitsAndTheSameRockGivesTheSame()
    {
        assertEquals(1, RockYield.hits(2));
        assertEquals(1, RockYield.hits(7.9));
        assertEquals(2, RockYield.hits(8));
        assertEquals(4, RockYield.hits(25), "the largest field rock takes four shots");
        assertEquals(1, count(RockYield.drops(RockYield.Kind.METAL, 2, 7)));
        assertEquals(5, count(RockYield.drops(RockYield.Kind.METAL, 25, 7)));
        assertEquals(RockYield.drops(RockYield.Kind.NEBULA, 14, 99), RockYield.drops(RockYield.Kind.NEBULA, 14, 99), "a rock's yield is set by its seed");
    }

    private static int count(Map<String, Integer> drops)
    {
        return drops.values().stream().mapToInt(Integer::intValue).sum();
    }
}
