package com.nullandkale.nullspace.model.power;

import java.util.*;

/**
 * Integer, deterministic allocation from one pool: generators plus what the batteries can give this tick. One unit of power consumes one unit of
 * energy per tick. Each machine asks for what its own level allows; nothing at the helm limits or orders it (playtest, December 6: "power should work
 * more like air"). When the pool runs short the order is fixed: air first, then the helm's controls, then doors, and every other kind shares what is
 * left in proportion to what it draws.
 */
public final class PowerBus
{
    public enum System
    {
        CONTROLS, AIR, DOORS, ENGINES, CAMERAS, WEAPONS, DRONES
    }

    /** Served in this order when power runs short, before the rest share. */
    public static final List<System> FIRST = List.of(System.AIR, System.CONTROLS, System.DOORS);

    /**
     * One kind's load: what its machines' levels allow ({@code allowance}, the most it could use) and what they draw now ({@code demand}: idle draws, or
     * levels while in use).
     */
    public record Load(System system, int allowance, int demand)
    {
        public Load
        {
            if (allowance < 0 || demand < 0)
                throw new IllegalArgumentException("Negative power load");
        }

        int wanted()
        {
            return Math.min(allowance, demand);
        }
    }

    /** {@code delivered}: for each kind, the power it may use now, up to its allowance; less than its demand means it is short. */
    public record Result(int energy, int generated, int discharged, int consumed, int charged, int curtailed, Map<System, Integer> delivered)
    {
        /** True when this kind gets less than it draws. */
        public boolean shortOf(System system, int demand)
        {
            return delivered.getOrDefault(system, 0) < demand;
        }
    }

    public static Result tick(int generation, int energy, int storageCapacity, int chargeRate, int dischargeRate, List<Load> loads)
    {
        if (generation < 0 || energy < 0 || storageCapacity < energy || chargeRate < 0 || dischargeRate < 0)
            throw new IllegalArgumentException("Invalid supply");
        var byKind = new EnumMap<System, Load>(System.class);
        for (var load : loads)
            if (byKind.put(load.system, load) != null)
                throw new IllegalArgumentException("Duplicate subsystem");
        int available = Math.addExact(generation, Math.min(energy, dischargeRate)), consumed = 0;
        var grants = new EnumMap<System, Integer>(System.class);
        for (var system : FIRST)
        {
            var load = byKind.remove(system);
            if (load == null)
                continue;
            int grant = Math.min(available, load.allowance), draw = Math.min(grant, load.demand);
            available -= draw;
            consumed += draw;
            grants.put(system, grant);
        }
        // The rest share what is left in proportion to their draw; the remainder goes one unit at a time in enum order, so the split is deterministic.
        int wanted = byKind.values().stream().mapToInt(Load::wanted).sum();
        var draws = new EnumMap<System, Integer>(System.class);
        if (wanted <= available)
            byKind.values().forEach(l -> draws.put(l.system, l.wanted()));
        else
        {
            int given = 0;
            for (var load : byKind.values())
            {
                int share = (int) ((long) available * load.wanted() / wanted);
                draws.put(load.system, share);
                given += share;
            }
            for (var load : byKind.values())
                if (given < available && draws.get(load.system) < load.wanted())
                {
                    draws.merge(load.system, 1, Integer::sum);
                    given++;
                }
        }
        int spare = available - draws.values().stream().mapToInt(Integer::intValue).sum();
        for (var load : byKind.values())
        {
            int draw = draws.get(load.system);
            consumed += draw;
            // A kind that got all it draws may use up to its allowance from what is spare; one held short gets only its share.
            grants.put(load.system, draw < load.wanted() ? draw : Math.min(load.allowance, draw + spare));
        }
        int discharge = Math.max(0, consumed - generation), surplus = Math.max(0, generation - consumed);
        int charge = Math.min(surplus, Math.min(chargeRate, storageCapacity - energy));
        return new Result(energy - discharge + charge, generation, discharge, consumed, charge, surplus - charge, Map.copyOf(grants));
    }

    private PowerBus()
    {
    }
}
