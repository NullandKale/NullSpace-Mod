package com.nullandkale.nullspace.model.flight;

/**
 * Shared timing for the FTL envelope, one schedule for the jump and the arrival, seen as a warp bubble opening and closing (the live session of November 27).
 * Time is in seconds from the jump, when the bubble opens with the jolt and the flash: the stars start to move then and gather speed over {@link #RAMP_IN}.
 * At arrival the bubble closes with the jolt and the flash, and the stars slow to a stop over {@link #FADE_OUT} in the sky the ship arrives in. The visual
 * never changes journey progress or fuel.
 */
public final class TravelVisuals
{
    public static double smooth(double value)
    {
        double t = Math.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** Seconds the stars take to gather full speed once the bubble opens, and to slow to a stop once it closes at arrival. */
    public static final double RAMP_IN = 2.5, FADE_OUT = 2.5;

    /**
     * How fast the stars stream {@code elapsed} seconds after the jump, for a journey that arrives (the bubble closes) {@code duration} seconds after it: 0 still,
     * 1 full speed.
     */
    public static double streaks(double elapsed, double duration)
    {
        if (!Double.isFinite(elapsed) || !Double.isFinite(duration) || duration <= 0 || elapsed <= 0)
            return 0;
        return smooth(elapsed / RAMP_IN) * smooth((duration + FADE_OUT - elapsed) / FADE_OUT);
    }

    /**
     * How far the ship has gone in FTL {@code elapsed} seconds after the jump, in seconds at full speed: {@link #streaks} added up over time, so the stars it flies
     * past gather speed after the jump and slow after arrival. The same for everyone aboard, from the journey's own clock.
     */
    public static double travel(double elapsed, double duration)
    {
        if (!Double.isFinite(elapsed) || !Double.isFinite(duration) || duration <= 0 || elapsed <= 0)
            return 0;
        // Stopped: the ship goes no further.
        elapsed = Math.min(elapsed, duration + FADE_OUT);
        double gone = RAMP_IN * eased(Math.min(1, elapsed / RAMP_IN)) + Math.max(0, elapsed - RAMP_IN);
        // The slowing after arrival, taken off what full speed would have gone.
        if (elapsed > duration)
            gone -= (elapsed - duration) - FADE_OUT * (eased(1) - eased((duration + FADE_OUT - elapsed) / FADE_OUT));
        return Math.max(0, gone);
    }

    /** The area under a smoothstep from 0 to {@code u}. */
    private static double eased(double u)
    {
        return u * u * u - u * u * u * u / 2;
    }

    private TravelVisuals()
    {
    }
}
