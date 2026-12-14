# Atmosphere and cloud renderer

Planet skies are drawn by a physically-inspired atmosphere and a volumetric cloud layer, computed on the GPU, replacing Minecraft's sky and clouds wherever the custom planetary view is active. This document explains what the player sees, how the model is parameterized, how the passes fit together, and what is deliberately approximate. The code is [`render/compute`](../../src/client/java/com/nullandkale/nullspace/render/compute) (client), `model/optics/AtmosphereProfile`, `model/space/PlanetSky`, and the shaders under [`shaders/compute`](../../src/client/resources/assets/nullspace/shaders/compute) (`atmosphere_*.comp`, [`atmosphere.glsl`](../../src/client/resources/assets/nullspace/shaders/compute/atmosphere.glsl), [`space.glsl`](../../src/client/resources/assets/nullspace/shaders/compute/space.glsl)). The papers it draws on, and what was taken from each, are under [references](#references); read that when changing the model or evaluating a different technique. The wider renderer is described in [planet computers and rendering](planet-computers-and-rendering.md) and the [compute renderer plan](space-compute-renderer-plan.md).

The implementation is original GLSL and Java, informed by Hillaire's atmosphere factorization and Nubis's cloud modeling and lighting. It does not import either renderer or reproduce all their features.

## What the player sees

- Skies have wavelength-dependent extinction, Rayleigh and Mie scattering, absorption, a multiple-scattering approximation, and the planet's own shadow. A low sun travels through more air and reddens naturally. The solar disk stays bright through clear air.
- Stars fade through atmospheric twilight and return above the atmosphere. In airless views (space, airless moons) stars are always visible.
- Below the horizon and past the loaded terrain lies the planet's own land, in its biomes' colours, seen through the air. From high up it reads as a satellite view; on the ground it is the strip where the terrain runs out. See [the ground past the loaded terrain](#the-ground-past-the-loaded-terrain).
- Clouds are bounded spherical layers of quantized cells, which keeps the blocky Minecraft look, with coherent coverage noise, wind, sunlight attenuation, self-shadowing and diffuse light from the sky. Rain increases coverage and thickness toward a full overcast, and thunder darkens the cloud interiors. The sun and stars are *transmitted through* the cloud density instead of being painted over a gray overlay, so an opaque cloud hides the sun.
- Above, inside and below a cloud layer use the same density field. Coverage varies at several sizes (fronts, systems, patches), and the cells are blocky only near the eye: farther away the same cells are smooth with finer detail, so the grid does not show from high up or from space.
- A planet seen from space is coloured by its own world's biomes when it has a surface ([planets from space](#planets-from-space)).

Settings are in **Video Settings > Space Graphics** and are local to the client. **Clear-weather clouds** toggles dry-weather clouds only: rain and thunder always bring clouds. **Cloud quality** sets 16 to 64 integration steps (Fast, Balanced and High use 24, 48 and 64). Turning clouds off keeps the atmosphere. **Planet space skies** restores Minecraft's native planet sky entirely.

## The model and its units

An [`AtmosphereProfile`](../../src/main/java/com/nullandkale/nullspace/model/optics/AtmosphereProfile.java) holds the planet radius, atmosphere height, RGB Rayleigh scattering, Mie scattering, RGB absorption, two density scale heights, ground albedo and cloud coverage. It rejects out-of-range values, so a corrupt definition cannot reach the GPU.

Everything is measured in *simulation scene units*, not in the far-off storage coordinates where ship chunks sit. The default profile (`AtmosphereProfile.temperate`) maps one atmosphere height to 100 km of optical distance, scaling the coefficients by `100 / height`, with Rayleigh and Mie scale heights at 8% and 1.2% of the shell height. That compresses a recognizable atmosphere around the game's small planets, and does not claim that a Minecraft block is a kilometre. Cloud base and top sit at 24% and 52% of the shell height, with cells 4.5% of it, exaggerated so the clouds are visible and traversable.

Celestial bodies can carry an optional `optics` compound in their space definition. The codec validates it, including agreement with the body's radius and atmosphere height, and old definitions use the temperate defaults, so no save migration is needed. The profile and planet center travel separately from the list of opaque bodies, so removing the standing planet's mesh from the sky does not discard its optics. An optical atmosphere is separate from whether the world's air is *breathable*.

## Flat terrain and altitude

Surface terrain is a flat Minecraft dimension, but the sky is the sky of a sphere. Getting the join wrong produced a real bug: a camera far from the world origin was treated as a point on a tangent plane, which put it hundreds of units above the sphere, outside the atmosphere. Daylight went black, stars appeared at noon and rain clouds vanished, all from one coordinate error.

The rule now is that on an atmospheric surface, **celestial position and altitude depend on the camera's native Minecraft Y only**. Walking across the dimension never climbs off the planet. 512 blocks above Y=65 span one atmosphere height, so the default cloud layer sits around Y=188 to 331, and aerial-perspective distances use the same conversion. Cloud coverage is anchored to native horizontal coordinates through the inverse surface rotation with the same scale and a slow wind. The planet's day rotation does not drag the cloud field across the ground, and changing position still changes the clouds nearby. Airless surfaces use the flat celestial frame too.

## The ground past the loaded terrain

The sky's planet is a sphere, and below its horizon, past the edge of the loaded chunks, it used to draw nothing: black with a little haze. From the build limit that band is about a third of the screen. The ground there is now a sphere under the eye at the height the terrain ends at, coloured from the world's own terrain noise. It has no heights you can see in outline (no mountains on the horizon), which is where it stops short of a distant-terrain mod.

- **Sampling.** [`GroundMaps`](../../src/main/java/com/nullandkale/nullspace/gameplay/scene/GroundMaps.java) samples, on a background thread and without generating a chunk, the biome at the surface and the surface height estimate the world's aquifers use (`chunk_surface_level`). It sends a player on a planet nested square grids of 96 × 96 cells around them, 8 to 128 blocks per cell, as many as the horizon reaches from their height (two on the ground, all five from the build limit) ([`GroundGrid`](../../src/main/java/com/nullandkale/nullspace/model/space/GroundGrid.java)), each moved in steps of an eighth of its width. In a world whose seas are ocean and river biomes, as Terra's are, the biome decides what is sea, because the height estimate reads a few blocks low.
- **Colour.** [`GroundPalette`](../../src/client/java/com/nullandkale/nullspace/render/compute/GroundPalette.java) learns each biome's colour from the top blocks of the terrain the client has loaded: each block's own top-face texture, averaged as mipmaps average far terrain, made linear and tinted as the world tints it, so the land past the edge matches the land before it. A biome not seen yet gets the texture of the block its name suggests (sand, snow, stone, terracotta, grass or leaves under its own tint). Seas take the world's fluid: water, lava or ice.
- **Drawing.** [`GroundTextures`](../../src/client/java/com/nullandkale/nullspace/render/compute/GroundTextures.java) uploads the grids, and [`ground.glsl`](../../src/client/resources/assets/nullspace/shaders/compute/ground.glsl) draws the sphere in the surface pass. It lights the ground by the sun through the air, shades relief from the heights, and bends lookups so cell edges read as shorelines. It is chosen to display at its albedo in full daylight, the brightness Minecraft draws the terrain it meets, and is seen through the sky table's air. From the cloud base up, rays to the ground cross the clouds, so they are marched per pixel instead. Well below the ground level the band is dark, as Minecraft's lower sky is.
- **The seam.** [`PlanetChunkFogMixin`](../../src/client/java/com/nullandkale/nullspace/core/mixin/client/PlanetChunkFogMixin.java) turns off Minecraft's chunk-edge fog, which faded far terrain into a pale biome colour. The composite ([`compute_volume.fsh`](../../src/client/resources/assets/nullspace/shaders/core/compute_volume.fsh)) instead fades far terrain over about the last chunk into what the sky drew behind it at the same pixel, measured across the ground like Minecraft's own fog. The patched water and glass shaders ([`NativeVolumeShader`](../../src/main/java/com/nullandkale/nullspace/model/optics/NativeVolumeShader.java)) do the same. `-Dnullspace.fog.vanilla=true` restores Minecraft's fog for comparison.

## Planets from space

Each planet with a surface has one map of its world: 384 × 384 texels in the azimuthal equidistant projection around block 0, 0, about 209 blocks per texel. A block `r` blocks from the origin lies `r / 12800` radians from the map's pole, the same scale the sky uses for altitude. The map is sampled once per world in the background (about 7 seconds for Terra) and kept in the save under `nullspace/planet_maps`. A client asks for the map of each planet it draws large enough to show it, and the ground past the terrain uses the same map past its grids when the client has it. A sampling job for a world that has stopped is dropped.

[`space.glsl`](../../src/client/resources/assets/nullspace/shaders/compute/space.glsl) colours the planet from the map, bends the lookup so square texels read as coastlines, and tilts the light by the map's heights. Towards the map's antipode, where the projection squeezes the whole edge of the disk into a point, it hands over to shapes from noise. A planet without a map is drawn from warped noise at many sizes, so no single size of blob repeats across it.

From far outside, the air's light is scaled to the light the planet's surface gets in that pass. The air was lit about ten times brighter and washed the land white. It returns to full strength approaching the top of the air, so the sky does not jump when a ship flies in.

## GPU passes

| Pass | Size | Recomputed when |
| --- | --- | --- |
| Transmittance | 256 × 64 RGBA16F | The profile or shader changes; shared by all views |
| Multiple scattering | 32 × 32 RGBA16F | Same; includes isotropic higher orders and a ground-bounce approximation |
| Sky view (radiance and RGB transmission) | Two 256 × 128 RGBA16F images per view | Position, illumination, weather, cloud settings or cloud animation time changes |
| Native aerial perspective | The existing 24-slice volume-prefix atlas | The actual native opaque depth and current view |

The shared table cache keeps at most four profiles (about 544 KiB). Each viewport adds 512 KiB for its sky images. Camera rotation reuses the sky lookup, so a still camera costs almost nothing. Planet positions and eye offsets are subtracted in double precision before upload, because the coordinates involved are large.

- *Transmittance* integrates exponential density with quadratic spacing near the observer.
- *Multiple scattering* integrates unit solar illumination over 24 directions and estimates the later orders with a bounded geometric series.
- *Sky view* integrates atmosphere and clouds together. It splits rays at the cloud-layer boundaries so a long horizon ray cannot step over the whole layer. Lookups concentrate angular resolution near the horizon and interpolate radiance and transmission separately. Outside an atmosphere, rays that hit the shell integrate directly, so a small planet's limb is not lost in the angular lookup. From inside it, rays that hit a body (above all the planet below a ship coming down to land) also integrate directly, to the body or, for a body below the horizon, to the ground with nothing of the body coming through: the sky table holds no light through the ground and drew the planet as its own coarse haze, blocks and a jagged edge close up (the live session of November 27, aliasing at the end of a landing, only on worlds with air). Only open sky reads the table. The volume pass adds air in front of native geometry from the opaque depth, which also holds the bodies the surface pass drew; a body counts as covered only when the depth is at least 2% nearer than the traced hit, beyond the depth buffer's precision far off. Within 0.01% a planet with air counted as geometry in front of itself on bands of rows where the rounding fell short and got its air twice: bright lines across it, flickering, and its whole face greyed close up (the live session of November 27, found with the opt-in review [`PlanetApproachReviewClientGameTest`](../../src/review/java/com/nullandkale/nullspace/gameplay/navigation/PlanetApproachReviewClientGameTest.java), `-Dnullspace.review.approach=true`, which photographs the pilot's ship camera on the way in to Terra, two frames at each height, then with each part of the rendering turned off in turn and one column of the surface pass written out). Planets' surfaces are lit with the star's light as the air takes it, mostly white with 15% of the catalog colour (the colour is the look of its disk); lit by the raw colour, Sol's orange, green and blue ground got a fifth of the light. From far outside the air only the clear air's light is brought down to the surface's light (`AirLightScale`); the clouds keep theirs, which scaled with the air went grey against the land. Both showed once the doubled air above no longer brightened everything (the same session). Minecraft's own cloud layer is never drawn in space ([`PlanetCloudMixin`](../../src/client/java/com/nullandkale/nullspace/core/mixin/client/PlanetCloudMixin.java)); it was, and its grey boxes, invisible against black space, showed as a grid of dark squares over the whole planet once a landing approach filled the window with it (the same session). The planet that looks biggest has its air integrated in full; every other planet's air (a shell volume whose density falls away with height) is drawn per pixel in the surface pass (`otherAir` in [`space.glsl`](../../src/client/resources/assets/nullspace/shaders/compute/space.glsl)), lit and thinned as the volume pass lit it, with the planet's own shadow on its night side. In the quarter-resolution volume pass, where it was until the same session, distant planets' air looked coarse and flickered while the camera turned.

Sky radiance, the sun and cloud transport are combined in linear HDR before the existing display conversion. Terrain and glass use depth-limited aerial perspective through the existing optical-prefix interface, and sky pixels skip that extra segment so the atmosphere is never applied twice. Celestial hits are likewise processed once.

### Cooperating with Minecraft

[`PlanetSkyMixin`](../../src/client/java/com/nullandkale/nullspace/core/mixin/client/PlanetSkyMixin.java) suppresses the native sky when the custom view is ready. [`PlanetFogMixin`](../../src/client/java/com/nullandkale/nullspace/core/mixin/client/PlanetFogMixin.java) suppresses native environmental and rain haze but keeps the fog that is gameplay: underwater, lava and powder-snow fog, blindness, darkness and boss fog. Chunk-distance fading is replaced by the fade into the ground past the terrain ([the seam](#the-ground-past-the-loaded-terrain)). [`PlanetCloudMixin`](../../src/client/java/com/nullandkale/nullspace/core/mixin/client/PlanetCloudMixin.java) suppresses native clouds through both the normal and order-independent-transparency draw paths, and only while the custom view is ready. Minecraft's weather state, timers and precipitation are untouched. The renderer reads the state and does not simulate weather.

### One path, every view

The same compute path draws the main sky, independent terrain cameras, monitors and external ship views. Live weather is applied only when the viewed dimension is the client's own dimension, so a monitor showing another planet does not inherit local rain. Each view owns its images and history, and a change to profiles or cloud settings invalidates the history. No normal frame reads GPU images back to the CPU.

All seven compute programs reload as one candidate set (**F3+T**), so a compile failure in any atmosphere pass leaves the previous working set in place. Allocation failures, closing, dimension disconnect and shutdown release the images, and the OpenGL state scope covers their bindings. GPU reports list `atmosphere_ms` separately from celestial surfaces and volumes.

## Deliberate approximations

- A compact Hillaire-style solver, not a port. Multiple scattering is isotropic. There is no fitted twilight model, spectral integration, refraction or polarization.
- One dominant planetary atmosphere gets the detailed solver per view. Other distant shells use a bounded approximation, and overlapping detailed atmospheres are not supported.
- Atmosphere and clouds are lit by the primary emissive star. Secondary stars are drawn but do not add scattering.
- Clouds do not cast shadows onto Minecraft's terrain lighting. Native block and sky light stay Minecraft's.
- Terrain and glass use scalar transmission with RGB in-scattering, and sky transport uses RGB transmission. This is not a general spectral solver for interleaved media.
- Cloud coverage is procedural and anchored in simulation space, with bounded wind. Flat terrain remains a tangent patch rather than spherical terrain.
- The ground past the loaded terrain has colour and shading but no outline: hills and mountains beyond the render distance do not stand up against the sky. Its heights are the noise's estimate, a few blocks off.
- Minecraft's land masses are a few thousand blocks across, small against a planet 80,000 blocks around, so a planet map seen from space shows many small islands and continents rather than a few great ones.
- The surface frame turns with the time of day while a planet in space does not, so the spot under a landing site is not kept facing the same way in both views.
- Sky rays from inside a cloud layer still read clouds from the 256 × 128 sky table, which smears nearby cells.
- Artistic solar exposure and twilight star-visibility controls remain, now fading with altitude, and star-disk colors are adapted toward a neutral white point so Sol's orange artwork does not make noon skies sepia. Star fields and disk colors are not photometrically calibrated.

These limits keep the renderer compatible with the existing scene model and OpenGL 4.3 compute pipeline.

## How it was checked

- [`GroundGridTest`](../../src/test/java/com/nullandkale/nullspace/model/space/GroundGridTest.java): the grids nest and reach past the horizon from the build limit, move only in whole steps, and the planet projection round-trips. [`GroundHorizonClientGameTest`](../../src/review/java/com/nullandkale/nullspace/render/compute/GroundHorizonClientGameTest.java) (opt-in with `-Dnullspace.review.ground=true`, about a minute and a half) photographs a generated Terra by a village from the ground, 150, 200 and the build limit, with and without clouds, at sunset and from space, and checks the band below the horizon from the build limit is lit.
- [`AtmosphereProfileTest`](../../src/test/java/com/nullandkale/nullspace/model/optics/AtmosphereProfileTest.java): density decay, horizon reddening, planetary shadow, high-altitude sunlight, unit scaling, convergence, validation and serialization. [`SpaceDefinitionTest`](../../src/test/java/com/nullandkale/nullspace/model/space/SpaceDefinitionTest.java): optional optics, old definitions, airless bodies and mismatches.
- [`AtmosphereClientGameTest`](../../src/gametest/java/com/nullandkale/nullspace/render/compute/AtmosphereClientGameTest.java) runs the real GL passes. It compares 25 transmittance-table locations against an independent 8,192-step double-precision integral (the measured maximum error was 0.0005), and checks lookup reuse, shared tables, altitude invalidation, bounded transport, storm extinction, night darkness, airless invariance, native-depth aerial perspective, no double scattering, and failed reloads of each pass.
- The graphical suite writes a 16-tile reference atlas (clear noon, low sun, sunset, two twilight phases, midnight, clouds, rain, thunder, inside and above storm clouds, sunset clouds, an orbital limb, alternate scattering, airless daylight, high-altitude twilight) and a metrics file. Native terrain and glass are captured under clear and thunderstorm skies at a position far from the origin, because the origin hid the coordinate bug above. These are GPU renders, not external art.

On the development laptop GPU (RTX 3070 Laptop), at 960 × 540 in the native terrain scene, the atmosphere pass measured a p95 of 1.6 ms on frames where it changed, celestial surfaces 0.6 ms and volumes 1.5 ms. A populated space scene at 640 × 360 had volume integration around 7 ms median, above the original 4 ms tuning target. The views together use about 76 MiB of GPU memory. These are separate asynchronous pass timings, not frame times.

Retained images: [16-scene reference sheet](../images/atmosphere-cloud-reference.png), [native terrain and glass](../images/atmosphere-native-terrain-glass.png), [native thunderstorm](../images/atmosphere-native-thunderstorm.png).

## References

### Why a physical model at all

The first planetary sky was a blue gradient with an exponential fade and a gray blend for rain. That cannot give a consistent sunset: the sky color, the cloud lighting and the sun disk each follow their own rule, so recoloring one leaves the others wrong. NullSpace has several planets with different atmospheres, and players view them from the ground, from orbit, and through ship monitors. A single scattering model, shared by sky, clouds and distant views, gives all of those the same answer from the same parameters, and makes a different planet a matter of changing numbers.

### The references

| Work | Where | Used for |
| --- | --- | --- |
| Sébastien Hillaire, **A Scalable and Production Ready Sky and Atmosphere Rendering Technique** | EGSR 2020 paper, SIGGRAPH 2020 course. [Paper](https://diglib.eg.org/items/8a3e5350-18b3-46bd-9274-3add5af88c75), [slides](https://blog.selfshadow.com/publications/s2020-shading-course/), [implementation](https://github.com/sebh/UnrealEngineSkyAtmosphere) | The atmosphere foundation. Its factorization into small lookup tables, a multiple-scattering approximation and a per-view sky table works from the ground to space and with a changeable composition |
| Andrew Schneider, **Nubis: Authoring Real-Time Volumetric Cloudscapes with the Decima Engine** | SIGGRAPH 2017 Advances in Real-Time Rendering course. [Materials](https://advances.realtimerendering.com/s2017/index.html) | Cloud modeling and lighting: layered density, coverage and type fields, noise, and sunlight attenuation with self-shadowing |
| Andrew Schneider, **Nubis, Evolved** | SIGGRAPH 2022 Advances in Real-Time Rendering course. [Materials](https://advances.realtimerendering.com/s2022/index.html) | Guidance on close clouds, flying through them and fast motion, relevant to ship and remote cameras |
| Wilkie and colleagues, **A Fitted Radiance and Attenuation Model for Realistic Atmospheres** | SIGGRAPH 2021, ACM TOG 40(4), DOI 10.1145/3450626.3459758. [Paper and images](https://cgg.mff.cuni.cz/publications/skymodel-2021/) | An appearance reference for twilight and altitude. Not implemented: a fitted terrestrial model is a different tradeoff from a configurable planetary solver |
| Bruneton and Neyret, **Precomputed Atmospheric Scattering** | EGSR 2008. [Documented implementation](https://ebruneton.github.io/precomputed_atmospheric_scattering/) | A validation reference: its documented implementation provides density profiles, ozone and CPU reference images to compare against |
| Hillaire, **Physically Based Sky, Atmosphere & Cloud Rendering in Frostbite** | SIGGRAPH 2016 course. [Notes](https://media.contentapi.ea.com/content/dam/eacom/frostbite/files/s2016-pbs-frostbite-sky-clouds-new.pdf) | How a sky, clouds and celestial bodies share one system |

The adaptation to Minecraft (compressed units, quantized cloud cells, flat terrain under a spherical sky) is this project's own. The papers do not prescribe it.

### What was adopted, and what was left out

Adopted: Hillaire's lookup-table structure and sky view; Nubis-style bounded layers with coverage fields and lighting; Bruneton's approach as a numerical check (the GPU transmittance table is compared against an independent double-precision integral).

Left out on purpose:

- **Spectral integration, refraction and polarization.** RGB with isotropic multiple scattering is adequate for the look, and spectral work would cost frame time on every viewport.
- **Wilkie's fitted model.** It targets Earth. The game needs different planets.
- **Full multi-star scattering and overlapping atmospheres.** One dominant atmosphere per view keeps the lookup tables small and shareable.
- **Cloud shadows on terrain.** Minecraft's lighting is separate and tied to its own light engine.
- **Replacing weather.** Minecraft's rain and thunder state drives cloud coverage and thickness, but timers and precipitation stay vanilla.

The nebula volume integration that already existed was not reused for clouds. Its distance and sample assumptions differ from a planetary shell. Nebulae and clouds share math and resources where that is natural but keep their own sampling and bounds.

### Acceptance criteria that shaped the tests

These were written before the renderer and are still the questions to ask of a change:

- Stars vanish in bright atmospheric daylight, emerge smoothly at twilight, and remain in space.
- Clouds track the sun's lighting and occlusion, and an opaque cloud hides the sun.
- Sunrise and sunset vary continuously, with no jump at the horizon crossing.
- Moving cameras show no jitter, trails, or history from another viewport.
- The result holds through native terrain, glass and ship monitors, and not only in an isolated sky fixture.
- It holds from the ground, above the clouds and outside the atmosphere, in clear, overcast and storm weather, on Terra, an airless moon and a planet with different scattering.

Published timings from other engines are not a performance guarantee here. Budgets must be measured on the actual GPU for atmosphere updates, cloud integration and several simultaneous viewports.
