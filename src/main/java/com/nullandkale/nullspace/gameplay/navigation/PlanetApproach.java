package com.nullandkale.nullspace.gameplay.navigation;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.operations.RecordKind;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.gameplay.docking.DockingThrusters;
import com.nullandkale.nullspace.gameplay.pads.PadRegistry;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.start.CrashDamage;
import com.nullandkale.nullspace.gameplay.station.StationSpace;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.docking.DockingMotion;
import com.nullandkale.nullspace.model.flight.FlightDynamics;
import com.nullandkale.nullspace.model.flight.Glide;
import com.nullandkale.nullspace.model.flight.ShipHeading;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.model.space.ScenePose;
import com.nullandkale.nullspace.model.space.SpaceDefinition;
import com.nullandkale.nullspace.model.space.SpaceDefinitionCodec;

import java.nio.charset.StandardCharsets;
import java.util.*;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/**
 * Landing flies first. Like docking, the ship turns its bow to the planet and flies close, accelerating and braking, while the planet grows in the
 * windows; only then does the landing transfer move the hull to the pad. The approach burns fuel each moving tick, as automatic docking does.
 * <p>
 * With no fuel to brake there is an emergency landing: the ship falls the same way without braking and crash-lands on the pad, and the crash breaks
 * machines and tears the hull as a crash start does ({@link CrashDamage}, which always leaves the bridge breathing). A ship whose fuel runs out on
 * the way falls the rest of the way. The approach is saved on the ship, so a restart resumes it.
 */
public final class PlanetApproach
{
    /** Its place in the server's life (docs/design/lifecycle.md). */
    private static final ServerSystem<Boolean> SYSTEM = ServerSystem.lifecycle("planet-approach");

    static final String KEY = "planetApproach", CRASH = "crashLanding";
    /** A falling ship's acceleration, the flight's top speed and a falling ship's top speed, in blocks per tick; the turn's top rate in degrees per tick. */
    // The turn was halved after the playtest of December 6 ("ship reorientation speed is too high"): 40 degrees a second, not 80.
    static final double ACCELERATION = .6, TOP_SPEED = 36, FALL_SPEED = 44, TURN = 2;
    /** Ticks the turn to the planet and the flight in each ease up and down over (see {@link Glide}). */
    static final double TURN_RAMP = 15, FLY_RAMP = 50;
    /** Fuel each moving tick, before engine upgrades (as {@link FuelSystem#travelCost}). */
    static final int FUEL_PER_TICK = 3;
    /** Ticks assumed for an approach whose distance is not known yet (from another region or the surface). */
    static final int TYPICAL_TICKS = 180;

    /**
     * Ticks a ship holds still at the end of its approach before it lands: only in the dev client (the property is set by its run configuration, 30 seconds
     * unless changed), so the planet can be looked at up close. Zero everywhere else, tests and releases included.
     */
    static final int DEV_HOLD_TICKS = Math.max(0, Integer.getInteger("nullspace.dev.landingHoldSeconds", 0)) * 20;

    public static boolean active(CompoundTag ship)
    {
        return ship.contains(KEY);
    }

    public static boolean emergency(CompoundTag ship)
    {
        return ship.getCompoundOrEmpty(KEY).getBooleanOr("emergency", false);
    }

    /** Whether any ship is approaching a planet, so scene frames go out at the flight rate. */
    public static boolean moving(MinecraftServer server)
    {
        return WorldStore.get(server).ships().stream().anyMatch(t -> ((CompoundTag) t).contains(KEY));
    }

    /** The planet of the ship's region as the scene draws it, or null where there is none to fly to (a nebula, a corridor). */
    static SpaceDefinition.Body planet(MinecraftServer server, CompoundTag ship)
    {
        var definition = SpaceDefinitionCodec.decode(SceneCatalog.forShip(server, ship));
        // A generated orbit names its planet by the region; the home scene (Terra) by a stable id made from the planet's name (SceneCatalog).
        String address = LocalSpaces.address(ship), id = "nullspace:" + address;
        String home = UUID.nameUUIDFromBytes(("nullspace:" + LocalSpaces.get(server, address).name()).getBytes(StandardCharsets.UTF_8)).toString();
        return definition.bodies().stream().filter(b -> b.id().equals(id) || b.id().equals(home)).findFirst().orElse(null);
    }

    static Vec3 at(MinecraftServer server, CompoundTag ship, SpaceDefinition.Body body)
    {
        var definition = SpaceDefinitionCodec.decode(SceneCatalog.forShip(server, ship));
        return body.at(server.overworld().getGameTime() / 20. - definition.epoch());
    }

    static Vec3 center(CompoundTag ship)
    {
        return SceneService.pose(ship).toUniverse(new Vec3(ship.getIntOr("width", 32) / 2., ship.getIntOr("height", 32) / 2., ship.getIntOr("depth", 32) / 2.));
    }

    /** How high above the surface the approach ends: close enough that the planet fills the view. */
    static double standOff(SpaceDefinition.Body body)
    {
        return Math.max(120, body.radius() * .08);
    }

    /** The distance the ship still has to fly, or 0 when it is there or there is no planet. */
    public static double distance(MinecraftServer server, CompoundTag ship)
    {
        var body = planet(server, ship);
        if (body == null)
            return 0;
        var c = at(server, ship, body);
        double surface = body.radius() * (1 + body.roughness());
        return Math.max(0, center(ship).distanceTo(c) - surface - standOff(body));
    }

    /** Ticks of thrust to cover a distance: easing up to speed, cruising and easing down (the turn first is short beside it). */
    static int ticks(double distance)
    {
        return (int) Math.ceil(new Glide(Math.max(0, distance), TOP_SPEED, FLY_RAMP).ticks());
    }

    /** Fuel the approach to a pad will burn: exact when the ship is already over the planet, typical otherwise. */
    public static int fuel(ServerLevel level, CompoundTag ship, ShipDestination target)
    {
        if (target == null || target.kind() != ShipDestination.Kind.PAD)
            return 0;
        boolean over = level.dimension().equals(TravelService.SPACE) && LocalSpaces.address(ship).equals(target.region());
        return (over ? ticks(distance(level.getServer(), ship)) : TYPICAL_TICKS) * FuelSystem.travelCost(level, ship, FUEL_PER_TICK);
    }

    /** Starts flying to a pad on the planet below. Landing starts at once when there is no planet body to fly to or the ship is already close. */
    public static String begin(ServerPlayer player, CompoundTag ship, ShipDestination pad, boolean emergency)
    {
        var server = player.level().getServer();
        if (!player.level().dimension().equals(TravelService.SPACE))
            throw new IllegalArgumentException("Launch to space before landing");
        if (JourneyService.cruising(ship))
            throw new IllegalArgumentException("Finish the FTL journey before landing");
        if (ship.contains("dock"))
            throw new IllegalArgumentException("Undock before landing");
        if (pad == null || pad.kind() != ShipDestination.Kind.PAD || !pad.region().equals(LocalSpaces.address(ship)))
            throw new IllegalArgumentException("Choose a landing pad on this planet");
        if (active(ship))
            throw new IllegalArgumentException("Already approaching " + LocalSpaces.get(server, LocalSpaces.address(ship)).name());
        if (!emergency && NavigationService.propulsion(player.level(), ship) == 0)
            throw new IllegalArgumentException("Load fuel and power controls and an engine");
        var approach = new CompoundTag();
        approach.putString("actor", player.getUUID().toString());
        approach.putString("pad", pad.reference());
        approach.putString("padName", pad.name());
        approach.putBoolean("emergency", emergency);
        approach.putDouble("speed", 0);
        ship.put(KEY, approach);
        APPROACH.begin(server, ship);
        Piloting.stop(ship);
        NavigationService.closeShip(server, ship.getStringOr("id", ""));
        WorldStore.get(server).requestSave();
        String planet = LocalSpaces.get(server, LocalSpaces.address(ship)).name();
        tell(server, ship, emergency ? "Emergency landing: no fuel to brake. Brace for a crash landing on " + pad.name() + "." : "Approaching " + planet + " to land at " + pad.name() + ".");
        return emergency ? "Emergency landing started" : "Approaching " + planet;
    }

    /** Stops an approach that can still stop (an emergency landing cannot: there is nothing to brake with). */
    public static boolean cancel(MinecraftServer server, CompoundTag ship)
    {
        if (!active(ship) || emergency(ship))
            return false;
        ship.remove(KEY);
        DockingThrusters.stop(server, ship);
        WorldStore.get(server).requestSave();
        tell(server, ship, "Approach stopped; holding position.");
        return true;
    }

    /**
     * A ship flying down to a planet's stand-off (docs/design/operations.md), from Engage until it hands over to the landing transfer: done then, with the
     * landing a transfer operation of its own; failed if the approach stopped first (the pilot left, it was disengaged, the landing was refused). Its subject
     * is the ship's id.
     */
    public static final RecordKind APPROACH = new RecordKind("planet-approach", ServerContext.Phase.NAVIGATION, 1)
    {
        @Override
        protected boolean active(CompoundTag ship)
        {
            return ship.contains(KEY);
        }

        @Override
        protected void work(MinecraftServer server, Operation operation, CompoundTag ship)
        {
            PlanetApproach.step(server, ship);
        }

        @Override
        protected void blocked(MinecraftServer server, CompoundTag ship, RuntimeException error)
        {
            NullSpace.LOGGER.error("Planet approach failed for {}", ship.getStringOr("id", ""), error);
            ship.remove(KEY);
            ship.remove(CRASH);
            tell(server, ship, "Approach stopped after an unexpected error; see the server log.");
        }

        @Override
        protected String failure(MinecraftServer server, CompoundTag ship)
        {
            return TravelService.transferOf(server, ship.getStringOr("id", "")).isPresent() ? null : "the approach stopped before landing";
        }

        @Override
        protected String doing(CompoundTag ship)
        {
            return ship.contains(KEY) ? "approaching" : "landing";
        }
    };

    public static void initialize()
    {
        Operations.register(APPROACH);
        // A crash landing is applied once its hull is on the pad: watched each tick, as the landing transfer finishes on its own.
        SYSTEM.ticking(ServerContext.Phase.NAVIGATION, server ->
        {
            for (var entry : List.copyOf(WorldStore.get(server).ships()))
            {
                var ship = (CompoundTag) entry;
                if (!ship.getBooleanOr(CRASH, false))
                    continue;
                try
                {
                    afterCrash(server, ship);
                }
                catch (RuntimeException error)
                {
                    NullSpace.LOGGER.error("Crash landing failed for {}", ship.getStringOr("id", ""), error);
                    ship.remove(CRASH);
                }
            }
        });
    }

    private static void step(MinecraftServer server, CompoundTag ship)
    {
        var approach = ship.getCompoundOrEmpty(KEY);
        var level = server.getLevel(TravelService.SPACE);
        if (level == null || !ship.getStringOr("dimension", "").equals(TravelService.SPACE.identifier().toString()) || TransferLocks.busy(server, ship))
            return;
        var actor = server.getPlayerList().getPlayer(UUID.fromString(approach.getStringOr("actor", "")));
        boolean emergency = approach.getBooleanOr("emergency", false);
        if (actor == null || SceneService.observer(actor) != ship)
        {
            if (!emergency)
            {
                ship.remove(KEY);
                DockingThrusters.stop(server, ship);
                tell(server, ship, "Approach stopped: the pilot left the ship. Engage again aboard.");
                return;
            }
            // A falling ship keeps falling; it lands for whoever is aboard when it gets there.
        }
        var body = planet(server, ship);
        if (body == null)
        {
            land(server, ship, actor);
            return;
        }
        // The dev client's hold at the end of the approach: still, burning nothing, then the landing.
        if (approach.contains("devHold"))
        {
            int left = approach.getIntOr("devHold", 0) - 1;
            approach.putInt("devHold", left);
            if (left <= 0)
                land(server, ship, actor);
            return;
        }
        if (!emergency && !FuelSystem.spend(level, ship, FuelSystem.travelCost(level, ship, FUEL_PER_TICK)))
        {
            approach.putBoolean("emergency", true);
            emergency = true;
            tell(server, ship, "Out of fuel on the approach: the ship is falling. Brace for a crash landing.");
        }
        var old = SceneService.pose(ship);
        var planet = at(server, ship, body);
        var center = center(ship);
        var toPlanet = planet.subtract(center).normalize();
        var half = new Vec3(ship.getIntOr("width", 32) / 2., ship.getIntOr("height", 32) / 2., ship.getIntOr("depth", 32) / 2.);
        var bowLocal = DockingMotion.normal(ShipHeading.forward(level, ship));
        var bow = FlightDynamics.rotate(old.orientation(), bowLocal);
        var goal = new Quaterniond().rotationTo(new Vector3d(bow.x, bow.y, bow.z), new Vector3d(toPlanet.x, toPlanet.y, toPlanet.z)).mul(old.orientation());
        double surface = body.radius() * (1 + body.roughness()) + standOff(body);
        // A ship already inside another's clearance may still leave it, as a docking overlap may shrink: only obstacles it is outside of can block.
        var obstacles = others(server, ship).stream().filter(o -> center.distanceTo(o.center()) > o.radius() + 29).toList();
        if (emergency)
        {
            // Falling: no glide, the ship gathers speed toward the planet until it hits.
            var turned = DockingMotion.step(old, new ScenePose(old.position(), goal), 0, Math.toRadians(TURN)).orientation();
            double remaining = Math.max(0, center.distanceTo(planet) - surface);
            double speed = Math.min(approach.getDoubleOr("speed", 0) + ACCELERATION, FALL_SPEED);
            double move = Math.min(speed, remaining);
            var nextCenter = center.add(toPlanet.scale(move));
            if (move > 0 && !DockingMotion.clear(center, nextCenter, obstacles, 29))
            {
                speed = 0;
                nextCenter = center;
            }
            approach.putDouble("speed", speed);
            SceneService.setPose(ship, new ScenePose(nextCenter.subtract(FlightDynamics.rotate(turned, half)), turned));
            if (remaining - move <= .5)
                land(server, ship, actor);
            return;
        }
        int tick = approach.getIntOr("glideTick", 0) + 1;
        if (!approach.getBooleanOr("flying", false))
        {
            // First turn the bow to the planet, about the hull's centre, easing into the turn and out of it, so the windows look where the ship will go.
            if (!approach.contains("turnFrom"))
            {
                approach.put("turnFrom", turnTag(old.orientation()));
                approach.putDouble("turnAngle", 2 * Math.acos(Math.min(1, Math.abs(old.orientation().dot(goal)))));
                tick = 1;
            }
            var turn = new Glide(approach.getDoubleOr("turnAngle", 0), Math.toRadians(TURN), TURN_RAMP);
            var turned = turn(approach.getCompoundOrEmpty("turnFrom")).slerp(goal, turn.fraction(tick));
            var next = new ScenePose(center.subtract(FlightDynamics.rotate(turned, half)), turned);
            SceneService.setPose(ship, next);
            DockingThrusters.fire(server, level, ship, old, next);
            approach.putInt("glideTick", tick);
            if (turn.done(tick))
            {
                approach.putBoolean("flying", true);
                approach.putDouble("flyFromX", center.x);
                approach.putDouble("flyFromY", center.y);
                approach.putDouble("flyFromZ", center.z);
                approach.putDouble("flyLength", Math.max(0, center.distanceTo(planet) - surface));
                approach.putInt("glideTick", 0);
            }
            return;
        }
        // Then fly in, easing up to speed and down to rest at the stand-off, toward where the planet is now.
        var from = new Vec3(approach.getDoubleOr("flyFromX", center.x), approach.getDoubleOr("flyFromY", center.y), approach.getDoubleOr("flyFromZ", center.z));
        var stop = planet.add(from.subtract(planet).normalize().scale(surface));
        var fly = new Glide(approach.getDoubleOr("flyLength", 0), TOP_SPEED, FLY_RAMP);
        var nextCenter = from.add(stop.subtract(from).scale(fly.fraction(tick)));
        if (!DockingMotion.clear(center, nextCenter, obstacles, 29))
        {
            // Another ship is in the way: hold, as docking does, until it moves; the glide waits too.
            nextCenter = center;
            tick--;
        }
        approach.putDouble("speed", nextCenter.distanceTo(center));
        approach.putInt("glideTick", tick);
        var turned = DockingMotion.step(old, new ScenePose(old.position(), goal), 0, Math.toRadians(1)).orientation();
        var next = new ScenePose(nextCenter.subtract(FlightDynamics.rotate(turned, half)), turned);
        SceneService.setPose(ship, next);
        DockingThrusters.fire(server, level, ship, old, next);
        if (fly.done(tick))
        {
            if (DEV_HOLD_TICKS > 0)
            {
                approach.putInt("devHold", DEV_HOLD_TICKS);
                DockingThrusters.stop(server, ship);
                tell(server, ship, "Dev: holding " + DEV_HOLD_TICKS / 20 + " seconds before landing.");
            }
            else
                land(server, ship, actor);
        }
    }

    private static CompoundTag turnTag(Quaterniondc q)
    {
        var t = new CompoundTag();
        t.putDouble("x", q.x());
        t.putDouble("y", q.y());
        t.putDouble("z", q.z());
        t.putDouble("w", q.w());
        return t;
    }

    private static Quaterniond turn(CompoundTag t)
    {
        return new Quaterniond(t.getDoubleOr("x", 0), t.getDoubleOr("y", 0), t.getDoubleOr("z", 0), t.getDoubleOr("w", 1));
    }

    /** Other ships here, as the docking route sees them; the planet itself is where the approach ends, so it is not an obstacle. */
    static List<DockingMotion.Obstacle> others(MinecraftServer server, CompoundTag own)
    {
        var out = new ArrayList<DockingMotion.Obstacle>();
        for (var tag : WorldStore.get(server).ships())
        {
            var s = (CompoundTag) tag;
            if (s != own && s.getStringOr("dimension", "").equals(TravelService.SPACE.identifier().toString()) && LocalSpaces.together(own, s))
                out.add(new DockingMotion.Obstacle(center(s), StationSpace.radius(s)));
        }
        return out;
    }

    /** At the stand-off: hand over to the landing transfer, free and unpowered for a crash landing. */
    private static void land(MinecraftServer server, CompoundTag ship, ServerPlayer actor)
    {
        var approach = ship.getCompoundOrEmpty(KEY);
        boolean emergency = approach.getBooleanOr("emergency", false);
        String pad = approach.getStringOr("pad", "");
        ship.remove(KEY);
        DockingThrusters.stop(server, ship);
        WorldStore.get(server).requestSave();
        var pilot = actor != null ? actor : aboard(server, ship);
        if (pilot == null)
        {
            tell(server, ship, "Holding above the planet: nobody is aboard to land.");
            return;
        }
        if (emergency)
            ship.putBoolean(CRASH, true);
        try
        {
            var controller = WorldStore.pos(ship, "controller");
            TravelService.request(pilot, controller, "id:" + pad, ShipService.preflight(pilot.level(), controller));
        }
        catch (IllegalArgumentException refused)
        {
            ship.remove(CRASH);
            tell(server, ship, "Landing refused: " + refused.getMessage());
        }
    }

    private static ServerPlayer aboard(MinecraftServer server, CompoundTag ship)
    {
        return server.getPlayerList().getPlayers().stream().filter(p -> SceneService.observer(p) == ship).findFirst().orElse(null);
    }

    /** After a crash landing has moved the hull to the pad, the crash: broken machines and a torn hull, once. */
    private static void afterCrash(MinecraftServer server, CompoundTag ship)
    {
        if (TransferLocks.busy(server, ship) || active(ship))
            return;
        if (ship.getStringOr("dimension", "").equals(TravelService.SPACE.identifier().toString()))
        {
            // The landing did not happen (refused or rolled back): there is no crash to apply.
            ship.remove(CRASH);
            return;
        }
        var level = WorldStore.level(server, ship.getStringOr("dimension", ""));
        if (level == null)
            return;
        ship.remove(CRASH);
        var report = CrashDamage.apply(level, ship, server.overworld().getSeed() ^ level.getGameTime(), !PlanetSurfaces.breathable(level));
        WorldStore.get(server).requestSave();
        NullSpace.LOGGER.info("Crash landing: ship={} {}", ship.getStringOr("id", ""), report);
        tell(server, ship, "Crash landing. Engines, generators and air supplies are broken and the hull is torn; the bridge still has air. Use a broken machine to see what to craft.");
    }

    private static void tell(MinecraftServer server, CompoundTag ship, String message)
    {
        ship.getCompoundOrEmpty(KEY).putString("message", message);
        for (var p : server.getPlayerList().getPlayers())
            if (SceneService.observer(p) == ship)
                p.sendSystemMessage(Component.literal(message));
    }

    /** What the approach says now, for the trip panel. */
    public static String message(CompoundTag ship)
    {
        return ship.getCompoundOrEmpty(KEY).getStringOr("message", "");
    }

    /** The pad a pad reference names, for messages. */
    static String padName(MinecraftServer server, String reference)
    {
        return PadRegistry.read(server).stream().filter(p -> p.id().equals(reference)).map(PadRegistry.Pad::name).findFirst().orElse("the pad");
    }

    private PlanetApproach()
    {
    }
}
