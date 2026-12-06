package com.nullandkale.nullspace.model.galaxy;

import java.util.*;

/**
 * P9 galaxy chart: a per-world random 2D layout of star systems and features, generated once from
 * the world seed. Pure data, no Minecraft state, so it can be checked over thousands of seeds.
 *
 * <p>Every body and feature is a zone: a region ships can fly in and players meet. The chart
 * guarantees that a ship with the starting engine can reach every place by hopping.
 */
public final class GalaxyPlan
{
    public static final int VERSION = 1;

    /** Chart width and height in light-years. */
    public static final double SIZE = 100;

    /** Maximum jump distance in light-years for engine upgrade tiers 0 to 3. */
    public static final double[] RANGES = {25, 40, 60, 100};

    public static final double STARTING_RANGE = RANGES[0];

    /** Systems never sit closer than this, so the chart stays readable and sparse. */
    static final double SYSTEM_SPACING = 18;

    /** Stepping stones split long links into hops no longer than this share of the range. */
    static final double HOP_MARGIN = .85;

    public static final String HOME = "sol";

    /** What a body is. Every nongas body has a persistent surface. */
    public enum BodyType
    {
        DESERT("Desert world", true, 0xffc89a5a), ICE("Ice world", true, 0xffbfd9e8), LAVA("Lava world", true, 0xffa8442a), OCEAN("Ocean world", true, 0xff3f6fb0), JUNGLE("Jungle world", true, 0xff4f8a3c), BARREN("Barren world", true, 0xff8d8a85), GAS_GIANT("Gas giant", false, 0xffd2a679), TOXIC("Toxic world", true, 0xffa5b44a);

        public final String label;
        public final boolean surface;
        public final int color;

        BodyType(String label, boolean surface, int color)
        {
            this.label = label;
            this.surface = surface;
            this.color = color;
        }
    }

    public enum FeatureType
    {
        NEBULA("Nebula", 0xff9a6fd0), ASTEROID_FIELD("Asteroid field", 0xff817267), ROGUE_PLANET("Rogue planet", 0xff5d6470), PULSAR("Pulsar", 0xff9fe8ff), BLACK_HOLE("Black hole", 0xff2a1f3a);

        public final String label;
        public final int color;

        FeatureType(String label, int color)
        {
            this.label = label;
            this.color = color;
        }
    }

    /**
     * Legacy surface templates retained for existing terrain and builds. New planets have their own
     * dimensions; these counts no longer limit landability.
     */
    public static final Map<BodyType, Integer> SURFACE_POOL = Collections.unmodifiableMap(new EnumMap<>(Map.of(BodyType.DESERT, 4, BodyType.ICE, 4, BodyType.LAVA, 3, BodyType.OCEAN, 3, BodyType.JUNGLE, 2, BodyType.BARREN, 6, BodyType.TOXIC, 1)));

    /** The surface dimension id of a pool slot, for example {@code surface_ice_b}. */
    public static String surfaceSlot(BodyType type, int index)
    {
        return "surface_" + type.name().toLowerCase(Locale.ROOT) + "_" + (char) ('a' + index);
    }

    /**
     * A body is a zone. {@code parent} is null for planets and names the planet for moons. {@code
     * surface} is its persistent dimension, including retained legacy assignments, or null for a gas giant.
     */
    public record Body(String id, String name, BodyType type, String parent, double orbitRadius, double angle, double radius, int color, long seed, String surface)
    {
        public boolean moon()
        {
            return parent != null;
        }

        public boolean landable()
        {
            return surface != null;
        }
    }

    /** Anything with a position on the 2D chart: a star system or a feature. */
    public sealed interface Place permits StarSystem, Feature
    {
        String id();

        String name();

        double x();

        double y();
    }

    public record StarSystem(String id, String name, double x, double y, String spectralClass, int color, double starRadius, long seed, List<Body> bodies) implements Place
    {
        public StarSystem
        {
            bodies = List.copyOf(bodies);
        }

        public List<Body> planets()
        {
            return bodies.stream().filter(b -> !b.moon()).toList();
        }
    }

    /** A feature is a zone of its own, with nothing to land on. */
    public record Feature(String id, String name, FeatureType type, double x, double y, boolean steppingStone, long seed) implements Place
    {}

    public record Galaxy(long seed, List<StarSystem> systems, List<Feature> features)
    {
        public Galaxy
        {
            systems = List.copyOf(systems);
            features = List.copyOf(features);
        }

        public List<Place> places()
        {
            var all = new ArrayList<Place>(systems);
            all.addAll(features);
            return List.copyOf(all);
        }

        public Place place(String id)
        {
            return places().stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown place " + id));
        }

        /** Every zone id: each body in each system, then each feature. */
        public List<String> zones()
        {
            var all = new ArrayList<String>();
            for (var s : systems)
                for (var b : s.bodies())
                    all.add(b.id());
            for (var f : features)
                all.add(f.id());
            return List.copyOf(all);
        }

        /** The chart place a zone belongs to: its system, or the feature itself. */
        public Place placeOfZone(String zone)
        {
            for (var s : systems)
                for (var b : s.bodies())
                    if (b.id().equals(zone))
                        return s;
            for (var f : features)
                if (f.id().equals(zone))
                    return f;
            throw new IllegalArgumentException("Unknown zone " + zone);
        }
    }

    /** What a zone starts with: a Waypoint Station, a Manufacturer Exchange, salvage ships. */
    public record Population(boolean waypoint, boolean exchange, int salvage)
    {
        public static final Population NONE = new Population(false, false, 0);
    }

    /**
     * Sparse generated places (P9), because players build their own: Sol's home orbit has the full
     * set; two or three stations sit in orbit-only zones of other systems or stepping stones; one or
     * two derelicts drift at features. Every other zone starts empty.
     */
    public static Map<String, Population> population(Galaxy galaxy)
    {
        var random = new Random(galaxy.seed() ^ 0x70b17a7e5eedL);
        var out = new LinkedHashMap<String, Population>();
        out.put(LocalSpaces.HOME, new Population(true, true, 1));
        var candidates = new ArrayList<String>();
        for (var s : galaxy.systems().subList(1, galaxy.systems().size()))
        {
            var orbitOnly = s.bodies().stream().filter(b -> !b.landable() && !b.moon()).toList();
            var pick = orbitOnly.isEmpty() ? s.bodies() : orbitOnly;
            candidates.add(pick.get(random.nextInt(pick.size())).id());
        }
        for (var f : galaxy.features())
            if (f.steppingStone())
                candidates.add(f.id());
        Collections.shuffle(candidates, random);
        int stations = Math.min(candidates.size(), 2 + random.nextInt(2));
        for (int i = 0; i < stations; i++)
            out.put(candidates.get(i), new Population(i % 2 == 0, i % 2 == 1, 0));
        var features = new ArrayList<>(galaxy.features());
        Collections.shuffle(features, random);
        int derelicts = 1 + random.nextInt(2);
        for (var f : features)
        {
            if (derelicts == 0)
                break;
            if (out.containsKey(f.id()))
                continue;
            out.put(f.id(), new Population(false, false, 1));
            derelicts--;
        }
        return Collections.unmodifiableMap(out);
    }

    /**
     * How dangerous a zone is, 0-3: its {@link #score}, capped at 3. It sets derelict defenders, distress calls, site condition, loot and
     * planet ore richness (docs/design/planet-resources.md, the difficulty score).
     */
    public static int danger(Galaxy galaxy, String zone)
    {
        return Math.min(3, score(galaxy, zone));
    }

    /**
     * A zone's difficulty score: around a body, its {@link #typePoints} plus the {@link #hops} to its system; elsewhere the hops alone. Terra
     * scores 0. One number for the start menu, ore richness and region danger.
     */
    public static int score(Galaxy galaxy, String zone)
    {
        var place = galaxy.placeOfZone(zone);
        int hops = hops(galaxy, place);
        if (place instanceof StarSystem system)
            for (var body : system.bodies())
                if (body.id().equals(zone))
                    return typePoints(body) + hops;
        return hops;
    }

    /** Difficulty points for a body: Terra 0, otherwise by its type. */
    public static int typePoints(Body body)
    {
        return body.id().equals(LocalSpaces.HOME) ? 0 : typePoints(body.type());
    }

    /**
     * Difficulty points for a type (placeholders, tuned in playtests): the breathable types and gas giants 1, the airless types 2, lava 3.
     */
    public static int typePoints(BodyType type)
    {
        return switch (type)
        {
            case OCEAN, JUNGLE, GAS_GIANT -> 1;
            case DESERT, ICE, BARREN, TOXIC -> 2;
            case LAVA -> 3;
        };
    }

    /**
     * Jumps from Sol to a place at the starting engine range, 0 for Sol itself; a nebula, pulsar or black hole counts as one more. A place
     * the starting range cannot reach counts its distance in starting ranges.
     */
    public static int hops(Galaxy galaxy, Place place)
    {
        int hops = 0;
        if (!place.id().equals(HOME))
        {
            var route = route(galaxy, HOME, place.id(), STARTING_RANGE);
            hops = route == null || route.isEmpty() ? (int) Math.ceil(distance(galaxy.place(HOME), place) / STARTING_RANGE) : route.size() - 1;
        }
        if (place instanceof Feature f && (f.type() == FeatureType.NEBULA || f.type() == FeatureType.PULSAR || f.type() == FeatureType.BLACK_HOLE))
            hops++;
        return hops;
    }

    public static double distance(Place a, Place b)
    {
        return Math.hypot(a.x() - b.x(), a.y() - b.y());
    }

    /**
     * The cheapest hop route between two places using jumps no longer than {@code range}, start and
     * end included. Every hop costs fuel growing with distance, so this minimizes total fuel. Empty
     * if the target cannot be reached.
     */
    public static List<Place> route(Galaxy galaxy, String from, String to, double range)
    {
        var places = galaxy.places();
        int n = places.size(), start = -1, end = -1;
        for (int i = 0; i < n; i++)
        {
            if (places.get(i).id().equals(from))
                start = i;
            if (places.get(i).id().equals(to))
                end = i;
        }
        if (start < 0 || end < 0)
            throw new IllegalArgumentException("Unknown place");
        var cost = new double[n];
        var previous = new int[n];
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        Arrays.fill(previous, -1);
        cost[start] = 0;
        var done = new boolean[n];
        for (int step = 0; step < n; step++)
        {
            int u = -1;
            for (int i = 0; i < n; i++)
                if (!done[i] && (u < 0 || cost[i] < cost[u]))
                    u = i;
            if (u < 0 || cost[u] == Double.POSITIVE_INFINITY)
                break;
            done[u] = true;
            for (int v = 0; v < n; v++)
            {
                double d = distance(places.get(u), places.get(v));
                if (v == u || done[v] || d > range)
                    continue;
                double c = cost[u] + jumpFuel(d);
                if (c < cost[v])
                {
                    cost[v] = c;
                    previous[v] = u;
                }
            }
        }
        if (cost[end] == Double.POSITIVE_INFINITY)
            return List.of();
        var path = new ArrayList<Place>();
        for (int at = end; at >= 0; at = previous[at])
            path.add(places.get(at));
        Collections.reverse(path);
        return List.copyOf(path);
    }

    /** Fuel (coal equivalents) for one jump between chart places: 1.00 plus 0.10 per light-year. */
    public static double jumpFuel(double lightYears)
    {
        return 1 + .1 * lightYears;
    }

    /** Fuel for a jump between zones of the same system. */
    public static final double LOCAL_JUMP_FUEL = .5;

    /** True if every place can reach every other place with jumps no longer than {@code range}. */
    public static boolean connected(Galaxy galaxy, double range)
    {
        var places = galaxy.places();
        var seen = new boolean[places.size()];
        var queue = new ArrayDeque<Integer>(List.of(0));
        seen[0] = true;
        int count = 1;
        while (!queue.isEmpty())
        {
            int u = queue.poll();
            for (int v = 0; v < places.size(); v++)
                if (!seen[v] && distance(places.get(u), places.get(v)) <= range)
                {
                    seen[v] = true;
                    count++;
                    queue.add(v);
                }
        }
        return count == places.size();
    }

    // ---------------------------------------------------------------- generation

    private static final List<String> PREFIXES = List.of("Al", "Cor", "El", "Ith", "Kel", "Mir", "Nar", "Or", "Tal", "Val", "Bry", "Dra", "Ves", "Zen", "Hal", "Rho", "Sar", "Ulm");
    private static final List<String> SUFFIXES = List.of("ara", "ion", "eris", "ora", "ea", "una", "idia", "os", "ax", "en");
    private static final String[] NUMERALS = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

    public static Galaxy generate(long worldSeed)
    {
        var random = new Random(worldSeed ^ 0x5a17c0de9e3779b9L);
        var names = new ArrayList<>(PREFIXES);
        Collections.shuffle(names, random);
        var points = layout(random);
        // Spread planet counts across 1-9: one system from each band, in random order.
        var bands = new ArrayList<int[]>(List.of(new int[]{1, 2}, new int[]{3, 4}, new int[]{5, 6}, new int[]{7, 9}));
        Collections.shuffle(bands, random);
        var systems = new ArrayList<StarSystem>();
        for (int i = 0; i < points.size(); i++)
        {
            long seed = random.nextLong();
            var rng = new Random(seed);
            String id = i == 0 ? HOME : "sys_" + (char) ('a' + i - 1);
            String name = i == 0 ? "Sol" : names.get(i) + SUFFIXES.get(rng.nextInt(SUFFIXES.size()));
            int planets;
            if (i == 0)
                planets = 4;
            else
            {
                var band = bands.get(i - 1);
                planets = band[0] + rng.nextInt(band[1] - band[0] + 1);
            }
            systems.add(system(id, name, points.get(i), planets, seed, rng, i == 0));
        }
        var features = features(random, names.subList(points.size(), names.size()), systems);
        return withDistantNest(new Galaxy(worldSeed, systems, features));
    }

    /** The fewest jumps from Sol to the chart's pulsar or black hole, where the space wither nests (the owner, after the playtest of November 26). */
    public static final int NEST_JUMPS = 3;

    /** Jumps from Sol along the cheapest route at the starting engine range, without the extra hop a nebula, pulsar or black hole counts for. */
    public static int jumps(Galaxy galaxy, Place place)
    {
        if (place.id().equals(HOME))
            return 0;
        var route = route(galaxy, HOME, place.id(), STARTING_RANGE);
        return route == null || route.isEmpty() ? (int) Math.ceil(distance(galaxy.place(HOME), place) / STARTING_RANGE) : route.size() - 1;
    }

    /**
     * The space wither's nest (the chart's pulsar or black hole) at least {@link #NEST_JUMPS} jumps from Sol: when it lands closer, it trades places with the
     * farthest other feature. Only the positions trade, so every route and stepping stone stays where it was.
     */
    static Galaxy withDistantNest(Galaxy galaxy)
    {
        var nest = galaxy.features().stream().filter(f -> f.type() == FeatureType.PULSAR || f.type() == FeatureType.BLACK_HOLE).findFirst().orElse(null);
        if (nest == null || jumps(galaxy, nest) >= NEST_JUMPS)
            return galaxy;
        var far = galaxy.features().stream().filter(f -> f != nest).max(Comparator.comparingInt((Feature f) -> jumps(galaxy, f)).thenComparing(Feature::id)).orElse(null);
        if (far == null || jumps(galaxy, far) <= jumps(galaxy, nest))
            return galaxy;
        var features = new ArrayList<Feature>();
        for (var f : galaxy.features())
            if (f == nest)
                features.add(new Feature(f.id(), f.name(), f.type(), far.x(), far.y(), far.steppingStone(), f.seed()));
            else if (f == far)
                features.add(new Feature(f.id(), f.name(), f.type(), nest.x(), nest.y(), nest.steppingStone(), f.seed()));
            else
                features.add(f);
        return new Galaxy(galaxy.seed(), galaxy.systems(), List.copyOf(features));
    }

    /**
     * A copy of the chart with one more generated star system, within one hop of the place {@code near} so it can be
     * reached at the starting engine range. Systems are numbered after Sol as {@code sys_a} to {@code sys_z}.
     */
    public static Galaxy withSystem(Galaxy galaxy, String near, long seed)
    {
        int count = galaxy.systems().size() - 1;
        if (count >= 26)
            throw new IllegalArgumentException("The chart cannot hold another star system");
        var random = new Random(seed ^ 0x5eed5a17L);
        double[] at = spot(galaxy, galaxy.place(near), random, SYSTEM_SPACING);
        long systemSeed = random.nextLong();
        var rng = new Random(systemSeed);
        var systems = new ArrayList<>(galaxy.systems());
        systems.add(system("sys_" + (char) ('a' + count), freshName(galaxy, random), at, 1 + rng.nextInt(9), systemSeed, rng, false));
        return new Galaxy(galaxy.seed(), systems, galaxy.features());
    }

    /** A copy of the chart with one more feature of {@code type} within one hop of {@code near}, as {@code feature_a} to {@code feature_z}. */
    public static Galaxy withFeature(Galaxy galaxy, String near, FeatureType type, String name, long seed)
    {
        var used = new HashSet<String>();
        for (var f : galaxy.features())
            used.add(f.id());
        char letter = 'a';
        while (letter <= 'z' && used.contains("feature_" + letter))
            letter++;
        if (letter > 'z')
            throw new IllegalArgumentException("The chart cannot hold another feature");
        var random = new Random(seed ^ 0xfea7a11L);
        double[] at = spot(galaxy, galaxy.place(near), random, 4);
        var features = new ArrayList<>(galaxy.features());
        features.add(new Feature("feature_" + letter, name, type, at[0], at[1], false, random.nextLong()));
        return new Galaxy(galaxy.seed(), galaxy.systems(), features);
    }

    /** A free spot on the chart 8 to 20 light years from {@code origin}, at least {@code spacing} from every place. */
    private static double[] spot(Galaxy galaxy, Place origin, Random random, double spacing)
    {
        // Every point of a fine grid over the ring is looked at, and one clear of every place is chosen at random. A new system must be 18 from Sol and
        // at most 20, so on a full chart the room left is a thin arc, and a few hundred random tries missed it one time in twenty though it was there.
        var places = galaxy.places();
        var clear = new ArrayList<double[]>();
        for (int ring = 0; ring <= 48; ring++)
            for (int step = 0; step < 720; step++)
            {
                double radius = 8 + ring * 0.25, angle = step * Math.PI / 360;
                double x = origin.x() + Math.cos(angle) * radius, y = origin.y() + Math.sin(angle) * radius;
                if (x < 4 || y < 4 || x > SIZE - 4 || y > SIZE - 4)
                    continue;
                if (places.stream().allMatch(p -> Math.hypot(p.x() - x, p.y() - y) >= spacing))
                    clear.add(new double[]{x, y});
            }
        if (clear.isEmpty())
            throw new IllegalArgumentException("There is no clear space on the chart near " + origin.name());
        return clear.get(random.nextInt(clear.size()));
    }

    private static String freshName(Galaxy galaxy, Random random)
    {
        var taken = new HashSet<String>();
        for (var p : galaxy.places())
            taken.add(p.name());
        for (int attempt = 0; attempt < 200; attempt++)
        {
            String name = PREFIXES.get(random.nextInt(PREFIXES.size())) + SUFFIXES.get(random.nextInt(SUFFIXES.size()));
            if (!taken.contains(name))
                return name;
        }
        return "Nova " + (galaxy.systems().size() + 1);
    }

    /** Repair older saved charts without rerolling their systems or replacing an assigned surface. */
    public static Galaxy repairMissingLandings(Galaxy galaxy)
    {
        var systems = new ArrayList<StarSystem>();
        boolean changed = false;
        for (var system : galaxy.systems())
        {
            var bodies = new ArrayList<Body>();
            for (var body : system.bodies())
            {
                if (body.surface() == null && body.type().surface)
                {
                    body = new Body(body.id(), body.name(), body.type(), body.parent(), body.orbitRadius(), body.angle(), body.radius(), body.color(), body.seed(), planetDimension(body.id()));
                    changed = true;
                }
                bodies.add(body);
            }
            systems.add(new StarSystem(system.id(), system.name(), system.x(), system.y(), system.spectralClass(), system.color(), system.starRadius(), system.seed(), bodies));
        }
        return changed ? new Galaxy(galaxy.seed(), systems, galaxy.features()) : galaxy;
    }

    public static String planetDimension(String body)
    {
        if (!body.matches("[a-z0-9_]+"))
            throw new IllegalArgumentException("Invalid planet identity");
        return "nullspace:planet/" + body;
    }

    /** Random system positions with Sol first, no two closer than SYSTEM_SPACING. */
    private static List<double[]> layout(Random random)
    {
        var points = new ArrayList<double[]>();
        double margin = 8;
        while (points.size() < 5)
        {
            var p = new double[]{margin + random.nextDouble() * (SIZE - 2 * margin), margin + random.nextDouble() * (SIZE - 2 * margin)};
            if (points.stream().allMatch(q -> Math.hypot(p[0] - q[0], p[1] - q[1]) >= SYSTEM_SPACING))
                points.add(p);
        }
        return points;
    }

    private static StarSystem system(String id, String name, double[] at, int planetCount, long seed, Random rng, boolean home)
    {
        int type = rng.nextInt(4);
        String spectral = List.of("M", "K", "G", "A").get(type);
        int color = new int[]{0xffff9a6a, 0xffffb477, 0xffffdca6, 0xffcadfff}[type];
        double starRadius = new double[]{1100, 1400, 1800, 2400}[type] + rng.nextInt(400);
        var bodies = new ArrayList<Body>();
        double orbit = 60000 + rng.nextInt(20000);
        for (int p = 0; p < planetCount; p++)
        {
            String planetId = home ? homePlanetId(p) : id + "_" + (p + 1);
            String planetName = home ? homePlanetName(p) : name + " " + NUMERALS[p];
            double angle = rng.nextDouble() * Math.PI * 2;
            BodyType planetType;
            String surface;
            if (home && p == 0)
            {
                planetType = BodyType.OCEAN;
                surface = "minecraft:overworld";
            }
            else if (home && p == 1)
            {
                planetType = BodyType.DESERT;
                surface = "nullspace:sol_ares";
            }
            else if (home && p == 2)
            {
                planetType = BodyType.GAS_GIANT;
                surface = null;
            }
            else
            {
                // Inner orbits run hot, outer ones cold; gas giants sit further out.
                double depth = planetCount == 1 ? .5 : p / (double) (planetCount - 1);
                planetType = planetType(rng, depth);
                surface = planetType.surface ? planetDimension(planetId) : null;
            }
            double radius = planetType == BodyType.GAS_GIANT ? 3000 + rng.nextInt(1500) : 1000 + rng.nextInt(900);
            bodies.add(new Body(planetId, planetName, planetType, null, orbit, angle, radius, tint(planetType.color, rng), rng.nextLong(), surface));
            int moons = home && p == 0 ? 1 : planetType == BodyType.GAS_GIANT ? 1 + rng.nextInt(3) : rng.nextInt(4) == 0 ? 1 : 0;
            for (int m = 0; m < moons; m++)
            {
                String moonId = home && p == 0 ? "sol_luna" : planetId + "_" + (char) ('a' + m);
                String moonName = home && p == 0 ? "Luna" : planetName + "-" + (char) ('a' + m);
                var moonType = home && p == 0 ? BodyType.BARREN : rng.nextInt(3) == 0 ? BodyType.ICE : BodyType.BARREN;
                String moonSurface = home && p == 0 ? "nullspace:sol_luna" : planetDimension(moonId);
                bodies.add(new Body(moonId, moonName, moonType, planetId, 12000 + m * 9000 + rng.nextInt(4000), rng.nextDouble() * Math.PI * 2, 300 + rng.nextInt(250), tint(moonType.color, rng), rng.nextLong(), moonSurface));
            }
            orbit += 25000 + rng.nextInt(20000) + (planetType == BodyType.GAS_GIANT ? 15000 : 0);
        }
        return new StarSystem(id, name, at[0], at[1], spectral, color, starRadius, seed, bodies);
    }

    private static String homePlanetId(int p)
    {
        return switch (p)
        {
            case 0 -> LocalSpaces.HOME;
            case 1 -> "sol_ares";
            default -> "sol_" + (p + 1);
        };
    }

    private static String homePlanetName(int p)
    {
        return switch (p)
        {
            case 0 -> "Terra";
            case 1 -> "Ares";
            case 2 -> "Jove";
            default -> "Sol " + NUMERALS[p];
        };
    }

    private static BodyType planetType(Random rng, double depth)
    {
        int roll = rng.nextInt(100);
        if (depth < .34)
            return roll < 35 ? BodyType.LAVA : roll < 65 ? BodyType.DESERT : roll < 85 ? BodyType.TOXIC : BodyType.BARREN;
        if (depth < .67)
            return roll < 25 ? BodyType.OCEAN : roll < 45 ? BodyType.JUNGLE : roll < 65 ? BodyType.DESERT : roll < 85 ? BodyType.GAS_GIANT : BodyType.TOXIC;
        return roll < 55 ? BodyType.GAS_GIANT : roll < 85 ? BodyType.ICE : BodyType.BARREN;
    }

    private static int tint(int color, Random rng)
    {
        int v = rng.nextInt(25) - 12;
        int r = Math.clamp(((color >>> 16) & 255) + v, 0, 255);
        int g = Math.clamp(((color >>> 8) & 255) + v, 0, 255);
        int b = Math.clamp((color & 255) + v, 0, 255);
        return 0xff000000 | r << 16 | g << 8 | b;
    }

    /**
     * Stepping stones along every long link of the cheapest connecting network, so each hop fits the
     * starting range; then one rare oddity and, if the chart is still bare, extra features.
     */
    private static List<Feature> features(Random random, List<String> names, List<StarSystem> systems)
    {
        var features = new ArrayList<Feature>();
        var nameQueue = new ArrayDeque<>(names);
        var stoneTypes = List.of(FeatureType.NEBULA, FeatureType.ASTEROID_FIELD, FeatureType.ROGUE_PLANET);
        double hop = STARTING_RANGE * HOP_MARGIN;
        for (var link : spanningLinks(systems))
        {
            var a = systems.get(link[0]);
            var b = systems.get(link[1]);
            double length = distance(a, b);
            int stones = (int) Math.ceil(length / hop) - 1;
            for (int k = 1; k <= stones; k++)
            {
                double t = k / (double) (stones + 1);
                // A little sideways jitter so stones don't sit on a ruler line; hops stay within range.
                double side = (random.nextDouble() - .5) * 3;
                double nx = -(b.y() - a.y()) / length, ny = (b.x() - a.x()) / length;
                var type = stoneTypes.get(random.nextInt(stoneTypes.size()));
                features.add(feature(features.size(), type, nameQueue, a.x() + (b.x() - a.x()) * t + nx * side, a.y() + (b.y() - a.y()) * t + ny * side, true, random));
            }
        }
        var oddity = random.nextBoolean() ? FeatureType.PULSAR : FeatureType.BLACK_HOLE;
        addReachable(features, systems, oddity, nameQueue, random);
        while (features.size() < 3)
            addReachable(features, systems, stoneTypes.get(random.nextInt(stoneTypes.size())), nameQueue, random);
        return features;
    }

    /** Places a free feature within the starting range of an existing place, away from others. */
    private static void addReachable(List<Feature> features, List<StarSystem> systems, FeatureType type, ArrayDeque<String> names, Random random)
    {
        var anchors = new ArrayList<Place>(systems);
        anchors.addAll(features);
        for (int attempt = 0; attempt < 500; attempt++)
        {
            var anchor = anchors.get(random.nextInt(anchors.size()));
            double angle = random.nextDouble() * Math.PI * 2;
            double reach = 8 + random.nextDouble() * (STARTING_RANGE * HOP_MARGIN - 8);
            double x = anchor.x() + Math.cos(angle) * reach, y = anchor.y() + Math.sin(angle) * reach;
            if (x < 2 || y < 2 || x > SIZE - 2 || y > SIZE - 2)
                continue;
            if (anchors.stream().anyMatch(p -> Math.hypot(p.x() - x, p.y() - y) < 8))
                continue;
            features.add(feature(features.size(), type, names, x, y, false, random));
            return;
        }
        throw new IllegalStateException("No room for a feature on the chart");
    }

    private static Feature feature(int index, FeatureType type, ArrayDeque<String> names, double x, double y, boolean steppingStone, Random random)
    {
        String root = names.isEmpty() ? "Far" : names.poll();
        String name = switch (type)
        {
            case NEBULA -> root + " Nebula";
            case ASTEROID_FIELD -> root + " Drift";
            case ROGUE_PLANET -> "Rogue " + root;
            case PULSAR -> root + " Pulsar";
            case BLACK_HOLE -> root + " Deep";
        };
        return new Feature("feature_" + (char) ('a' + index), name, type, x, y, steppingStone, random.nextLong());
    }

    /** Links of the minimum spanning tree over systems (Prim), as index pairs. */
    private static List<int[]> spanningLinks(List<StarSystem> systems)
    {
        int n = systems.size();
        var inTree = new boolean[n];
        var best = new double[n];
        var from = new int[n];
        Arrays.fill(best, Double.POSITIVE_INFINITY);
        best[0] = 0;
        var links = new ArrayList<int[]>();
        for (int step = 0; step < n; step++)
        {
            int u = -1;
            for (int i = 0; i < n; i++)
                if (!inTree[i] && (u < 0 || best[i] < best[u]))
                    u = i;
            inTree[u] = true;
            if (step > 0)
                links.add(new int[]{from[u], u});
            for (int v = 0; v < n; v++)
            {
                double d = distance(systems.get(u), systems.get(v));
                if (!inTree[v] && d < best[v])
                {
                    best[v] = d;
                    from[v] = u;
                }
            }
        }
        return links;
    }

    private GalaxyPlan()
    {
    }
}
