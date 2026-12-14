package com.nullandkale.nullspace.gameplay.rocks;

import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;

/**
 * What a rock holds and how hard it is to break (docs/design/planet-farms.md#asteroid-mining). The kind comes from its zone, so each kind of stepping stone has
 * a purpose: a nebula's rocks are TNT's whole supply (gunpowder and sand in its 5 to 4), an asteroid field's and a system's clusters are metals and gravel,
 * a rogue planet's are coal with now and then lapis, redstone or a diamond. Bigger rocks hold more and take more hits. Item ids rather than items, so the
 * rules are tested without the game.
 */
public final class RockYield
{
    public enum Kind
    {
        NEBULA("gunpowder and sand", Map.of("minecraft:gunpowder", 5, "minecraft:sand", 4)), METAL("raw iron, copper and gold, and gravel", Map.of("minecraft:raw_iron", 3, "minecraft:raw_copper", 3, "minecraft:raw_gold", 1, "minecraft:gravel", 3)), ROGUE("coal, and now and then lapis, redstone or a diamond", Map.of("minecraft:coal", 20, "minecraft:lapis_lazuli", 2, "minecraft:redstone", 2, "minecraft:diamond", 1));

        /** What the scanner says these rocks give. */
        public final String gives;
        private final Map<String, Integer> weights;

        Kind(String gives, Map<String, Integer> weights)
        {
            this.gives = gives;
            // A fixed order, so the same rock always gives the same items.
            this.weights = new TreeMap<>(weights);
        }
    }

    /** The kind of rock in a zone: by its feature, or metals for a star system's orbit (and for a feature with no kind of its own). */
    public static Kind kind(GalaxyPlan.FeatureType feature)
    {
        if (feature == null)
            return Kind.METAL;
        return switch (feature)
        {
            case NEBULA -> Kind.NEBULA;
            case ROGUE_PLANET -> Kind.ROGUE;
            default -> Kind.METAL;
        };
    }

    /** The cannon hits a rock of this radius takes to break: one for a small rock, one more for each eight blocks of radius. */
    public static int hits(double radius)
    {
        return 1 + (int) (radius / 8);
    }

    /** What a rock of this kind, radius and seed gives when it breaks: one item, and one more for each six blocks of radius, drawn by weight. */
    public static Map<String, Integer> drops(Kind kind, double radius, long seed)
    {
        int count = 1 + (int) (radius / 6);
        int total = kind.weights.values().stream().mapToInt(Integer::intValue).sum();
        var random = new SplittableRandom(seed);
        var out = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < count; i++)
        {
            int roll = random.nextInt(total);
            for (var entry : kind.weights.entrySet())
            {
                roll -= entry.getValue();
                if (roll < 0)
                {
                    out.merge(entry.getKey(), 1, Integer::sum);
                    break;
                }
            }
        }
        return out;
    }

    private RockYield()
    {
    }
}
