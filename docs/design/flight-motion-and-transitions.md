# Flight direction, stars and arrivals

A ship flies through space but its cabin is a fixed, upright room, and the player walks around inside it. This document explains how the game decides which way is forward, how the sky shows motion, and how the screen changes between places. It covers [`model/flight`](../../src/main/java/com/nullandkale/nullspace/model/flight) ([`ShipHeading`](../../src/main/java/com/nullandkale/nullspace/model/flight/ShipHeading.java), [`FlightDynamics`](../../src/main/java/com/nullandkale/nullspace/model/flight/FlightDynamics.java), [`TransitFade`](../../src/main/java/com/nullandkale/nullspace/model/flight/TransitFade.java), [`TravelVisuals`](../../src/main/java/com/nullandkale/nullspace/model/flight/TravelVisuals.java)), the star shader, and the boarding view conversion.

![Actual GPU star-motion comparison](../images/flight-star-motion.png)

*Top row: stationary and translated views. Bottom row: looking along the FTL axis and looking perpendicular to it. The comparison tone-maps raw GPU radiance captures for inspection.*

## Which way is forward

Players build ships from blocks, and place the Ship Controller wherever it fits. If forward were defined by the controller, moving it to a side wall would silently rotate every control. So **the engines define the bow** ([`ShipHeading`](../../src/main/java/com/nullandkale/nullspace/model/flight/ShipHeading.java)).

- Each connected engine has an exhaust facing. The bow is the direction *opposite* the largest group of exhausts that share a horizontal direction.
- All connected engines count, including switched-off ones, so toggling machinery never changes steering.
- If two directions tie, the bow is chosen in a fixed order (north, south, east, west). Block iteration order can never flip the controls.
- A ship with no engines falls back to north.

Controller Details shows the resulting bow direction, and the pilot camera starts behind that same bow. The server sends the bow with each ship's scene entry so that every client agrees with it.

The way a ship accelerates, turns and stops is arcade-style today; a physical model is designed in [flight physics](flight-physics.md).

## Orientation in space

A ship has a yaw, pitch and roll in the space simulation ([`FlightDynamics`](../../src/main/java/com/nullandkale/nullspace/model/flight/FlightDynamics.java)). That is the *rendered* orientation of the whole ship relative to the stars. Crew inside always keep an upright physical cabin; the sky moves around the windows, not the floor.

Arriving in a new region gives the ship a fresh random orientation and altitude ([`Jumps.randomizeArrival`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/Jumps.java)): so does investigating a signal and launching from a planet into space. Resuming a paused journey keeps the orientation. The reason is practical: a fixed compass heading would put every arrival looking at the same patch of sky, and different ships arriving at the same place would line up.

Arrival positions come from a spiral of 160-block cells (`Jumps.arrivalOrigin`). The first cell with no other ship within 160 blocks and no planet within its radius is used, so arriving ships do not overlap, and arrival near a crowded station falls through to the next free cell.

## What the sky shows

- **Distant stars** are always present in space.
- **Nearby glints** are a sparse extra layer with real parallax, so motion is visible when the ship moves, including during docking approaches. They stay still when the ship and camera are still. The layer is drawn only in the space dimension and not in a planet's sky (`StarParallax` in the compute shader).
- **FTL streaks** radiate from the *forward* direction of the ship (the bow, rotated by the ship's orientation) toward the rear. Turning the camera sideways shows sideways streaks, because the streaks belong to the world and are not attached to the screen. **One layer of stars, flown through** (since the live session of November 27, after a separate streak layer read as "two types", the sky's own stars stretched in place read as the ship going backward, and a procedural layer of rushing stars read as a tunnel of replacements). The sky has two kinds of stars: the distant field (`fieldStars` in [`space.glsl`](../../src/client/resources/assets/nullspace/shaders/compute/space.glsl)), too far ever to move, and the nearby stars (`nearbyStars` in [`stars.glsl`](../../src/client/resources/assets/nullspace/shaders/compute/stars.glsl)), real points within about 600 blocks that shift as the ship moves. In FTL the distant field fades out and the ship flies through the nearby stars: the eye goes forward through them at 400 blocks a second at full speed, by the distance the jump has gone ([`TravelVisuals.travel`](../../src/main/java/com/nullandkale/nullspace/model/flight/TravelVisuals.java), the envelope below added up, so everyone aboard sees the same stars at the same moment). Each star is drawn as a streak, the line of where it was seen over the last 0.08 seconds, brightest where it is now; the ray from each of the eye's places meets a lattice plane along a straight line, so the streak is worked out exactly and is a line, not a row of dots. Stars ahead come out of the point the ship is heading for, speed up and sweep past the sides, with real perspective: their distances differ, so do their speeds, streak lengths and brightness. In FTL a third plane of stars is looked at, planes fade in as they come within reach, a few more cells hold a star (they fade in with the jump) and nearer stars are brighter. Out of FTL the nearby stars look exactly as before. The nearby stars lie on planes across the three axes; a plane seen near edge-on, or one across the line of travel seen from the side, smears its stars into streaks too long to draw, and a hard cut there drew a pair of seams in the side view (the same session). So planes fade by angle instead of being cut: in FTL a plane across the line of travel gives the stars ahead and behind, the planes along it give those to the sides, and they hand over between 35 and 55 degrees from the line of travel. The jump is a **warp bubble** opening and closing (the owner's picture, the live session of November 27), and the stars, the jolt and the flash keep one schedule ([`TravelVisuals`](../../src/main/java/com/nullandkale/nullspace/model/flight/TravelVisuals.java)). The ship turns and gathers speed in its three-second run-up ([`JumpSpool`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/JumpSpool.java)) with the sky still; the bubble opens with the jolt and the flash, and the stars start to move then, gathering full speed over two and a half seconds. They run at full speed for the whole journey. At arrival (or at a signal) the bubble closes with the jolt and the flash, and the stars slow to a stop over two and a half seconds in the sky the ship arrived in, while the distant stars come back ([`SceneService`](../../src/main/java/com/nullandkale/nullspace/gameplay/scene/SceneService.java) sends the slowing for that long after the bubble closed). The server sends the time from the jump and the time to arrival to the tick (`JourneyService.secondsLeft`), so the bubble closes as the countdown ends. In FTL each streak has a faint colour fringe along the line of travel: a little red at its front, toward the heading, a little blue at its back. The nearby glints fade out as the streaks come in.

The visuals are cosmetic. They never change journey duration, fuel charges or the destination the player chose. Landing remains the explicit **Land** action after arrival.

## Moving between places on screen

Changing region or dimension needs the client to discard one scene and load another.

- **The run-up to FTL.** Entering or resuming FTL, the ship first turns its bow to the destination (its planet when it is in this system and in the sky, otherwise the way to its star), easing into the turn and out of it, then gathers speed along it for three seconds with its engines firing, and jumps at speed ([`JumpSpool`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/JumpSpool.java)). A ship outside space, or with something in its way ahead, jumps where it is. Arriving and reaching a signal have no run-up.
- **A jump in space** (entering FTL, visiting a signal, resuming, arriving) moves nobody: only the ship's region and the sky change. It has no screen and waits for no client. A flash ([`JumpFlash`](../../src/main/java/com/nullandkale/nullspace/model/flight/JumpFlash.java)) rises in 0.08 seconds, holds while the new sky loads (at most half a second from the start) and fades over 0.6 seconds; the crew keep moving through it.

Launching, landing and boarding move players and blocks, and keep a fade ([`TransitFade`](../../src/main/java/com/nullandkale/nullspace/model/flight/TransitFade.java)):

- Dimension transfers fade out over **0.4 seconds**, switch, and fade back in once the destination is ready.
- A docked hull joining its berth, or separating from it, moves its crew with the same fade; crossing between joined hulls is a walk with no fade (see [docking](space-encounters-and-docking.md#two-hulls-one-walk)).
- Walking through the door of a dock whose hulls stand apart (boarding) uses a shorter **0.12-second** fade.
- The curve is a smoothstep from the clock, not from frames or loading time, so it looks the same on a slow load.
- Physical transfers also wait for the player's terrain section to be compiled before revealing, and the existing scene readiness and arrival acknowledgements still protect loading (see [independent ship actions](independent-ship-actions.md)).

## Docking without power

A captured tunnel stays usable if either ship loses power. **Undock** needs controls, engine power and fuel on the *departing* ship ([`NavigationService.propulsion`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/NavigationService.java)); the ship it was docked to may be dead or unpowered throughout. A ship with no propulsion of its own gets an explicit message instead of starting departure. Crew and tunnel clearance checks still apply, and the doors seal before backing away.

## Looking through a docking port

Two joined vessels share an orientation, so walking across needs no conversion. Two docked ships whose hulls stand apart have different orientations in space. When a passenger steps through such a port, [`BoardingView.between`](../../src/main/java/com/nullandkale/nullspace/model/docking/BoardingView.java) converts their look direction from the source ship's frame into the destination ship's frame. Walking forward through opposing ports leaves the player looking into the receiving cabin, while deliberate sideways looks and head tilt are kept. The return trip uses the same conversion, and the saved reconnect target stores the corrected angles, so logging out in the middle of boarding is safe.

## Where this is tested

Pure unit tests cover heading selection, tie-breaking, fade timing and the FTL ramp ([`ShipHeadingTest`](../../src/test/java/com/nullandkale/nullspace/model/flight/ShipHeadingTest.java), [`TransitFadeTest`](../../src/test/java/com/nullandkale/nullspace/model/flight/TransitFadeTest.java), [`TravelVisualsTest`](../../src/test/java/com/nullandkale/nullspace/model/flight/TravelVisualsTest.java)). Native tests cover every ship template's bow, orientation over a jump, powerless-target undocking, and refusing to depart without the departing ship's own power. A real-GPU test compares stationary, translated, forward-FTL and side-view renders and checks that FTL animates between frames. The graphical navigation journeys exercise investigating, resuming, landing and launch.
