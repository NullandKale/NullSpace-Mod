package com.nullandkale.nullspace.gameplay.claims;

import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRule;

/**
 * The numbers of crews, power and claims (docs/design/crews-and-claims.md), and whether they are on. A player's power runs from 0 to {@link #MAX}: it
 * fills by {@link #ONLINE_PER_HOUR} an hour online, falls evenly to nothing over {@link #OFFLINE_HOURS} offline, and loses {@link #DEATH} at a death. A
 * claim's charge falls over {@link #CHARGE_FALL_HOURS} with no member of its crew in it and fills in {@link #CHARGE_FILL_HOURS} with one there; the claim
 * holds at its crew's power, but no more than its charge of the most its crew could have. Time counts only while the server runs.
 */
public final class ClaimRules
{
    public static final double MAX = 10, ONLINE_PER_HOUR = 5, OFFLINE_HOURS = 48, DEATH = 2.5, CHARGE_FALL_HOURS = 48, CHARGE_FILL_HOURS = 2;

    /** The game rule {@code nullspace:full_power}, in a class of its own so the numbers load without the game (the unit tests). */
    public static final class Rule
    {
        /** A friends' server: every player's power stays full, so crews are shared ownership and nothing ever opens. */
        public static final GameRule<Boolean> FULL_POWER = GameRuleBuilder.forBoolean(false).buildAndRegister(Identifier.parse("nullspace:full_power"));

        private Rule()
        {
        }
    }

    /** Server ticks in an hour. */
    static final double HOUR = 72_000;

    /** Crews and claims are on in multiplayer: a dedicated server, or a single-player world opened to LAN. A world nobody else can join has none of it. */
    public static boolean on(MinecraftServer server)
    {
        return server != null && (server.isDedicatedServer() || server.isPublished());
    }

    public static boolean fullPower(MinecraftServer server)
    {
        return server.getGameRules().get(Rule.FULL_POWER);
    }

    /** A player's power after {@code hours} online. */
    public static double online(double power, double hours)
    {
        return Math.min(MAX, power + ONLINE_PER_HOUR * hours);
    }

    /** A player's power after {@code hours} offline: it falls by a full player's worth over {@link #OFFLINE_HOURS}, half of that in half the time. */
    public static double offline(double power, double hours)
    {
        return Math.max(0, power - MAX / OFFLINE_HOURS * hours);
    }

    /** A player's power after a death. */
    public static double died(double power)
    {
        return Math.max(0, power - DEATH);
    }

    /** A claim's charge (0 to 1) after {@code hours} with a member of its crew there or not. */
    public static double charge(double charge, double hours, boolean tended)
    {
        return tended ? Math.min(1, charge + hours / CHARGE_FILL_HOURS) : Math.max(0, charge - hours / CHARGE_FALL_HOURS);
    }

    /**
     * What a claim holds at: its crew's power, but no more than its charge of the most the crew could have. The charge and an offline crew's power fall
     * at the same rate, so a crew entirely away loses claim power as fast as its own, not twice as fast.
     */
    public static double holds(double crewPower, int members, double charge)
    {
        return Math.min(crewPower, charge * MAX * Math.max(1, members));
    }

    /** Whether a crew of this power may raid a claim that holds at this: more power, not equal. Equal power is a stalemate. */
    public static boolean raids(double attackers, double holds)
    {
        return attackers > holds + 1e-9;
    }

    /** A power as shown: one decimal place, none when whole. */
    public static String shown(double power)
    {
        double rounded = Math.round(power * 10) / 10.0;
        return rounded == Math.rint(rounded) ? String.valueOf((long) rounded) : String.valueOf(rounded);
    }

    private ClaimRules()
    {
    }
}
