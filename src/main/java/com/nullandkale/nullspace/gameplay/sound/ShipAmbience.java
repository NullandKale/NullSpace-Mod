package com.nullandkale.nullspace.gameplay.sound;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.power.PowerBus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * The low, steady hum of a powered hull in space, heard by everyone inside it wherever they stand: the background a crew lives in. A hull that draws no
 * power is silent. Outside a hull, on EVA, there is only silence, and on a world the hum gives way to the world's own sounds. When the fuel aboard
 * will last less than ten minutes at the current draw, the hum drops in pitch and a quiet chime sounds every thirty seconds, in space or on a world
 * (docs/design/ship-fuel-and-power-design.md, the countdown): no message, but hard to miss.
 */
public final class ShipAmbience
{
    /** How loud the hum plays: under every other sound aboard. */
    public static final float VOLUME = .4f;

    /** How loud the low-fuel chime plays: as quiet as the suit-air chime. */
    public static final float FUEL_CHIME_VOLUME = .35f;

    /** Fuel time left, in seconds, below which the hum drops and the chime sounds. */
    public static final long LOW_FUEL_SECONDS = 10 * 60;

    /** The hum's pitch while fuel is low. */
    public static final float LOW_FUEL_PITCH = .85f;

    /**
     * The brightness the hum and the chime play at: their own, unchanged. A loop's brightness is added to its cue's noise filter (0 leaves it), not a
     * multiplier; at 1 the hum's low rumble opened into a hiss heard all over every powered ship (the live session of November 27).
     */
    public static final float BRIGHTNESS = 0;

    public static void initialize()
    {
        ShipSounds.producer(ShipAmbience::loops);
    }

    record Crew(ServerLevel level, CompoundTag hull, List<ServerPlayer> players)
    {}

    /** True when the hull's managed systems have fuel aboard that lasts less than {@link #LOW_FUEL_SECONDS} at the current draw. */
    static boolean lowFuel(ServerLevel level, CompoundTag hull)
    {
        if (!ShipSystems.enabled(hull) || FuelSystem.available(level, hull) <= 0)
            return false;
        long left = FuelSystem.secondsLeft(level, hull);
        return left >= 0 && left < LOW_FUEL_SECONDS;
    }

    static void loops(MinecraftServer server, Consumer<ShipSounds.Loop> out)
    {
        var store = WorldStore.get(server);
        var crews = new LinkedHashMap<String, Crew>();
        for (var p : server.getPlayerList().getPlayers())
        {
            if (p.isSpectator() || !p.isAlive())
                continue;
            var hull = store.at(p.level(), BlockPos.containing(p.getEyePosition()));
            if (hull != null)
                crews.computeIfAbsent(hull.getStringOr("id", ""), id -> new Crew(p.level(), hull, new ArrayList<>())).players().add(p);
        }
        crews.forEach((id, crew) ->
        {
            boolean low = lowFuel(crew.level(), crew.hull());
            if (low)
                out.accept(new ShipSounds.Loop("fuel.low:" + id, "fuel.low", null, crew.level(), null, List.copyOf(crew.players()), FUEL_CHIME_VOLUME, 1, BRIGHTNESS, 1));
            if (crew.level().dimension() != TravelService.SPACE)
                return;
            // A managed hull hums only while its bus has power (its controls are powered); a dead hull is silent.
            if (ShipSystems.enabled(crew.hull()) && ShipSystems.power(crew.level(), crew.hull(), PowerBus.System.CONTROLS) <= 0)
                return;
            out.accept(new ShipSounds.Loop("ship.hum:" + id, "ship.hum", null, crew.level(), null, List.copyOf(crew.players()), VOLUME, low ? LOW_FUEL_PITCH : 1, BRIGHTNESS, 1));
        });
    }

    private ShipAmbience()
    {
    }
}
