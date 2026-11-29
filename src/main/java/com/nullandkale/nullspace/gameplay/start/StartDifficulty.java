package com.nullandkale.nullspace.gameplay.start;

import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan.Body;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan.Galaxy;

import java.util.Locale;

/**
 * How hard a starting choice is. The start menu shows this and nothing else: no warnings or explanations. It is the planet's difficulty score
 * ({@link GalaxyPlan#score}: its type's points plus its hops from Sol), the same number that sets ore richness and region danger, shown as Easy
 * (0), Normal (1), Hard (2) or Very hard (3 or more). A crash on a bigger ship is easier, but never below what the planet's air and trees allow.
 */
public final class StartDifficulty
{
    public enum Level
    {
        EASY("Easy", 0x55ff55), NORMAL("Normal", 0xffff55), HARD("Hard", 0xffaa00), VERY_HARD("Very hard", 0xff5555);

        public final String label;
        public final int color;

        Level(String label, int color)
        {
            this.label = label;
            this.color = color;
        }
    }

    /** The level a difficulty score shows as. */
    public static Level level(int score)
    {
        return Level.values()[Math.clamp(score, 0, Level.values().length - 1)];
    }

    /** The difficulty score of a planet choice before distance: its type's points, Terra 0. */
    public static int points(String choice)
    {
        return choice.equals("terra") ? 0 : GalaxyPlan.typePoints(GalaxyPlan.BodyType.valueOf(choice.toUpperCase(Locale.ROOT)));
    }

    /** The base difficulty of a planet choice, before distance. */
    public static Level planet(String choice)
    {
        return level(points(choice));
    }

    /** The size class of a ship by its decks: 0 small, 1 medium, 2 large. Bigger ships have more to salvage. */
    public static int shipClass(int decks)
    {
        return decks >= 3 ? 2 : decks == 2 ? 1 : 0;
    }

    /**
     * The difficulty of a choice. {@code galaxy} is the chart the world will have, or null when it is not known (a blank seed), in which case a
     * specific planet is judged by its type alone.
     */
    public static Level describe(String choice, boolean crash, Galaxy galaxy)
    {
        return describe(choice, crash, galaxy, 0);
    }

    /**
     * As above for a ship of the given {@link #shipClass}. A crash on a bigger ship is a step easier per size class: it has more furnishings and
     * more machines to salvage and move, so it can be flying again sooner. It is never easier than the planet allows: without air it stays at
     * least Hard, and without trees at least Normal. A random planet is Hard: a crash may come down on any planet in any star system.
     */
    public static Level describe(String choice, boolean crash, Galaxy galaxy, int shipClass)
    {
        return describe(choice, crash, false, galaxy, shipClass);
    }

    /** As above, and a derelict start (the ship in orbit, still flying, but stripped, with no food or tools) is a step harder than the orbit start. */
    public static Level describe(String choice, boolean crash, boolean derelict, Galaxy galaxy, int shipClass)
    {
        var level = planetLevel(choice, crash, galaxy, shipClass);
        if (derelict && !crash)
            level = Level.values()[Math.min(Level.VERY_HARD.ordinal(), level.ordinal() + 1)];
        return level;
    }

    private static Level planetLevel(String choice, boolean crash, Galaxy galaxy, int shipClass)
    {
        if (choice.equals("random"))
            return Level.HARD;
        int score = points(choice);
        if (galaxy != null)
        {
            Body body = StartPlanets.find(galaxy, choice).orElse(null);
            if (body != null)
                score += StartPlanets.jumpsFromSol(galaxy, body);
        }
        var level = level(score);
        if (crash && shipClass > 0)
        {
            var floor = !StartPlanets.breathable(choice) ? Level.HARD : !StartPlanets.trees(choice) ? Level.NORMAL : Level.EASY;
            level = Level.values()[Math.max(floor.ordinal(), level.ordinal() - shipClass)];
        }
        return level;
    }

    private StartDifficulty()
    {
    }
}
