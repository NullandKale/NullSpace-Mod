uniform vec3 StarEye, StarForward;
uniform float StarFtl, StarParallax, StarTime;
// How far the ship has gone in FTL, in seconds at full speed (TravelVisuals.travel): the jump's envelope added up over time.
uniform float StarTravel;

// The FTL flight through the nearby stars (the live session of November 27): blocks a second at full speed, and how long a moment each star's streak shows.
const float WARP_SPEED = 400.;
const float WARP_EXPOSURE = .08;

// Sparse, fixed points on a world-space lattice: planes every 192 blocks across each axis, a star in some of the 12-block cells of each. Translation,
// including automatic docking, changes their sight lines; neither the player's look direction nor time moves the lattice.
//
// In FTL these same stars are what the ship flies past, TNG style: the eye goes forward through the lattice at the jump's speed (StarTravel), and each star
// is drawn as a streak, the line of where it was seen over the last moment, brightest where it is now. A star ahead comes out of the point the ship is
// heading for, speeds up and sweeps past the side. The ray from each of the eye's places over that moment meets a lattice plane along a straight line, so the
// streak is the distance from the star to that line, worked out exactly: a line, not a row of dots. In FTL a third plane is looked at, planes fade in as they
// come within reach instead of appearing, a few more cells hold a star and nearer stars are brighter, so the field has depth.
vec3 nearbyStars(vec3 d, float angularPixel)
{
    float rush = smoothstep(.2, .85, StarFtl);
    vec3 forward = normalize(StarForward);
    vec3 eye = StarEye + forward * (StarTravel * WARP_SPEED);
    float streak = WARP_SPEED * WARP_EXPOSURE * StarFtl;
    float threshold = mix(.96, .9, rush);
    int layers = rush > 0. ? 3 : 2;
    vec3 sum = vec3(0);
    for (int axis = 0; axis < 3; axis++)
    {
        // Planes seen nearly edge-on are left out, but faded out over a range of angles rather than cut: a hard cut drew a pair of seams across the sky
        // where a plane's stars stopped, plain in FTL when looking across the line of travel (the live session of November 27).
        float edgeOn = smoothstep(.1, .3, abs(d[axis]));
        if (edgeOn <= 0.)
            continue;
        for (int layer = 1; layer <= layers; layer++)
        {
            float plane = floor(eye[axis] / 192.) + (d[axis] > 0. ? float(layer) : float(1 - layer));
            float along = plane * 192. - eye[axis];
            float t = along / d[axis];
            if (t <= 4. || t >= 640.)
                continue;
            float fade = smoothstep(4., 24., t) * (1. - smoothstep(512., 640., t));
            fade *= mix(1., 1. - smoothstep(256., 448., abs(along)), rush) * (layer == 3 ? rush : 1.) * edgeOn;
            // In FTL each plane gives stars where its streaks stay short: a plane across the line of travel ahead of and behind the ship (it is seen face-on there),
            // a plane along it to the sides. Across the line of travel near the side view a plane streaks its stars without end and would draw a band; it gives
            // way to the planes along it over a broad range of angles (35 to 55 degrees from the line of travel), so there is no seam.
            float nearAxis = smoothstep(.57, .82, abs(dot(d, forward)));
            fade *= mix(1., mix(1., nearAxis, forward[axis] * forward[axis]), rush);
            if (fade <= 0.)
                continue;
            vec3 point = eye + d * t;
            vec2 head = (axis == 0 ? point.yz : axis == 1 ? point.xz : point.xy) / 12.;
            // Where the ray met this plane from the eye's earlier places, back along the heading: moving the eye back by s moves the meeting point by s times this.
            vec3 back = d * (forward[axis] / d[axis]) - forward;
            vec2 tail = head + (axis == 0 ? back.yz : axis == 1 ? back.xz : back.xy) * streak / 12.;
            vec2 seg = tail - head;
            float span = dot(seg, seg);
            // A plane seen near edge-on smears its stars into streaks longer than the cells along them can be checked: rather than miss some of their cells
            // (a streak that starts out of nowhere, in a seam), its stars fade out as their streaks grow too long. Other planes fill that part of the sky.
            fade *= 1. - smoothstep(6., 11., sqrt(span));
            if (fade <= 0.)
                continue;
            // The cells along the streak, each checked once (a star sits well inside its cell, so the cells the line crosses are the ones that matter).
            int samples = int(clamp(ceil(sqrt(span) * 2.), 1., 24.));
            vec2 last = vec2(1e9);
            float footprint = angularPixel * t / abs(d[axis]);
            for (int i = 0; i < 24; i++)
            {
                if (i >= samples)
                    break;
                vec2 cell = floor(mix(head, tail, samples == 1 ? 0. : float(i) / float(samples - 1)));
                if (cell == last)
                    continue;
                last = cell;
                vec3 key = vec3(cell, plane * 13. + float(axis) * 997.);
                // Out of FTL a cell has a star or not, as always; as the jump builds the extra stars fade in rather than appear.
                float present = clamp((densityHash(key) - threshold) / mix(1e-4, .01, rush), 0., 1.);
                if (present <= 0.)
                    continue;
                float magnitude = densityHash(key + 31.);
                vec2 at = cell + .25 + .5 * vec2(densityHash(key + 7.), densityHash(key + 19.));
                float u = span > 0. ? clamp(dot(at - head, seg) / span, 0., 1.) : 0.;
                vec2 delta = (head + seg * u - at) * 12.;
                float radius = .09 + .12 * pow(magnitude, 6.);
                float variance = radius * radius + footprint * footprint / 12.;
                float light = exp(-dot(delta, delta) / (2. * variance)) * radius * radius / variance;
                // Brightest where the star is now, fading back along its streak; in FTL nearer stars are brighter.
                light *= (1. - .7 * u) * mix(1., clamp(96. / t, .2, 1.5), rush);
                // A faint colour fringe along the line of travel in FTL: each streak a little red at its front, toward the heading, and a little blue at its back.
                vec3 fringe = mix(vec3(.62, .86, 1.15), vec3(1.2, .8, .66), u);
                vec3 color = vec3(.85, .91, 1.) * mix(vec3(1.), fringe, .7 * rush);
                sum += color * light * (1. + magnitude * 3.) * present * fade;
            }
        }
    }
    return sum;
}
