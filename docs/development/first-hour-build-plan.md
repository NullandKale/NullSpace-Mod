# Build plan: planets, fuel and the first hour

The order to build the November 25 designs:

- [planet resources](../design/planet-resources.md);
- [ship fuel and power](../design/ship-fuel-and-power-design.md#fuel-as-a-resource-to-manage-november-25);
- [the first hour](../design/first-hour.md).

Each chunk is built completely, then checked once with one combined set of tests that exercise what it changed, as [the work rules](../../AGENTS.md) ask. The full integration sweep ([`parallel-test.ps1`](../../scripts/test/parallel-test.ps1) with graphics) runs once, after the last chunk, with sources frozen.

## Order

| Chunk | Builds | Needs first |
| --- | --- | --- |
| 1. The difficulty score | One score per planet from type and hops, used by the start menu, ore richness and region danger | Nothing |
| 2. Planet generation | Signature ores with vein size and lift from the score; no plants on airless planets; jungle shore sand; Toxic's biomes; the escape test | Chunk 1 |
| 3. Plants need oxygen | No plant growth without air, in space or on airless planets; plants in rooms with air grow | Nothing; follows 2 so airless planets already have no plants |
| 4. Our mobs | The suited mob types, raw drops for all our mobs, airless spawns with only our mobs, our mobs mixed into breathable planets | Chunk 2, which regenerates the same biome files |
| 5. The machine power model | Idle and in-use draw per block, levels 0 to 8 per machine with helm ceilings, overclocking for Air Supplies and engines, the tether's load and limits, 30-second canister refills in the Air Supply, empty canisters, the countdown on the controller | Nothing; first idle numbers are placeholders |
| 6. The first hour | Supplies placed in the ship, no inventory coal, one start message per start, an initial spawn point on the ship | Chunk 5 (empty canisters and refills) |
| 7. Measure and tune | The effort survey (canister trips to 8 coal per planet type) and tuning the idle numbers toward an hour per 8 coal | Chunks 2, 4, 5 and 6 |
| Integration | The full sweep, then a playtest of C1 to C4 as a new player | All chunks |

**Why this order.**
- **Chunk 1 first.** The score is read by chunks 2 and 7, so it comes before them.
- **Chunks 2 and 4 next to each other.** Both change the planet biome files that [`generate_planet_surfaces.py`](../../scripts/art/generate_planet_surfaces.py) writes, and worldgen changes only reach chunks generated afterwards. Doing them together keeps playtest worlds from mixing old and new planets.
- **Chunk 5 before chunk 6.** The first hour depends on empty canisters and timed refills.
- **Chunk 7 last.** It measures the finished loop, so it waits for everything it measures.

## Chunks

### 1. The difficulty score

- **Score:** type points plus hops from Sol at the starting engine range. Placeholder points: Terra 0, Jungle and Ocean 1, the airless types 2, Lava 3.
- **One place:** the score lives in the model, next to [`GalaxyPlan`](../../src/main/java/com/nullandkale/nullspace/model/galaxy/GalaxyPlan.java), which already has the chart and the hop counts.
- **Readers:**
  - [`StartDifficulty`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/StartDifficulty.java) maps it to Easy through Very hard. A bigger ship still makes a crash easier.
  - [`OreRichness`](../../src/main/java/com/nullandkale/nullspace/worldgen/OreRichness.java) reads it instead of the light-year band. Its full rewrite is chunk 2.
  - Region danger ([`StarSystems.danger`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/StarSystems.java)) becomes the planet's score around a planet, and the hops alone elsewhere.
- **Nebulae, pulsars and black holes** each count as one more hop.
- **Tests:**
  - unit tests for the score and the start difficulty;
  - updated danger tests in [`GalaxyPlanTest`](../../src/test/java/com/nullandkale/nullspace/model/galaxy/GalaxyPlanTest.java);
  - the native encounter and loot tests that read danger.

### 2. Planet generation

- **Signature ores with bigger veins:**
  - A vein's size is part of the ore feature, which every planet of a type shares, while the score differs per planet.
  - So the planets' signature ores use one feature of our own that reads the planet's score and places a vanilla ore vein scaled to it. The number of veins stays Terra's.
  - The other ores stay vanilla-sized.
- **Lift:** follows the score, at half today's 16 blocks per band.
- **Airless vegetation:** removed entirely, glow lichen included.
- **Jungle:** sand added on its shores and under its water.
- **Toxic:** swamp and mangrove terrain with the plants removed, murky water, a yellow-green sky, dripstone caves; copper and lapis ([Toxic](../design/planet-resources.md#toxic)).
- **The escape test:** reads the recipes and each type's ground, ores and mob drops. Built as a native test ([`PlanetEscapeGameTest`](../../src/gametest/java/com/nullandkale/nullspace/worldgen/PlanetEscapeGameTest.java)) so it reads the real recipes and mob drops; a unit test can load neither.
- **Tests:**
  - the escape test, a richness test and the surface pool test;
  - a native visit to each planet type, checking ores and no plants;
  - a graphical look at each type's ground from orbit and on foot. The sky's ground colours come from the biome maps, so they need a fresh look too.

### 3. Plants need oxygen

- **Growth:** random-tick growth, bonemeal and saplings check the air where the plant is.
  - Without air (space, an airless planet, a ship or hab room without air), nothing grows.
  - A room with air grows as normal.
- **Tests:** a native test with a sapling and wheat in a sealed room with air (grows), in the same room vented (does not grow), and outside on an airless planet (does not grow).

### 4. Our mobs

- **New types:** suited zombie, suited zombie villager, suited skeleton, suited stray and suited wither skeleton. Each always wears the suit and has its own loot table: vanilla's drops plus a 50 percent chance of one raw item (raw iron, raw copper, redstone dust, sand or a stick).
- **Stowaways and repair bot:** get the same raw drop in their loot tables.
- **Location salvage:** `AirlessCrews` stops adding salvage by location (removed).
- **Derelict crews:** [`SiteThreats`](../../src/main/java/com/nullandkale/nullspace/worldgen/encounters/SiteThreats.java) uses the new types.
- **Spawn lists:**
  - airless biomes spawn only our mobs;
  - breathable biomes keep vanilla's mobs and add ours at a small share.
- **Old saves:** suited vanilla mobs already standing in a saved world keep working until they despawn or die.
- **Tests:**
  - `AirlessCrewsGameTest` reworked to count raw drops over many kills together (now [`OurMobsGameTest`](../../src/gametest/java/com/nullandkale/nullspace/worldgen/encounters/OurMobsGameTest.java));
  - the site threat and loot budget tests;
  - a graphical look at the new mobs.

### 5. The machine power model

- **Draw:** each machine has an idle and an in-use draw, per [the table](../design/ship-fuel-and-power-design.md#the-machine-power-model).
  - "In use" is read from what the machine is doing: the helm flying, a scanner's screen open, an Air Supply filling rooms or a canister, an engine thrusting, a door moving, a battery charging.
  - [`PowerSystem.allocate`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/PowerSystem.java) sums machines instead of subsystems.
- **Levels:**
  - each machine gets a level of 0 to 8 on its own screen;
  - the helm's level per kind of machine is the ceiling;
  - the priority order stays.
- **Overclocking:** Air Supplies and engines keep today's Air Supply curve, linear to 4 and then half as steep to 8.
- **Tether:** adds its load in space only while in use, and gives no air inside another ship or station, docked included.
- **Canisters:**
  - the Air Supply gets a canister slot and fills a canister in 30 seconds while counting as in use;
  - right-clicking no longer fills instantly;
  - every canister starts empty.
- **The countdown:** fuel time left at the current draw, on the ship controller.
- **Starting point:** the placeholder idle numbers, aiming at about an hour per 8 coal for a small ship.
- **Tests:**
  - [`PowerBusTest`](../../src/test/java/com/nullandkale/nullspace/model/power/PowerBusTest.java) and new unit tests for the per-machine sum, the ceilings and the overclock curve;
  - the native systems tests ([`ShipSystemsGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/systems/ShipSystemsGameTest.java), [`ShipHardwareGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/systems/ShipHardwareGameTest.java), [`EngineeringGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/systems/EngineeringGameTest.java)) and the air balance tests;
  - a native test for canister filling;
  - the [first-hour survey](../../src/gametest/java/com/nullandkale/nullspace/gameplay/start/FirstHourSurveyGameTest.java) rerun, to read the new burn;
  - a graphical look at the machine screens and the controller countdown.

### 6. The first hour

- **Empty inventory.** The player starts at the helm with nothing in their inventory.
- **Placement in the ship** (the [placement table](../design/first-hour.md#placing-things-in-the-ship)):
  - the suit on an armor stand on the bridge;
  - an empty canister in a frame beside it;
  - bread in a chest;
  - the guide on a lectern;
  - the orbit start's tools and cobblestone in a chest in engineering;
  - the crash kit's frames, as today.
- **No inventory coal.**
- **Messages:** one start message per start. The field guide's chat line goes; the failure messages stay.
- **Spawn point:** each start binds the player's respawn to the ship's bed on the bridge, or the spot in front of the helm in a design without one ([the spawn point](../design/first-hour.md#the-spawn-point)).
- **Tests:**
  - [`CrashStartGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/start/CrashStartGameTest.java) and [`SpaceStartGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/start/SpaceStartGameTest.java) updated: placement, the empty inventory, the message, and dying and respawning on the ship;
  - the graphical start tests, with screenshots of the bridge for review.

### 7. Measure and tune

- **Effort survey:** add to [`FirstHourSurveyGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/start/FirstHourSurveyGameTest.java): on each planet type, how many canister trips (2 minutes each, 30-second refills, one or two canisters) it takes to gather 8 coal.
- **Tuning:** tune the idle numbers and record the results in [ship fuel and power](../design/ship-fuel-and-power-design.md#investigation-results-november-25).
- **Tests:** the survey, and only the tests whose numbers change.

## Proposals built into the plan

Claude's proposals. Each stands and gets built unless the owner changes it, now or after a playtest; numbers are placeholders to tune.

| Proposal | Chunk |
| --- | --- |
| [Signature ores](../design/planet-resources.md#signature-ores): Desert gold and copper, Ice diamond and lapis, Lava ancient debris, quartz and gold, Ocean copper, Jungle iron, Barren redstone and emerald, Toxic copper and lapis | 2 |
| [Toxic](../design/planet-resources.md#toxic): swamp and mangrove terrain without plants, murky water, a yellow-green sky, dripstone caves | 2 |
| Raw drop: 50 percent per player kill, one of five raw items; the repair bot always drops one | 4 |
| Idle draws from [the power model table](../design/ship-fuel-and-power-design.md#the-machine-power-model) | 5 |
| [Placement in the ship](../design/first-hour.md#placing-things-in-the-ship) | 6 |
| [Spawn point](../design/first-hour.md#the-spawn-point): the bridge bed, or in front of the helm | 6 |
| [Start messages](../design/first-hour.md#the-start-message): the two drafts | 6 |

## Found during the work

- **Ground colours from orbit follow what the player has seen.** The client learns each biome's colour from the top blocks loaded near the player, so a jungle planet first visited on a beach paints one of its jungle biomes sand-coloured from orbit. This belongs to the ground colour work ([atmosphere and cloud renderer](../design/atmosphere-and-cloud-renderer.md)), not to this plan.

- **Floating crews can block a dock join** (the release check of November 28). An airless wreck's suited crew drifts through vacuum after the player, and one can float into the space a joining ship needs; the join is refused three times and docking falls back to a boarding tunnel, which works. **Done (owner's decision, November 28):** a dock join now moves any mob in its way to just outside the space the ship takes ([`ShipTransfer`](../../src/main/java/com/nullandkale/nullspace/gameplay/travel/ShipTransfer.java)); players are never moved.

## Decided, not in this plan

- Alien plants on airless planets.
- Other mods: convention biome tags, and other mods' creatures on airless planets.

## Record

| Chunk | State |
| --- | --- |
| Design docs | Done (November 25) |
| 1. The difficulty score | Built: `GalaxyPlan.score`, `typePoints` and `hops`; danger is the score capped at 3; the start menu shows it; unit tests pass. Native check pending |
| 2. Planet generation | Done: signature ores, half lift by score, no airless plants, jungle shore sand, Toxic (terrain, dripstone caves, yellow-green atmosphere, copper and lapis). The full parallel graphics run passed (build\parallel-verification\20261125-154627-6f4000); the review screenshots of every type on foot, from high up and from orbit were looked at, and Toxic's ground (mostly mud) and the jungle's shore (two blocks above the sea) were adjusted after them and rechecked |
| 3. Plants need oxygen | Done: random ticks, bone meal and the golden apple tree need air; passed in the full parallel graphics run |
| Test pacing (found in the run) | Done: `TestWaits.eachTick` and hygiene rule 8, after `JourneyGameTest`'s station flow burned its tick budget on an overloaded server; the full run after it passed |
| 4. Our mobs | Built: the five suited types, loot tables for all our mobs (vanilla kin's drops plus the raw pool), airless planets spawn only our mobs, breathable planets mix ours in, location salvage removed; derelict, hab and enemy-gallery crews are the suited types; the escape test reads the real loot tables; the derelict review photographs all five suited types. Done: the full parallel graphics run passed (build\parallel-verification\20261125-195557-0ffff6) and the lineup screenshot shows every suited type in the suit |
| 5. The machine power model | Built: [`MachinePower`](../../src/main/java/com/nullandkale/nullspace/model/power/MachinePower.java) (idle, normal and overclock per kind, levels 0 to 8, the helm's level as the ceiling, the half-slope curve above normal); [`PowerSystem.allocate`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/PowerSystem.java) sums machines, each idle or in use (the helm while flying, an Air Supply while its room is below full or a canister fills, an engine while thrusting, a camera or scanner while viewed, doors while moving); the tether is a load in space only and gives no air inside another vessel; the Air Supply has a canister slot and fills it in 30 seconds; canisters start empty; machine screens set the level and show the helm's limit; the controller shows the fuel time left; `POWER_PER_FUEL_UNIT` is 2, so a small ship idling at 3 power burns 8 coal in about 57 minutes. the native test is [`MachinePowerGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/systems/MachinePowerGameTest.java). Done: the full parallel graphics run (build\parallel-verification61125-204042-127293) failed five tests that asserted the old per-system totals or overflowed the guide page, plus a canister-in-hand bug in the canister test; all fixed in one batch and the four server classes and the guide test passed in focused reruns. The screenshot review moved the helm's limit onto the machine screen's Power row, relabelled the terminal's levels "Most per machine" with draws in its summary, and put the fuel countdown in the controller's status line ("Fuel 3 h 22 min left"); those three graphical classes passed. `LocalMultiplayerTest` (the terminal's reply text) runs in the release check and is left for the integration sweep |
| 6. The first hour | Built: [`StartSupplies`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/StartSupplies.java) places each player's share in the ship (the suit on a stand by the helm, an empty canister in a frame beside it on an airless crash, bread and the guide in the bridge's chest or the guide on a lectern, the orbit start's tools and cobblestone in engineering's chest), with the inventory kit kept only for a player standing where there is no air; no inventory coal; one start message each; [`ShipRespawns.bindStart`](../../src/main/java/com/nullandkale/nullspace/gameplay/crew/ShipRespawns.java) binds the bed nearest the helm or the spot in front of it. The crash kit's frames share the wall search. The field guide's chat line only answers `/nullspace guide`, so it stays. Tests: [`PlacedSupplies`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/start/PlacedSupplies.java) checks placement, the empty inventory and respawning aboard in the crash and orbit start tests; the crash client test photographs the suit. Full parallel graphics run pending |
| Playtest follow-up ([November 25 playtest](../history/playtest-2026-11-25.md)) | Built: half chests settle to single chests after derelict and crash damage ([`ChestPairs`](../../src/main/java/com/nullandkale/nullspace/worldgen/blueprint/ChestPairs.java)); Toxic's signature drops the large copper veins; clocks tell the time on the planets (a clock model override the planet generator keeps in sync); the Air Supply's sound follows its output and the hum goes quiet without power; the Air Supply screen says when the helm holds it back; a supply fills the room or a canister, not both; supplies spread over the rooms and canister frames trimmed to one per exit door; enclosed loose blocks travel with the ship; the low-fuel countdown colours, hum and chime; FTL streaks drawn from the sky's own stars; suit flight at 5 blocks a second and suited crews drifting after the player in vacuum; the air view; `nano`; [the computer review](../design/computer-review.md). Checked: two full parallel graphics runs (build\parallel-verification61126-204314-f6da0f and 20261126-210430-5f4d35) found the sound gallery missing a stand and indexed by position, the docking test reading stale clamps from a shared, fixed-size sound log (the log now numbers its entries and the test reads only its own visit's), an Air Supply's filling and sound read from the overfilled outlet cell (now the whole room, full at 95%), and three of the new tests' own setups; all fixed, and every affected class passed in focused reruns. The air view was invisible (faces in the walls' plane, too faint) and now shows as a haze; the FTL screenshot looks out of a one-block window and cannot show whether the stars streak, so that needs a look in play |
| Playtest follow-up 2 ([November 26 playtest](../history/playtest-2026-11-26.md)) | Built: the tether is the own ship's, in space, never while docked, at 90%, and death by vacuum reads "ran out of air"; an orbit-start canister; the suit's stand by the bridge door facing into the room; orbital stations wrecked (Sol's too); the space wither's nest at least 3 jumps out (`GalaxyPlan.withDistantNest`, which moves features in existing worlds' charts) and features chosen from the star map; jungle temples and three times the dungeons on jungle worlds; the new ship picker (a first-deck cutaway); the derelict start (`DerelictStart`). Checked: two full parallel graphics runs (build\parallel-verification61127-000041-014b85 and 20261127-042232-eec8c7) found tests that expected the old intact stations, the old tether timing and the old Start cycle, a structure check the test server cannot make (it builds worlds without structures), and a slow room-air check that cost the journey test its tick budget (now cached once per air step); all fixed and every affected class passed in focused reruns. Two world-creating client tests run one after the other in one client get stuck behind vanilla's data-pack loading screen; they pass in the parallel runs, where each has its own client |
| 7 | Not started |
| Integration sweep | Not started |
