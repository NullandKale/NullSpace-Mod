package com.nullandkale.nullspace.model.power;

/**
 * What one machine draws (docs/design/ship-fuel-and-power-design.md, the machine power model). Every machine has a level of 0 to 8, set on its own
 * screen; the helm's level for its kind is the most it may use. Switched on, it draws a small fixed amount while idle and its level while in use;
 * what "in use" means depends on the block (the helm while the ship flies, an Air Supply while it fills a room or a canister, an engine while it
 * thrusts, a camera or scanner while someone looks through it, doors while they move). Air Supplies and engines can be overclocked: above their
 * normal level more power still gives more output, at half the rate. The idle numbers are placeholders to tune in playtests.
 */
public final class MachinePower
{
    /** The highest level a machine or the helm can be set to. */
    public static final int MAX_LEVEL = 8;

    /** Power units a suited player breathing from the tether in space adds to the ship's air. */
    public static final int TETHER_DRAW = 2;

    /** The kinds of machine, in the order of {@link PowerBus.System}. */
    public enum Kind
    {
        CONTROLS(1, 2, false), AIR(1, 4, true), DOORS(0, 1, false), ENGINES(1, 4, true), CAMERAS(0, 2, false), WEAPONS(0, 2, false);

        /** What it draws switched on but idle. */
        public final int idle;
        /** Its normal level: what it draws in use, and its default level. */
        public final int normal;
        /** True for the kinds that can run above their normal level. */
        public final boolean overclock;

        Kind(int idle, int normal, boolean overclock)
        {
            this.idle = idle;
            this.normal = normal;
            this.overclock = overclock;
        }

        public PowerBus.System system()
        {
            return PowerBus.System.values()[ordinal()];
        }

        /** The most one machine of this kind can use. */
        public int most()
        {
            return overclock ? MAX_LEVEL : normal;
        }
    }

    /** The level a machine runs at: its own level, never above the helm's for its kind, nor above its kind's most. */
    public static int effective(Kind kind, int level, int ceiling)
    {
        return Math.clamp(Math.min(level, ceiling), 0, kind.most());
    }

    /** What a machine draws now: nothing at level 0, its level in use, and its kind's idle draw (never more than its level) otherwise. */
    public static int draw(Kind kind, int level, int ceiling, boolean inUse)
    {
        int at = effective(kind, level, ceiling);
        if (at == 0)
            return 0;
        return inUse ? at : Math.min(kind.idle, at);
    }

    /**
     * What a machine does with the power it gets, in units of its normal output per {@code normal} power: linear up to its normal level, then half as
     * steep, so twice the normal power gives 150% (the Air Supply's curve, {@code SpatialAir.output}).
     */
    public static double output(int power, int normal)
    {
        int p = Math.clamp(power, 0, MAX_LEVEL);
        return p <= normal ? p : normal + (p - normal) / 2.0;
    }

    private MachinePower()
    {
    }
}
