package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.sound.ShipSounds;
import com.nullandkale.nullspace.model.air.SpatialAir;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * The sounds of air. For ships with someone aboard, from the air system's last step: a hiss where air escapes or enters through a breach (a whistle when it
 * rushes) and a soft vent at each Air Supply while its room fills. For each player: a quiet chime every few seconds while they breathe from their suit inside a
 * hull, and the low-air alarm, which beeps faster as their air runs out, only once they are close to suffocating, wherever they are. Both are the suit's own
 * and need no power from the ship.
 */
public final class AirSounds
{
    /** Air per tick through a breached face that is heard as a hiss, and that rushes into a whistle. */
    public static final int HISS = 1, WHISTLE = 60;
    /** A room's air, in percent, below which the air in it is not heard: sound needs air to carry, and a room that has emptied has nothing left to rush out. */
    public static final int AUDIBLE_AIR = 10;
    /**
     * A player's oxygen meter, as they see it, below which the low-air alarm sounds: a couple of seconds before they run out. A suited player on the ship's
     * air line rests far above it (the tether floor, 90) and hears the suit chime, not the alarm.
     */
    public static final int DYING = 20;

    public static void initialize()
    {
        ShipSounds.producer(AirSounds::loops);
    }

    private record Aboard(ServerLevel level, CompoundTag ship, List<ServerPlayer> players)
    {}

    static void loops(MinecraftServer server, Consumer<ShipSounds.Loop> out)
    {
        var store = WorldStore.get(server);
        var ships = new LinkedHashMap<String, Aboard>();
        for (var p : server.getPlayerList().getPlayers())
        {
            if (p.isSpectator() || !p.isAlive())
                continue;
            var ship = store.at(p.level(), BlockPos.containing(p.getEyePosition()));
            if (ship == null || !ShipSystems.enabled(ship))
                continue;
            ships.computeIfAbsent(ship.getStringOr("id", ""), id -> new Aboard(p.level(), ship, new ArrayList<>())).players().add(p);
        }
        for (var entry : ships.entrySet())
        {
            var aboard = entry.getValue();
            var r = ShipSystems.runtime(aboard.level(), aboard.ship());
            var grid = ShipSystems.grid(aboard.ship());
            var base = WorldStore.pos(aboard.ship(), "base");
            // The worst leak from a room that still has air to lose. A room that has emptied is silent: sound needs air, and what an Air Supply trickles into
            // it slips straight out with no rush to hear.
            SpatialAir.Flow breach = null;
            for (var flow : r.flows)
                if (flow.exterior() && flow.amount() >= HISS && (breach == null || flow.amount() > breach.amount()) && ShipAir.roomPercent(r, flow.cell()) >= AUDIBLE_AIR)
                    breach = flow;
            if (breach != null)
            {
                // At the hole itself, just inside the face the air passes through, whichever way it goes.
                var side = AirView.leakSide(r, grid, breach);
                var cell = base.offset(grid.x(breach.cell()), grid.y(breach.cell()), grid.z(breach.cell()));
                var at = Vec3.atCenterOf(cell).add(side == null ? Vec3.ZERO : new Vec3(side.getStepX() * .45, side.getStepY() * .45, side.getStepZ() * .45));
                // Heard in the leaking room and through one door from it, not all over the ship.
                var near = aboard.players().stream().filter(p -> RoomAcoustics.cost(aboard.level(), aboard.ship(), cell, BlockPos.containing(p.getEyePosition()), false) <= RoomAcoustics.DOOR).toList();
                if (!near.isEmpty())
                    out.accept(new ShipSounds.Loop("air.breach:" + entry.getKey(), breachCue(breach.amount()), null, aboard.level(), at, near, breachVolume(breach.amount()), 1, breachBrightness(breach.amount()), 1));
            }
            // An Air Supply is heard only while it pushes air into a room that is not full: never when it is off, unpowered or filling a canister. It
            // is louder the more it puts out (its level), and a room that is nearly full fills gently.
            int index = 0;
            for (var outlet : r.outlets)
            {
                int cell = ShipSystems.local(aboard.ship(), outlet);
                int output = r.outletOutput.getOrDefault(outlet, 0);
                int percent = ShipAir.roomPercent(r, cell);
                // Nor in a room with almost no air: there is nothing to carry the sound, and a supply losing its air through a leak as fast as it fills is not heard filling.
                if (output <= 0 || percent >= ShipAir.FULL_ENOUGH || percent < AUDIBLE_AIR)
                    continue;
                out.accept(new ShipSounds.Loop("air.refill:" + entry.getKey() + ":" + index++, "air.refill", null, aboard.level(), Vec3.atCenterOf(outlet), null, refillVolume(percent) * outputLoudness(output), 1, refillBrightness(percent), 1));
                if (index >= 3)
                    break;
            }
        }
        // The suit's own sounds, for each player whose air life support manages: the alarm close to suffocating anywhere, the chime on suit air in a hull.
        for (var p : server.getPlayerList().getPlayers())
        {
            if (p.isSpectator() || p.isCreative() || !p.isAlive())
                continue;
            ServerLevel level = p.level();
            var meter = com.nullandkale.nullspace.gameplay.crew.LifeSupport.oxygen(p);
            if (meter.isEmpty())
                continue;
            if (meter.getAsInt() < DYING)
                out.accept(new ShipSounds.Loop("alarm.lowair:" + p.getUUID(), "alarm.lowair", null, level, null, List.of(p), ALARM_VOLUME, 1, 0, alarmRate(meter.getAsInt())));
            else if (com.nullandkale.nullspace.gameplay.crew.LifeSupport.onSuitAir(p) && store.at(level, BlockPos.containing(p.getEyePosition())) != null)
                out.accept(new ShipSounds.Loop("air.suit:" + p.getUUID(), "air.suit", null, level, null, List.of(p), SUIT_VOLUME, 1, 0, 1));
        }
    }

    /** How loud the suit's sounds are: the low-air alarm, and the chime on suit air, which is meant to be heard without being noticed. */
    public static final float ALARM_VOLUME = .6f, SUIT_VOLUME = .22f;

    /** How loud an Air Supply is for its output: a quarter at the lowest level, full at the normal level, a little louder overclocked. */
    public static float outputLoudness(int output)
    {
        return (float) Math.clamp(output / (double) SpatialAir.FULL_OUTPUT, .25, 1.25);
    }

    /** The sound of a breach through which {@code amount} air flows per tick: a hiss, a whistle when it rushes. */
    public static String breachCue(int amount)
    {
        return amount >= WHISTLE ? "air.leak" : "air.hiss";
    }

    public static float breachVolume(int amount)
    {
        return Math.min(1, .3f + amount / 200f);
    }

    /**
     * A stronger breach is louder and deeper, never higher: a brighter hiss only grates (the live session of November 27). Down to a quarter darker at a
     * full rush. Like every brightness the game sets, this only ever darkens the cue.
     */
    public static float breachBrightness(int amount)
    {
        return -Math.min(.25f, Math.max(0, amount) / 600f);
    }

    /** A room filling is heard plainly, and once it is over 80% softer and darker. */
    public static float refillVolume(int percent)
    {
        return percent >= 80 ? .45f : .8f;
    }

    public static float refillBrightness(int percent)
    {
        return percent >= 80 ? -.2f : 0;
    }

    /** The low-air alarm's pace for a player's oxygen: the cue's own (about one and a half beeps a second) at the threshold, twice that with no air. */
    public static float alarmRate(int oxygen)
    {
        return 1 + (DYING - Math.clamp(oxygen, 0, DYING)) / (float) DYING;
    }

    private AirSounds()
    {
    }
}
