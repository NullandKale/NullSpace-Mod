package com.nullandkale.nullspace.gameplay.navigation;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan.*;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.model.space.SpaceDefinition;
import com.nullandkale.nullspace.model.space.SpaceDefinitionCodec;

import java.util.*;

import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * World-owned galaxy chart (P9). Generated once from the world seed and saved; menus, jumps and
 * scenes read the saved chart and never reroll it. Every body and feature is a zone.
 */
public final class StarSystems
{
    private record Catalog(CompoundTag document, Galaxy galaxy, List<LocalSpaces.Destination> destinations)
    {}

    /** The decoded galaxy chart of a server, kept while its saved document is the same one (docs/design/lifecycle.md). */
    private static final com.nullandkale.nullspace.core.systems.ServerSystem<Catalog[]> CACHE = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("star-systems", server -> new Catalog[1]));

    public static void initialize()
    {
        CACHE.onStarted(server ->
        {
            // Resolve only metadata. This does not load surface chunks or construct every station.
            for (var region : destinations(server))
                SceneCatalog.region(server, region.id());
            WorldStore.get(server).requestSave();
        });
    }

    public static List<LocalSpaces.Destination> destinations(MinecraftServer server)
    {
        return catalog(server).destinations();
    }

    public static Galaxy galaxy(MinecraftServer server)
    {
        return catalog(server).galaxy();
    }

    private static Catalog catalog(MinecraftServer server)
    {
        var store = WorldStore.get(server);
        var document = store.section("galaxy");
        if (document.isEmpty())
        {
            var galaxy = GalaxyPlan.generate(server.overworld().getSeed());
            document.merge(encode(galaxy));
            store.requestSave();
        }
        var holder = CACHE.state(server);
        var cached = holder[0];
        if (cached != null && cached.document() == document)
            return cached;
        if (document.getIntOr("version", 0) != GalaxyPlan.VERSION)
            throw new IllegalStateException("Unsupported saved galaxy chart version");
        var decoded = decode(document);
        var galaxy = GalaxyPlan.repairMissingLandings(decoded);
        if (galaxy != decoded)
        {
            document.merge(encode(galaxy));
            store.requestSave();
        }
        cached = new Catalog(document, galaxy, destinations(galaxy));
        holder[0] = cached;
        return cached;
    }

    static List<LocalSpaces.Destination> destinations(Galaxy galaxy)
    {
        var out = new ArrayList<LocalSpaces.Destination>();
        for (var s : galaxy.systems())
            for (var b : s.bodies())
                out.add(new LocalSpaces.Destination(b.id(), s.id(), s.name(), b.name(), b.seed(), b.color(), b.moon()));
        for (var f : galaxy.features())
            out.add(new LocalSpaces.Destination(f.id(), f.id(), f.name(), f.name(), f.seed(), f.type().color, false));
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------ zone lookups

    public static Optional<Body> body(MinecraftServer server, String zone)
    {
        for (var s : galaxy(server).systems())
            for (var b : s.bodies())
                if (b.id().equals(zone))
                    return Optional.of(b);
        return Optional.empty();
    }

    public static Optional<Feature> feature(MinecraftServer server, String zone)
    {
        return galaxy(server).features().stream().filter(f -> f.id().equals(zone)).findFirst();
    }

    /** A short zone description for destination lists, e.g. "Ice world - land" or "Nebula". */
    public static String describe(MinecraftServer server, String zone)
    {
        var body = body(server, zone);
        if (body.isPresent())
            return (body.get().moon() ? "Moon: " : "") + body.get().type().label + (body.get().landable() ? " - land" : "");
        return feature(server, zone).map(f -> f.type().label).orElse("Orbit");
    }

    /** The surface dimension of a zone, or null if you cannot land there. */
    public static String surface(MinecraftServer server, String zone)
    {
        return body(server, zone).map(Body::surface).orElse(null);
    }

    /** The zone whose surface is this dimension, or null. */
    public static String zoneOfSurface(MinecraftServer server, String dimension)
    {
        for (var s : galaxy(server).systems())
            for (var b : s.bodies())
                if (dimension.equals(b.surface()))
                    return b.id();
        return null;
    }

    /**
     * The chart place of any zone. Journey corridors and encounter signals are not on the chart;
     * their saved region records name the place they left from.
     */
    public static Place placeOf(MinecraftServer server, String zone)
    {
        var galaxy = galaxy(server);
        if (galaxy.zones().contains(zone))
            return galaxy.placeOfZone(zone);
        return galaxy.place(LocalSpaces.get(server, zone).system());
    }

    /** Adds a generated star system within one hop of {@code zone}'s place and lists its zones as destinations. Returns the new system. */
    public static StarSystem addSystem(MinecraftServer server, String zone, long seed)
    {
        var next = GalaxyPlan.withSystem(galaxy(server), placeOf(server, zone).id(), seed);
        replace(server, next);
        return next.systems().getLast();
    }

    /** Adds one feature zone within one hop of {@code zone}'s place and lists it as a destination. Returns the new feature. */
    public static Feature addFeature(MinecraftServer server, String zone, FeatureType type, String name, long seed)
    {
        var next = GalaxyPlan.withFeature(galaxy(server), placeOf(server, zone).id(), type, name, seed);
        replace(server, next);
        return next.features().getLast();
    }

    /** Saves {@code galaxy} as the chart; package-visible so a test can put the chart back after spawning. */
    static void replace(MinecraftServer server, Galaxy galaxy)
    {
        var store = WorldStore.get(server);
        var document = store.section("galaxy");
        document.merge(encode(galaxy));
        var catalog = new Catalog(document, galaxy, destinations(galaxy));
        CACHE.state(server)[0] = catalog;
        for (var region : catalog.destinations())
            SceneCatalog.region(server, region.id());
        store.requestSave();
    }

    /** How dangerous a zone is, 0-3; journey zones take the danger of the place they left from, and a spawned encounter the danger it was spawned at. */
    public static int danger(MinecraftServer server, String zone)
    {
        var spawned = WorldStore.get(server).section("creativeSites").getCompoundOrEmpty(zone);
        if (spawned.contains("danger"))
            return spawned.getIntOr("danger", 0);
        var galaxy = galaxy(server);
        var place = placeOf(server, zone);
        String chartZone = place instanceof StarSystem s ? s.bodies().getFirst().id() : place.id();
        return GalaxyPlan.danger(galaxy, galaxy.zones().contains(zone) ? zone : chartZone);
    }

    /** Chart distance between the places of two zones; 0 inside one system. */
    public static double lightYears(MinecraftServer server, String from, String to)
    {
        return GalaxyPlan.distance(placeOf(server, from), placeOf(server, to));
    }

    public static boolean sameSystem(MinecraftServer server, String from, String to)
    {
        return placeOf(server, from) == placeOf(server, to);
    }

    /** Base fuel units for a jump between zones, before ship mass is applied. */
    public static int jumpBase(MinecraftServer server, String from, String to)
    {
        if (sameSystem(server, from, to))
            return FuelSystem.LOCAL_JUMP;
        return (int) Math.round(GalaxyPlan.jumpFuel(lightYears(server, from, to)) * FuelSystem.UNITS_PER_FUEL);
    }

    /** The best active engine's upgrade tier. */
    public static int engineTier(ServerLevel level, CompoundTag ship)
    {
        return ShipSystems.connected(level, ship).stream().filter(p -> level.getBlockState(p).is(ModBlocks.ENGINE) && ShipSystems.active(ship, p)).mapToInt(p -> FuelSystem.tier(level, p)).max().orElse(0);
    }

    public static double range(ServerLevel level, CompoundTag ship)
    {
        return GalaxyPlan.RANGES[Math.clamp(engineTier(level, ship), 0, GalaxyPlan.RANGES.length - 1)];
    }

    /** Empty if the jump fits the ship's engine range, otherwise why not and where to hop first. */
    public static String rangeReason(ServerLevel level, CompoundTag ship, String to)
    {
        var server = level.getServer();
        String from = LocalSpaces.address(ship);
        if (sameSystem(server, from, to))
            return "";
        double ly = lightYears(server, from, to), range = range(level, ship);
        if (ly <= range + 1e-9)
            return "";
        var galaxy = galaxy(server);
        var route = GalaxyPlan.route(galaxy, placeOf(server, from).id(), placeOf(server, to).id(), range);
        String hop = route.size() > 1 ? " Jump to " + route.get(1).name() + " first." : "";
        return String.format(Locale.ROOT, "Out of range: %.1f ly, engine range %.0f ly. Upgrade engines or hop.%s", ly, range, hop);
    }

    // ------------------------------------------------------------------ saving

    static CompoundTag encode(Galaxy galaxy)
    {
        var t = new CompoundTag();
        t.putInt("version", GalaxyPlan.VERSION);
        t.putLong("worldSeed", galaxy.seed());
        var systems = new ListTag();
        for (var s : galaxy.systems())
        {
            var st = new CompoundTag();
            st.putString("id", s.id());
            st.putString("name", s.name());
            st.putDouble("x", s.x());
            st.putDouble("y", s.y());
            st.putString("spectralClass", s.spectralClass());
            st.putInt("color", s.color());
            st.putDouble("starRadius", s.starRadius());
            st.putLong("seed", s.seed());
            var bodies = new ListTag();
            for (var b : s.bodies())
            {
                var bt = new CompoundTag();
                bt.putString("id", b.id());
                bt.putString("name", b.name());
                bt.putString("type", b.type().name());
                if (b.parent() != null)
                    bt.putString("parent", b.parent());
                bt.putDouble("orbit", b.orbitRadius());
                bt.putDouble("angle", b.angle());
                bt.putDouble("radius", b.radius());
                bt.putInt("color", b.color());
                bt.putLong("seed", b.seed());
                if (b.surface() != null)
                    bt.putString("surface", b.surface());
                bodies.add(bt);
            }
            st.put("bodies", bodies);
            systems.add(st);
        }
        t.put("systems", systems);
        var features = new ListTag();
        for (var f : galaxy.features())
        {
            var ft = new CompoundTag();
            ft.putString("id", f.id());
            ft.putString("name", f.name());
            ft.putString("type", f.type().name());
            ft.putDouble("x", f.x());
            ft.putDouble("y", f.y());
            ft.putBoolean("steppingStone", f.steppingStone());
            ft.putLong("seed", f.seed());
            features.add(ft);
        }
        t.put("features", features);
        return t;
    }

    static Galaxy decode(CompoundTag t)
    {
        var systems = new ArrayList<StarSystem>();
        for (var tag : t.getListOrEmpty("systems"))
        {
            var st = (CompoundTag) tag;
            var bodies = new ArrayList<Body>();
            for (var bTag : st.getListOrEmpty("bodies"))
            {
                var bt = (CompoundTag) bTag;
                bodies.add(new Body(bt.getStringOr("id", ""), bt.getStringOr("name", ""), BodyType.valueOf(bt.getStringOr("type", "BARREN")), bt.getString("parent").orElse(null), bt.getDoubleOr("orbit", 0), bt.getDoubleOr("angle", 0), bt.getDoubleOr("radius", 1000), bt.getIntOr("color", -1), bt.getLongOr("seed", 0), bt.getString("surface").orElse(null)));
            }
            systems.add(new StarSystem(st.getStringOr("id", ""), st.getStringOr("name", ""), st.getDoubleOr("x", 0), st.getDoubleOr("y", 0), st.getStringOr("spectralClass", "G"), st.getIntOr("color", -1), st.getDoubleOr("starRadius", 1800), st.getLongOr("seed", 0), bodies));
        }
        var features = new ArrayList<Feature>();
        for (var tag : t.getListOrEmpty("features"))
        {
            var ft = (CompoundTag) tag;
            features.add(new Feature(ft.getStringOr("id", ""), ft.getStringOr("name", ""), FeatureType.valueOf(ft.getStringOr("type", "NEBULA")), ft.getDoubleOr("x", 0), ft.getDoubleOr("y", 0), ft.getBooleanOr("steppingStone", false), ft.getLongOr("seed", 0)));
        }
        return new Galaxy(t.getLongOr("worldSeed", 0), systems, features);
    }

    // ------------------------------------------------------------------ orbit views

    public static Optional<CompoundTag> scene(MinecraftServer server, String address)
    {
        var galaxy = galaxy(server);
        if (!galaxy.zones().contains(address))
            return Optional.empty();
        return Optional.of(scene(galaxy, address));
    }

    /** Where a body sits in its system's frame. */
    static Vec3 position(StarSystem system, Body body)
    {
        var orbit = orbit(body.angle(), body.orbitRadius());
        if (!body.moon())
            return orbit;
        var parent = system.bodies().stream().filter(b -> b.id().equals(body.parent())).findFirst().orElseThrow();
        return position(system, parent).add(orbit);
    }

    private static Vec3 orbit(double angle, double radius)
    {
        return new Vec3(Math.cos(angle) * radius, Math.sin(angle * 2) * radius * .015, Math.sin(angle) * radius);
    }

    private static final Vec3 VIEW = new Vec3(0, -2200, 5200);

    /**
     * Version of generated orbit views. Saved views with an older version are regenerated (2:
     * asteroid fields with larger rocks and a dust haze; features lit by a distant star; 3: toxic worlds have visible yellow-green air; 4: each orbit's own
     * scenery, rocks, comets and nebulae drawn from its seed; 5: nebulae and rogue planets have rock fields to mine, everything else as it was).
     */
    public static final int SCENE_LAYOUT = 5;

    /** The orbit view of one zone: its system translated around the body, or the feature itself. */
    public static CompoundTag scene(Galaxy galaxy, String zone)
    {
        var place = galaxy.placeOfZone(zone);
        var bodies = new ArrayList<SpaceDefinition.Body>();
        var volumes = new ArrayList<SpaceDefinition.Volume>();
        var fields = new ArrayList<SpaceDefinition.Field>();
        var names = new HashMap<String, String>();
        long seed;
        var rng = new Random(zone.hashCode() * 31L + galaxy.seed());
        if (place instanceof StarSystem system)
        {
            seed = system.seed();
            var here = system.bodies().stream().filter(b -> b.id().equals(zone)).findFirst().orElseThrow();
            var offset = VIEW.subtract(position(system, here));
            String starId = "nullspace:" + system.id() + ":star";
            bodies.add(new SpaceDefinition.Body(starId, 0, offset, Vec3.ZERO, system.starRadius(), system.color(), 6, 0, system.seed(), 0));
            names.put(starId, system.name());
            int atmospheres = 0;
            for (var b : system.bodies())
            {
                // A toxic world has visible air that nobody can breathe: a yellow-green sky (docs/design/planet-resources.md, Toxic).
                boolean toxic = b.landable() && b.type() == BodyType.TOXIC;
                boolean air = atmospheres < 10 && (b.type() == BodyType.GAS_GIANT || b.landable() && b.type() == BodyType.OCEAN || b.landable() && b.type() == BodyType.JUNGLE || toxic);
                if (air)
                    atmospheres++;
                String id = "nullspace:" + b.id();
                double thickness = air ? (b.type() == BodyType.GAS_GIANT ? .08 : .04) : 0;
                bodies.add(new SpaceDefinition.Body(id, b.moon() ? 2 : 1, position(system, b).add(offset), Vec3.ZERO, b.radius(), b.color(), 0, 0, b.seed(), thickness, new Vec3(0, 1, 0), .0005, air && toxic ? com.nullandkale.nullspace.model.optics.AtmosphereProfile.toxic(b.radius(), thickness) : null));
                names.put(id, b.name());
            }
            scenery(system, zone, rng, bodies, volumes, fields, names);
        }
        else
        {
            var feature = (Feature) place;
            seed = feature.seed();
            featureScene(feature, rng, bodies, volumes, fields, names);
        }
        var definition = new SpaceDefinition("nullspace:" + zone, 1, seed, 1, 0, bodies, volumes, fields);
        var scene = SpaceDefinitionCodec.encode(definition);
        scene.putInt("layoutVersion", SCENE_LAYOUT);
        scene.putInt("systemGenerator", GalaxyPlan.VERSION);
        scene.putString("system", place.id());
        scene.putString("systemName", place.name());
        if (place instanceof StarSystem s)
            scene.putString("spectralClass", s.spectralClass());
        for (var tag : scene.getListOrEmpty("bodies"))
        {
            var body = (CompoundTag) tag;
            body.putString("name", names.getOrDefault(body.getStringOr("id", ""), "Asteroid"));
        }
        return scene;
    }

    /**
     * The scenery of one orbit, drawn from its own seed so every place differs and stays the same on every visit (the live session of November 27: Terra's
     * hand-made orbit had a comet, a nebula and rocks, every other orbit one rock in the same spot). One to three clusters of rocks around the arrival point, never
     * between it and the planet, coloured by the system's worlds, the first with a large named rock and the biggest in a faint dust haze; a slow comet in about
     * one orbit in three; a distant glow of nebula, tinted by the star, in about one in four. Scenery only: nothing here is in a ship's way.
     */
    static void scenery(StarSystem system, String zone, Random rng, List<SpaceDefinition.Body> bodies, List<SpaceDefinition.Volume> volumes, List<SpaceDefinition.Field> fields, Map<String, String> names)
    {
        String id = "nullspace:" + zone;
        int rockColor = rockColor(system);
        int clusters = 1 + rng.nextInt(3);
        double biggest = 0;
        Vec3 dustAt = null, dustSize = null;
        for (int i = 0; i < clusters; i++)
        {
            // Close enough and big enough to be seen as rocks from the arrival point, not specks.
            var at = sceneryDirection(rng).scale(200 + rng.nextInt(400));
            var size = new Vec3(80 + rng.nextInt(120), 30 + rng.nextInt(40), 80 + rng.nextInt(120));
            double cell = 30 + rng.nextInt(11);
            double minRadius = 2 + rng.nextDouble() * 2;
            double maxRadius = Math.max(minRadius, cell * .4 * (.6 + rng.nextDouble() * .4));
            fields.add(new SpaceDefinition.Field(id + ":rocks" + i, at, size, cell, .08 + rng.nextDouble() * .12, minRadius, maxRadius, rng.nextLong(), vary(rockColor, rng)));
            if (i == 0)
            {
                String rock = id + ":rock";
                bodies.add(new SpaceDefinition.Body(rock, 3, at, Vec3.ZERO, 8 + rng.nextInt(11), rockColor, 0, .15, rng.nextLong(), 0));
                names.put(rock, "Asteroid");
            }
            double volume = size.x * size.y * size.z;
            if (volume > biggest)
            {
                biggest = volume;
                dustAt = at;
                dustSize = size.scale(1.4);
            }
        }
        // The biggest cluster sits in a faint haze of its own dust, as an asteroid field does.
        if (dustAt != null && biggest > 120 * 40 * 120)
            volumes.add(new SpaceDefinition.Volume(id + ":dust", dustAt, dustSize, Vec3.ZERO, vary(rockColor, rng), .08, .02, .04, .2, rng.nextLong(), 0));
        if (rng.nextDouble() < 1 / 3.)
        {
            String comet = id + ":comet";
            var at = sceneryDirection(rng).scale(1500 + rng.nextInt(1500));
            // Drifting slowly across the sky, sideways to where it is seen from, so it crosses the view rather than coming or going.
            var across = at.cross(new Vec3(0, 1, 0)).normalize().scale(.05 + rng.nextDouble() * .07);
            bodies.add(new SpaceDefinition.Body(comet, 4, at, across, 6 + rng.nextInt(7), 0xffa5aabb, 0, .14, rng.nextLong(), 0));
            names.put(comet, "Comet");
        }
        if (rng.nextDouble() < .25)
        {
            var at = sceneryDirection(rng).scale(6000 + rng.nextInt(3000));
            var size = new Vec3(2500 + rng.nextInt(1500), 1200 + rng.nextInt(800), 2500 + rng.nextInt(1500));
            volumes.add(new SpaceDefinition.Volume(id + ":nebula", at, size, Vec3.ZERO, nebulaColor(system, rng), .2, .015, .3, .1, rng.nextLong(), 0));
        }
    }

    /** A direction for scenery from the arrival point: level-ish, and well away from the way to the planet, so nothing stands between them. */
    private static Vec3 sceneryDirection(Random rng)
    {
        var planet = VIEW.normalize();
        for (int attempt = 0;; attempt++)
        {
            double angle = rng.nextDouble() * Math.PI * 2, rise = (rng.nextDouble() - .5) * .8;
            var d = new Vec3(Math.cos(angle), rise, Math.sin(angle)).normalize();
            if (d.dot(planet) < Math.cos(Math.toRadians(50)) || attempt > 16)
                return d;
        }
    }

    /** The colour of a system's loose rock, from its worlds: icy among ice worlds, rust among lava and desert ones, olive among toxic ones, else grey-brown. */
    static int rockColor(StarSystem system)
    {
        var counts = new EnumMap<BodyType, Integer>(BodyType.class);
        for (var b : system.bodies())
            counts.merge(b.type(), 1, Integer::sum);
        int ice = counts.getOrDefault(BodyType.ICE, 0), hot = counts.getOrDefault(BodyType.LAVA, 0) + counts.getOrDefault(BodyType.DESERT, 0), toxic = counts.getOrDefault(BodyType.TOXIC, 0);
        if (ice > hot && ice >= toxic && ice > 0)
            return 0xff9fb3c4;
        if (hot >= toxic && hot > 0)
            return 0xff8a5a44;
        if (toxic > 0)
            return 0xff7f8455;
        return 0xff817267;
    }

    /** A nebula's colour: the star's own light shifted toward violet or teal. */
    private static int nebulaColor(StarSystem system, Random rng)
    {
        int star = system.color();
        int tint = rng.nextBoolean() ? 0xff7350b5 : 0xff3a8f9a;
        return mix(star, tint, .65);
    }

    /** A colour a little lighter or darker, so clusters of the same rock are not all one shade. */
    private static int vary(int color, Random rng)
    {
        double f = .85 + rng.nextDouble() * .3;
        int r = (int) Math.min(255, (color >> 16 & 255) * f), g = (int) Math.min(255, (color >> 8 & 255) * f), b = (int) Math.min(255, (color & 255) * f);
        return 0xff000000 | r << 16 | g << 8 | b;
    }

    private static int mix(int a, int b, double t)
    {
        int r = (int) ((a >> 16 & 255) * (1 - t) + (b >> 16 & 255) * t), g = (int) ((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t), bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xff000000 | r << 16 | g << 8 | bl;
    }

    private static void featureScene(Feature f, Random rng, List<SpaceDefinition.Body> bodies, List<SpaceDefinition.Volume> volumes, List<SpaceDefinition.Field> fields, Map<String, String> names)
    {
        String id = "nullspace:" + f.id();
        switch (f.type())
        {
            case NEBULA ->
            {
                volumes.add(new SpaceDefinition.Volume(id + ":cloud", new Vec3(0, -600, 6000), new Vec3(5200, 2600, 5200), Vec3.ZERO, f.type().color, .35, .02, .35, .1, f.seed(), 0));
                volumes.add(new SpaceDefinition.Volume(id + ":wisp", new Vec3(-4200, 900, 2600), new Vec3(2600, 1400, 2400), Vec3.ZERO, 0xffd07a9a, .25, .02, .25, -.1, f.seed() + 1, 0));
                mineable(id, f.seed(), 0xff8d7f8f, 0xff74687a, fields);
            }
            case ASTEROID_FIELD ->
            {
                // Large rocks in a wide belt, a dense cluster close to the arrival point and a faint
                // dust haze, so the field reads as a field from where ships arrive.
                fields.add(new SpaceDefinition.Field(id + ":field", new Vec3(0, 0, 1000), new Vec3(900, 200, 900), 64, .18, 6, 25, f.seed(), f.type().color));
                fields.add(new SpaceDefinition.Field(id + ":near", new Vec3(-120, 10, 220), new Vec3(240, 60, 240), 30, .3, 2, 12, f.seed() + 1, 0xff6f655c));
                volumes.add(new SpaceDefinition.Volume(id + ":dust", new Vec3(0, 0, 1000), new Vec3(1400, 400, 1400), Vec3.ZERO, 0xff8a7a68, .12, .02, .05, .2, f.seed() + 2, 0));
            }
            case ROGUE_PLANET ->
            {
                bodies.add(new SpaceDefinition.Body(id, 1, VIEW, Vec3.ZERO, 1400, f.type().color, 0, 0, f.seed(), 0));
                names.put(id, f.name());
                mineable(id, f.seed(), 0xff4a4643, 0xff3b3836, fields);
            }
            case PULSAR ->
            {
                bodies.add(new SpaceDefinition.Body(id, 0, new Vec3(0, -800, 9000), Vec3.ZERO, 140, f.type().color, 40, 0, f.seed(), 0));
                names.put(id, f.name());
                volumes.add(new SpaceDefinition.Volume(id + ":glow", new Vec3(0, -800, 9000), new Vec3(1400, 1400, 1400), Vec3.ZERO, f.type().color, .2, .01, .6, .3, f.seed(), 0));
            }
            case BLACK_HOLE ->
            {
                bodies.add(new SpaceDefinition.Body(id, 0, new Vec3(0, -600, 8000), Vec3.ZERO, 600, 0xff050308, 0, 0, f.seed(), 0));
                names.put(id, f.name());
                volumes.add(new SpaceDefinition.Volume(id + ":disk", new Vec3(0, -600, 8000), new Vec3(3200, 220, 3200), Vec3.ZERO, 0xffff9a4a, .45, .02, 1.2, .2, f.seed(), 0));
            }
        }
        // Away from any system, the nearest star is a distant point of light: without one, rock and
        // rogue planets would be black on black. The pulsar lights its own zone.
        if (f.type() != GalaxyPlan.FeatureType.PULSAR)
        {
            String star = id + ":far_star";
            bodies.add(new SpaceDefinition.Body(
                // About 20,000 away: a small sun whose light (emission x r^2 / d^2) still reaches.
                star, 0, new Vec3(-12000, 5000, 15000), Vec3.ZERO, 600, 0xfff4e6c8, 30, 0, f.seed() + 3, 0));
            names.put(star, "Distant star");
        }
        // Every feature has a little loose rock to fly around.
        String rock = id + ":rock";
        bodies.add(new SpaceDefinition.Body(rock, 3, new Vec3(-320, 60, 520), Vec3.ZERO, 10, 0xff817267, 0, .15, rng.nextLong(), 0));
        names.put(rock, "Asteroid");
    }

    /**
     * The rock field a nebula or a rogue planet has to mine (docs/design/planet-farms.md#asteroid-mining): as large as an asteroid field's, a wide belt and a
     * dense cluster near the arrival point, drawn from the feature's seed and not the scene's random, so every other body of the scene stays as it was.
     */
    private static void mineable(String id, long seed, int belt, int near, List<SpaceDefinition.Field> fields)
    {
        fields.add(new SpaceDefinition.Field(id + ":field", new Vec3(0, 0, 1000), new Vec3(900, 200, 900), 64, .18, 6, 25, seed + 11, belt));
        fields.add(new SpaceDefinition.Field(id + ":near", new Vec3(-120, 10, 220), new Vec3(240, 60, 240), 30, .3, 2, 12, seed + 12, near));
    }

    private StarSystems()
    {
    }
}
