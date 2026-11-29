// The ground past the loaded terrain and the planet maps (GroundGrid, GroundTextures). Every texel holds linear albedo (rgb) and the
// surface height in blocks (a). GroundNear stacks the near levels, finest first; PlanetMaps stacks planet maps, one per layer.
uniform sampler2D GroundNear, PlanetMaps;
uniform int GroundLevels, GroundPlanetLayer, PlanetMapCount;
uniform vec4 GroundLevel[5];
uniform int PlanetMapBody[8], PlanetMapLayer[8];
uniform vec4 GroundFallback;
const int GROUND_SIZE = 96, GROUND_LEVELS = 5, PLANET_SIZE = 384, PLANET_LAYERS = 8;
const float BLOCK_RADIUS = 12800., GROUND_PI = 3.14159265359;

vec4 planetMapTexel(int layer, vec2 uv)
{
    float edge = .5 / float(PLANET_SIZE);
    uv = clamp(uv, vec2(edge), vec2(1. - edge));
    return texture(PlanetMaps, vec2(uv.x, (float(layer) + uv.y) / float(PLANET_LAYERS)));
}

// World blocks to map coordinates: the azimuthal equidistant projection around block 0, 0.
vec2 planetMapUv(vec2 world)
{
    return .5 + world / (2. * GROUND_PI * BLOCK_RADIUS);
}

// How far around the planet a world point is: 0 at the map's pole, 1 at its antipode, where the map is squeezed into a point.
float planetMapReach(vec2 world)
{
    return length(world) / (GROUND_PI * BLOCK_RADIUS);
}

// The world blocks under a unit normal in the planet's own frame (pole +Z, world x along +X, world z along +Y).
vec2 planetNormalWorld(vec3 n)
{
    float angle = acos(clamp(n.z, -1., 1.));
    vec2 heading = length(n.xy) > 1e-6 ? normalize(n.xy) : vec2(1, 0);
    return heading * angle * BLOCK_RADIUS;
}

vec3 planetWorldNormal(vec2 world)
{
    float angle = length(world) / BLOCK_RADIUS;
    vec2 heading = length(world) > 1e-3 ? normalize(world) : vec2(1, 0);
    return vec3(heading * sin(angle), cos(angle));
}

int planetMapLayerOf(int body)
{
    for (int i = 0; i < PlanetMapCount; i++)
        if (PlanetMapBody[i] == body)
            return PlanetMapLayer[i];
    return -1;
}

// Value noise summed over many sizes, each octave half as strong: the shapes of continents down to small patches. A rotation between
// octaves keeps the lattice from lining up.
float fbmMany(vec3 p, int octaves)
{
    float sum = 0., amplitude = .5, total = 0.;
    for (int i = 0; i < 8; i++)
    {
        if (i >= octaves) break;
        sum += noise(p) * amplitude;
        total += amplitude;
        p = mat3(.8, .6, 0., -.48, .64, .6, .36, -.48, .8) * p * 2.03 + vec3(1.7, 9.2, 4.1);
        amplitude *= .5;
    }
    return sum / total;
}

// The ground at world blocks rel + GroundEye: the finest near level that covers it, blended into the next coarser one towards its
// border, then this planet's map, then the average colour of the terrain seen so far.
vec4 groundAt(vec2 rel, vec2 eye)
{
    vec2 world = rel + eye;
    vec4 result = GroundFallback;
    if (GroundPlanetLayer >= 0)
        result = mix(planetMapTexel(GroundPlanetLayer, planetMapUv(world)), result, smoothstep(.72, .92, planetMapReach(world)));
    for (int l = GROUND_LEVELS - 1; l >= 0; l--)
    {
        if (l >= GroundLevels) continue;
        vec4 level = GroundLevel[l];
        if (level.w < .5) continue;
        vec2 t = (rel - level.xy) / level.z + float(GROUND_SIZE) * .5;
        float edge = min(min(t.x, t.y), min(float(GROUND_SIZE) - t.x, float(GROUND_SIZE) - t.y));
        if (edge <= 1.) continue;
        vec2 uv = vec2(t.x / float(GROUND_SIZE), (float(l * GROUND_SIZE) + clamp(t.y, .5, float(GROUND_SIZE) - .5)) / float(GROUND_SIZE * GROUND_LEVELS));
        result = mix(result, texture(GroundNear, uv), smoothstep(1., float(GROUND_SIZE) * .1, edge));
    }
    return result;
}
