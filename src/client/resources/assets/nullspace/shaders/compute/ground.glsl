// The ground of the planet you stand on, below the horizon and past the loaded terrain: a sphere under the eye in the atmosphere's
// frame, coloured by the near levels and the planet map (ground_maps.glsl), lit by the sun through the air and seen through it.
uniform int HasGround;
uniform vec3 GroundCenter;
uniform float GroundRadius, GroundScale, GroundDark;
uniform mat4 GroundRotation;
uniform vec2 GroundEye;

// Distance along a sky ray (sky units) to the ground, or FAR when the ray misses it.
float groundDistance(vec3 d)
{
    if (HasGround == 0)
        return FAR;
    vec2 span = sphereInterval(vec3(0), d, GroundCenter, GroundRadius);
    return span.x > .0001 ? span.x : FAR;
}

// Transmittance of the air between the eye and a ground point. The sky table stops at the ground, so this divides the planet's
// transmittance table for the upward ray from the ground by the same ray from the eye.
vec3 groundTransmittance(vec3 d, float t)
{
    if (HasAtmosphere == 0)
        return vec3(1);
    vec3 eye = -AtmoCenter, ground = eye + d * t;
    float lowest = AtmoRadius + .0005;
    eye = normalize(eye) * max(length(eye), lowest);
    ground = normalize(ground) * max(length(ground), lowest);
    vec3 fromGround = atmoTrans(ground, -d), fromEye = atmoTrans(eye, -d);
    return clamp(fromGround / max(fromEye, vec3(1e-5)), 0., 1.);
}

// The ground's radiance before the air in front of it, chosen so that it displays as its albedo under full daylight, the same
// brightness Minecraft draws the terrain it meets.
vec3 groundShade(vec3 d, float t)
{
    vec3 v = d * t;
    vec3 local = (GroundRotation * vec4(v, 0.)).xyz / GroundScale;
    vec2 rel = local.xz;
    vec3 up = normalize(v - GroundCenter);
    // Blocks per pixel here, stretched where the view grazes the ground.
    float angular = length(rayAt(vec2(.5)) - rayAt(vec2(.5) + vec2(0, 1. / float(ViewSize.y))));
    float pixel = angular * t / GroundScale / max(abs(dot(d, up)), .04);
    // The cell size of the level that covers this point (they double every level, from 8 blocks out to 128).
    float cell = clamp(max(abs(rel.x), abs(rel.y)) / 42., 8., 128.);
    // Cells are squares of one colour; bending the lookup at three fixed sizes turns their stair-step edges into shorelines. The
    // wider bends fade in with distance, where the cells are wider, so nothing swims as the eye moves.
    vec2 at = rel + GroundEye;
    float reach = length(rel);
    vec2 bend = (vec2(densityNoise(vec3(at / 23., 5.)), densityNoise(vec3(at / 23., 13.))) - .5) * 6. + (vec2(densityNoise(vec3(at / 90., 3.)), densityNoise(vec3(at / 90., 11.))) - .5) * 16.;
    bend += (vec2(densityNoise(vec3(at / 380., 7.)), densityNoise(vec3(at / 380., 17.))) - .5) * 70. * smoothstep(250., 700., reach);
    bend += (vec2(densityNoise(vec3(at / 1500., 19.)), densityNoise(vec3(at / 1500., 23.))) - .5) * 260. * smoothstep(900., 2600., reach);
    vec4 g = groundAt(rel + bend, GroundEye);
    // Relief from the height field, sampled at least a cell apart: closer samples see the flat facets between cell centres, which
    // a low sun lights as tiles.
    float e = max(pixel * 1.5, cell);
    float hx = groundAt(rel + vec2(e, 0), GroundEye).a - groundAt(rel - vec2(e, 0), GroundEye).a;
    float hz = groundAt(rel + vec2(0, e), GroundEye).a - groundAt(rel - vec2(0, e), GroundEye).a;
    vec3 n = normalize(transpose(mat3(GroundRotation)) * normalize(vec3(-hx / (2. * e), 1., -hz / (2. * e))));
    vec3 sun = LightCount > 0 ? normalize(BodyData[Lights[0] * 5].xyz - v) : up;
    float cosSun = dot(up, sun);
    float day = smoothstep(-.1, .12, cosSun);
    float relief = mix(1., clamp(max(0., dot(n, sun)) / max(cosSun, .35), .55, 1.35), day);
    vec3 tint = vec3(1);
    if (HasAtmosphere != 0)
    {
        vec3 p = v - AtmoCenter;
        vec3 sunlight = atmoTrans(normalize(p) * max(length(p), AtmoRadius + .0005), sun);
        tint = mix(vec3(1), sunlight / max(max(sunlight.r, sunlight.g), max(sunlight.b, 1e-4)), .65);
    }
    float light = mix(.09, 1., day) * (1. - SurfaceRain * .4);
    // Patches smaller than a cell, at a few sizes, fading out where one pixel covers them.
    vec2 world = rel + GroundEye;
    float patches = 0., scale = 1. / 40., amplitude = .5;
    for (int i = 0; i < 4; i++)
    {
        float keep = 1. - smoothstep(.3, 1., pixel * scale);
        patches += (densityNoise(vec3(world * scale, float(i) * 17.)) - .5) * amplitude * keep;
        scale *= 2.6;
        amplitude *= .65;
    }
    vec3 albedo = max(g.rgb, vec3(0)) * (1. + patches * .6);
    vec3 a = min(albedo * light * relief * tint, vec3(.92));
    return a / (1. - a);
}
