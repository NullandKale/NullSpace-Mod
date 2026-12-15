# Habs

Status, December 8: **the shells, layouts, rooms, powered doors, depth ramp, stock, logs, trees, Station Core registration and natural surface placement are built, and so are the controller, player-made habs, and the turrets and green fluid by floor.** On December 7 the owner decided the controller is the Station Core, with the tree on its Ship Systems page, and that players make habs from a dungeon's sapling ([habs and what space is for](habs-and-rewards.md#the-hab-controller)). What a hab is for in the game's loops, and the rewards it gives, is in [habs and what space is for](habs-and-rewards.md#habs); this page is the hab itself: its story, how one is generated, its rooms and how it is reviewed. The work is split in [the work plan](rewards-work-plan.md#track-b-habs).

**Decided** marks what the owner decided. On November 17, after reviewing the first furnishing pass, the owner decided that layouts need variety (hub clusters, rooms that open into each other and shorter corridors as options chosen by the seed) and that hab rooms need their own designs, not station rooms with a new colour; the owner accepted the story below, the build order, a toned-down dormitory, the chapel and apiary, and a mine head that digs a real cave. Everything else on this page is a reading of those decisions that I chose so the hab could be built and looked at; the points still open are under [open points](#open-points).

## What a hab is

**Decided.** A hab is a station in the ground. Floor 1 is at the surface and the hab goes down from there; it is basically an inverted station. Generated habs are dungeons with good loot, harder than a station of the same size, and each holds one golden apple tree on its deepest floor.

## The story

**Decided.** The question is why anyone lives on a planet with no air. The answer in this game's own terms is **the ship loop**: a ship cannot carry unlimited fuel, food and parts ([ship fuel and power](ship-fuel-and-power-design.md)), and the planets hold what ships need (copper, iron, the green gems, ancient debris on lava worlds). So a hab is a **ground outpost of the manufacturers' exploration**: a crew stays on a planet to mine it, grow food, refit and refuel the ships that pass, and hold the claim. They are not settlers who love the place; they are **a mining and supply crew who ended up living there**, which is why a hab has family quarters and a chapel next to a foundry.

**Why it goes down, and which end is oldest.** On an airless world the surface is the enemy: no air, cold or heat, radiation. Rock is shielding, and depth is steady temperature, water and the ore seam. So the crew **started at the bottom**: they dug a shaft to a warm, wet cavern, put in the **grove first** (the tree is what let them stay), and **built upward** as the outpost grew. The **deepest floor is the oldest**, and the **lobby at the surface is the newest part**, added last when ships began to call and a door and an airlock were needed.

**Why it is a dungeon now.** The outpost failed: the seam ran out, supply stopped, or what they dug into at the bottom broke through (the green fluid leaks of [layer 3](habs-and-rewards.md#how-a-hab-or-station-defends-itself) come from below, not from the ceiling). The sealed place held, and things moved in. Danger and reward rise with depth because the oldest rooms are the founders' own: the richest, the most worn and the nearest to what went wrong, which matches the [danger ramp](habs-and-rewards.md#how-a-hab-or-station-defends-itself).

**A station is a different story.** A station served ship traffic and was staffed in shifts; a hab is where the crew **lived**. Hab rooms show it: personal things, family-sized spaces, a shrine, a vegetable plot, next to the working rooms.

## What the player does there

Arrive at the lobby, go down, pick a wing for what you need, fight, find the tree at the bottom, leave with a sapling (and what you could carry). Each wing must answer **what can I do here that makes the trip worthwhile?**

| Wing | What the player gets | The reason to go there |
| --- | --- | --- |
| Living | Beds, a kitchen with food, the infirmary, personal chests | A place to rest and eat mid-dungeon; the best place for loot that is personal and varied (books, maps, food) |
| Works | Tools, building materials and spares, a foundry and a workshop, repair parts, EVA gear | Practical supplies and the machine rooms the player can learn from before building their own base |
| Gardens | Food, seeds, animals, and the grove with the tree | Food and the dungeon's goal; a calm place with its own danger |
| Command | Labs, the archive (enchanting books and the colony's logs), the armory, the camera wall and **the controller** | The objective: reach the controller and claim it, and the hab's air, power and turrets become the player's ([layers 4 to 6](habs-and-rewards.md#how-a-hab-or-station-defends-itself)) |

### What stops a player clearing it all

Players will clear every room, so guiding them is the wrong aim; the right aim is that **clearing everything costs something**, so the order and the choice of what to skip matter. The pressure is already in the game:

- **Air.** A suit and a canister last a fixed time ([air](habs-and-rewards.md#air-and-explosions)); a sealed wing that the colony let die has no air, so a wing is a **timed trip**.
- **Power.** [Powered doors](#doors-that-only-power-opens) keep the command wing and the controller shut until the machine hall is fed, so the machine hall is a **prerequisite**, not another room to loot.
- **Reinforcements.** They arrive while the player is aboard, up to a cap ([`SiteThreats`](../../src/main/java/com/nullandkale/nullspace/worldgen/encounters/SiteThreats.java)); a long clear is a hard clear.
- **Depth.** The richest rooms are below the worst ones; a player turns back when the cost passes the reward.
- **Unknown contents.** Nothing tells the player what a room holds, so skipping is a gamble. The camera wall shows rooms (not their loot), which makes scouting a real option.

So a hab has no directory, wing stripes or map table. A **name sign by each wing's door** in the hall tells a new player where the doors go, and the lobby holds what a crew would keep at an airlock: suit and canister lockers.

## How it is generated

### Natural placement

[`NaturalHabs`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/NaturalHabs.java) populates Terra and every assigned landable planet surface as players explore. It runs automatically, without an operator command, when the world's Generate Structures option is enabled. Flat worlds, space, the Nether and the End do not receive natural habs.

[`HabSites`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/HabSites.java) chooses one dungeon brief per 768-block region from the surface seed. Small, medium and large briefs have weights 6:3:1; all three makers and the five hab purposes occur. Up to nine nearby positions are tried without changing the brief. Positions must have a dry, gentle entrance and enough depth below it. Shallow terrain cover hides roof edges on slopes; cliffs are rejected. This is the initial village-scale spacing, not a measured frequency or balance claim.

Previously inhabited chunks, registered vessels, pads and active construction or transfer areas are protected. Already generated but uninhabited terrain remains eligible, so existing saves gain habs through exploration without a world reset. Loot, crew, logs, powered-door links, one golden apple tree and the real Station Core are commissioned through the existing hab systems. No free generator fuel is added.

The `naturalHabs` world-store section saves each site's brief, origin and the count of finished chunks. A hab is a fixed set of blocks at fixed places, so building it is idempotent and has no journal or save of its own: the count is saved with the chunks, so after a crash both return from the same moment and the build resumes a few chunks earlier, setting blocks that are already right again. A site stays locked while its record says it is building. Blocks go in a few milliseconds a tick, the map of what to set and the air's seal scan are worked out ahead (on a worker and a few milliseconds a tick), and commissioning (entities, stock and doors, tree and crew, registration) takes a tick for each piece; a hab is marked built once its block list is on disk. Completed or exhausted sites stay recorded. Rediscovery never replaces a dismantled core, replenishes loot or respawns a stripped hab; the tree's ordinary growth is independent.

[`HabSitesTest`](../../src/test/java/com/nullandkale/nullspace/gameplay/habs/HabSitesTest.java) checks region separation, alternatives and repeatable briefs. [`NaturalHabGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/habs/NaturalHabGameTest.java) exercises terrain ticks, real registration, a build stopped part way and taken up again, loot, crew, burial, inhabited chunks and metadata reload. [`NaturalHabClientGameTest`](../../src/review/java/com/nullandkale/nullspace/gameplay/habs/NaturalHabClientGameTest.java) enters a real planet, waits for automatic placement and records the surface, entry and grove for visual review.

### Layout construction

A hab is planned by the station planner, so it gets what a station gets: straight carriers, rooms flush along them in mirrored bays, a door in the middle of each wall, a tree of doors, and one tall arrival hall. [`HabPlanner`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabPlanner.java) runs the same layout methods ([`StationMethods`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationMethods.java)) and the same room programs ([`StationProfiles`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationProfiles.java)) as [`StationPlanner`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationPlanner.java), with these differences:

- **The entry hall is the arrival hall, and only its top story is at the surface.** The hall is as tall as the whole hab and its top story is floor 1. **Floors are joined by one ladder shaft, not stairs:** every level of the hall is a full floor, with a one-cell shaft in a corner on the climb's wall and a single ladder climbing through it from the lowest floor to the surface hall ([`StationStructure.ladderShaft`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationStructure.java)). Each floor's arms leave the hall by their own doors, so the room graph is still a tree. Every arm and room is on a level below it, so the surface shows one small building and the rest is underground. The lowest level is the biggest floor, which is a station turned over.
- **Everything is larger.** There is more space underground, so halls, bays and rooms are four blocks wider and deeper than a station's, the corridors are seven wide instead of five, and the entry hall is at least 15 across.
- **Each arm is a wing with a purpose.** The arms leave the entry hall in four directions and each is one of four wings ([`HabPlanner.Wing`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabPlanner.java)): the **living wing** (cabins, bunks, the commons, kitchen, infirmary), the **works** (workshop, foundry, stores, maintenance, cargo, engineering, EVA prep), the **gardens** (growing bays and gardens, with the grove at the end of its deepest floor) and the **command wing** (labs, archive, observation, operations, armory, brig, lookout). A hab's purpose picks which wing leads and the seed picks the order of the other three. Each arm is dealt only its own wing's rooms, on every floor, and what a wing has no room for goes wherever there is room left, so a wing is at least 80 percent one kind of life. A Bastion hab, a single chain of halls, runs its wings one after another along the chain. **Wing size is optional** ([`HabPlanner.scalesFor`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabPlanner.java)): about a third of habs have four arms of the same length; the rest are lopsided on purpose, with the purpose's wing at full length and each other arm between 40 and 100 percent of it, so wings can be shorter or longer. A shorter arm asks for proportionally fewer rooms, which keeps its wing pure at the cost of a hab with fewer rooms overall. The first 26 blocks of each arm are left bare so crossed arms clear each other's deep rooms. Each hall door to an arm has a sign (in the gallery) naming its wing and floor.
- **Habs are the biggest air sections supported, up to 512 by 512.** A station is built in a 128 by 32 by 128 box; a hab is not. Its arms leave the entry hall in all four directions, so it fills a square and not a strip, and it asks for more rooms than will fit and keeps as many as do. With the arms of different lengths a small hab averages about 175 by 95 blocks and 40 rooms, a medium one about 280 by 180 and 120 rooms, a large one about 450 by 290 and 225 rooms, and a large one can reach 512 across. Every hab keeps the required rooms of its purpose (a large one asks for those of a medium station).
- **No berths.** Nothing docks at a hab, so the plan is not faulted for having none ([`StationPlan.problems(false)`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationPlan.java)).
- **A grove at the end of the deepest floor.** A big garden hall **two levels tall**, 23 to 35 blocks across, stands at the free end of a corridor on the lowest level, the biggest size that fits. The arms are laid out inside a margin of 23 blocks so there is always room past an arm's end for one. It is furnished by its own design, the **central tree** ([`RoomsLiving.grove`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/RoomsLiving.java)): one tree on the middle line in a bed of podzol ringed in stone brick, paths from the door and across the hall and round the tree in a square, flower beds along the way in, a lantern on a post at each corner of the ring, small trees in the corners (ponds in a wide hall) and a frame of a golden apple on the back wall. The tree is a real [golden apple tree](#trees).
- **Habs only take purposes that need no docks.** A harbor or cargo brief becomes a habitation; habitation, agriculture, industry, research and security stay.

| Size | Floors (hall story = floor 1) | Arms reach into a square of | Rooms asked for | Grove |
| --- | --- | --- | --- | --- |
| Small | 3 | 192 blocks | 110 | 27 or 23 across |
| Medium | 4 | 320 blocks | 270 | 35, 31, 27 or 23 |
| Large | 4 | 512 blocks | 560 | 43 down to 23 |

A taller hab would pass the 32-block height limit of a plan, so large habs are wider and not deeper. The three makers (Rivet, Halcyon, Bastion) give the palette and the layout shape, as they do for stations.

## The shell

[`HabStructure`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabStructure.java) builds the blocks with the station passes ([`StationStructure`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationStructure.java)), told where the ground is:

- **Buried.** Nothing under the ground is glazed or roofed, since rock is there; the surface story keeps its windows and its roof.
- **A door at the surface.** An iron door with a pressure plate each side, in the entry hall's top story, in the wall at the foot of the last flight, clear of the stairs.
- **Cameras and viewports.** Four cameras look out of the surface hall, one from the middle of each wall (the one on the door wall is over the door), and one is high on the back wall of the grove looking down on the tree ([`StationStructure.cameras`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationStructure.java)). A station gets a camera over each berth's port and one on an outer wall of each viewing room (observation, lookout and operations), when the cell outside is inside the 128 by 32 by 128 box a station is built in. A monitor that nobody has set shows the **nearest camera** ([`ViewportDefaults`](../../src/main/java/com/nullandkale/nullspace/gameplay/scene/ViewportDefaults.java)), so a viewing room's monitor wall shows the camera on its own outer wall and a monitor deep in a hab shows the closest one. A monitor that has been set keeps its choice.
- **Carved.** The build lists every room cell its blocks leave to be air, so placing it into terrain digs the rooms out.
- **The tree's spot.** A `tree` point at the middle of the grove's floor, for the tree to be placed by when it exists.
- **Plan coordinates.** The surface is the row `groundY`, the top block of the terrain, level with the entry hall's top-story floor, so a build is placed with that row at the terrain height.

A hab has no Station Core in its entry hall, where a station has one. Its only core is on the dais of its controller room, on a deep floor, so reaching it is the dungeon's goal ([`StationStructure`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationStructure.java)).

## Reviewing it

`/nullspace shipyard habs` builds [`HabGallery`](../../src/main/java/com/nullandkale/nullspace/dev/gallery/HabGallery.java) with nothing more to type: five medium habs side by side going east, one in each layout form (arms, beads, suites, stacked and ring), each dug into the land with level ground up to its surface door and a sign by it naming its layout, with their crew in them. Inside, a sign by each hall door names the wing it leads to and the floor; the door panels open only while a generator in the machine hall has coal; the chests are stocked by floor; the tree has one to three apples. The older arguments still work and are only shortcuts: `habs small|medium|large` builds the three habs of a size, `habs <size> <form>` builds all three in one form, and `live` after either adds the crew. A large hab is up to 512 blocks across, so the gallery is built a slice at a time over many ticks and takes you there when it is ready. Seeds are fixed, so a visit shows the same habs. Walk in the iron door and down the ladder.

It is checked by [`HabPlannerTest`](../../src/test/java/com/nullandkale/nullspace/worldgen/stations/HabPlannerTest.java) (270 plans over every maker, size and purpose are sound; the surface holds only the entry hall; the grove is a big two-level garden on the deepest floor and no required room is lost; halls and corridors are larger than a station's; the same brief gives the same hab) and [`HabGalleryGameTest`](../../src/gametest/java/com/nullandkale/nullspace/dev/gallery/HabGalleryGameTest.java) (every hab has its surface door, no windows under the ground, a tree trunk at the centre of a big two-level grove, a walkway from the door to the grove on the deepest floor that climbs the ladder, one unbroken ladder through every floor, five cameras, and rooms lit to block light 8 by the real light engine, including after the chunks unload and load again). [`HabGalleryClientGameTest`](../../src/review/java/com/nullandkale/nullspace/dev/gallery/HabGalleryClientGameTest.java) takes pictures of the first one for review. A passing test does not say a hab is good to walk through; the owner's review of the gallery is what does.

## Layout forms

The seed gives each hab one of five layouts ([`HabPlanner.Form`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabPlanner.java), chosen by [`formFor`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabPlanner.java): Rivet leans to arms, Bastion to suites, Halcyon to rings, and a small hab never has plazas or a ring). All have the same tall entry hall, the same four wings and the same ladder shaft, so the structure, lighting and cameras do not change. Variety is in the **form and the room mix**, not in random placement: every form keeps the rules of the station reviews (a tree of doors, rooms flush along straight lines and mirrored, straight paths, no hidden air, one task per room).

- **Arms.** A corridor out from the hall on every level, with rooms either side. The first 26 blocks of each arm are bare so crossed arms clear each other's rooms.
- **Stacked.** The same arms, but the east and west arms take the even levels and the north and south ones the odd, so crossing arms never share a level and none needs a bare lead: rooms start 6 blocks from the hall ([`StationMethods.hubForm`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationMethods.java)).
- **Beads.** A short passage to a plaza, 31 long and 23 across, with two rooms across from each other in two places round it, and the chain goes on through the plaza's far wall ([`beads`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationMethods.java)). On the levels where an arm's crossing neighbour has its plaza the first passage is 24 long to clear it; on the others it is 6, so on every arm one level in two has no long passage.
- **Suites.** Rooms that open into each other in a straight line from the hall, each attached to the far wall of the last, with a room beside it on each side from the third on ([`suites`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationMethods.java)). The rooms are the route, so a room with two doors keeps a three-wide walkway clear between them ([`RoomKit.lane`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/RoomKit.java)).
- **Ring.** A square of seven-wide halls round a courtyard with the grove in it, rooms along both sides of every hall, one wing to a side, and the entry hall outside the south hall; every level has its own ring ([`ring`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationMethods.java)). The loop is closed by a door that power holds shut, so without power the halls are a chain and with it a ring.

## Doors that only power opens

A **door panel** ([`HabDoors`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/HabDoors.java)) stands where a stone pressure plate would, on each side of a door, and works like one (stepping on it powers the iron door beside it) but only while a generator of the hab has fuel. Each panel remembers the generators of its hab in its block entity, filled in when the hab is placed ([`HabDoors.link`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/HabDoors.java)), so a door works from anywhere in the hab; it remembers whether it last saw fuel, for the times the machine hall's chunk is not loaded. Opening a door burns a little of the generator's fuel. Three kinds of door are powered ([`HabPlanner.poweredDoors`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabPlanner.java)): the controller room's, the entry hall's to the command wing, and a ring's closing door. **The machine hall is never behind one** ([`HabPlanner.problems`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabPlanner.java) rejects a plan that puts it there), so the way in is always: find the machine hall, feed its generators coal, and the doors open. Placed habs also register their Station Core and power network through `HabVessels`; generators start empty, so players supply the fuel.

## The depth ramp, the crew and the stock

[`HabDepth`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/HabDepth.java) turns a floor into a danger: the lobby (floor 1) is safe and each floor below it is danger 1, 2 and 3 (a small hab, with two floors below the lobby, reaches 2).

- **Crew.** A room has a chance of one lost crew member, repair bot or (deeper) pest by its floor's danger, a dormitory has an occupant now and then (never a row), and the controller room has one guard for each danger level, the hard rank among them from danger 2. `HabDepth.plan` decides this from the plan alone and `HabDepth.populate` places it. The gallery leaves the crew out unless asked (`... live`).
- **Stock.** Each room's marked chest takes the room's table at the tier of its floor, so deeper chests give better stock, and the controller room's chest is the treasure of its floor's danger. The hab's own rooms have tables ([`generate_room_loot.py`](../../scripts/art/generate_room_loot.py)); the rooms of a hab's electronics hold the power-failure stock, since a hab starts without power.
- **Logs.** A lectern in each family's quarters, the chapel, the machine hall and the controller room holds a written book ([`HabLogs`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/HabLogs.java)) that tells part of the outpost's story.

## Rooms and furnishings

A hab's rooms are the station designs for their use where a hab has no design of its own, and its own rooms where it has ([`RoomsHab`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/RoomsHab.java), each in the [room catalog](#room-catalog)). A hab's program turns homes into family quarters, the engineering room into the machine hall, a lookout into an observation room and a receiving bay into stores, and always has **one controller room and one machine hall**, and at most one chapel and one mine head ([`HabPlanner.program`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabPlanner.java)).

- **Family quarters.** Units of one or two beds with a chest at the pillow, a toy corner in some, a partition between units, a keepsake in a frame on the wall and a lectern and shelves at the back.
- **Chapel.** Benches facing a stone altar with a soul lantern, a wall of name tags in frames, one for each of the crew, and a lectern.
- **Machine hall.** The real generators, each with its battery, down both walls and across the back, two consoles, fuel barrels, pipes overhead and a lectern. The generators start with no fuel. One hall in three has failed with a leak (cracked floor and webs).
- **Mine head.** A square opening in the floor with a rail round three sides, a track and a lamp. On the deepest floor it opens on a **real cave**: a three-wide shaft with a ladder down one wall, a chamber under it and a smaller one off each side, and veins of iron, copper and coal in the walls ([`HabStructure`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabStructure.java)). On any other floor the opening has a grating over a shaft that goes nowhere.
- **Apiary** (the compost and bee room). Hives on both walls, flower beds either side of a path, composters across the back and two bees.
- **Controller room.** A raised dais of polished blackstone at the back with the Station Core, the hab's controller, and a screen on it, steps up its front, a wall of screens behind and a lectern. The objective of the dungeon.
- **Camera wall** (the operations room). A giant wall of screens across the back and a desk of consoles facing it. The screens show the nearest camera until someone chooses one; cameras hang in the machine hall, the controller room, the commons, the apiary, every plaza and the grove, besides the four on the surface hall ([`StationStructure.cameras`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationStructure.java)).
- **Grove gallery** (the observation room). Benches facing a giant wall of screens, which shows the nearest camera (the grove's, deep in the hab), and plants down the sides.
- **Quarantine ward** (the deepest infirmaries, half of them). Each bed sealed in a cell of iron bars with no door, cobwebs in the corners and the ward's supplies in chests in the aisle.
- **Ore store** (a hab's cargo hold). Piles of iron, copper and coal ore down one side beside a track, double chests down the other, and a hopper and chest at the back.
- **The dormitory** is the station's bunk room; its occupants are the crew of the depth ramp, a few at most.
- **The surface lobby** ([`HabFurnishings.entryHall`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabFurnishings.java)): lockers (barrels in groups of three with a gap) along each side wall, stopping short of the ladder, a suit on a stand in each gap, and a potted fern in each corner by the door. The cells in front of the door and the ladder stay clear.
- **Stores follow their wing.** Spares in the works, seed in the gardens and general elsewhere.
- **The grove** is furnished by its own design and holds the golden apple tree ([above](#how-it-is-generated), [trees](#trees)).

The entities of the rooms (frames, suits, animals, logs), the stock, the panels' generators and (with `live`) the crew are placed by the gallery as a placed hab will have them; a live gallery also arms the security turrets. [`HabFurnishingsGameTest`](../../src/gametest/java/com/nullandkale/nullspace/worldgen/stations/HabFurnishingsGameTest.java) checks the lobby, the stores variants, each of the new rooms, the mine head's cave and that the way through a passed-through room is clear; [`HabSystemsGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/habs/HabSystemsGameTest.java) checks the door panels, the depth ramp, the stock tables, the logs, the camera wall, gallery, ward and ore store, and the short passage of the beads. Their rules about built habs do not each build their own: [`HabSweepGameTest`](../../src/gametest/java/com/nullandkale/nullspace/worldgen/stations/HabSweepGameTest.java) builds every hab any of them asks for once, one a tick, and runs each rule on the habs it named (about 86 builds where the separate tests made 112).

## Room catalog

What each hab room is for: the **story** it tells (who used it, from [the story](#the-story)) and what the **player** does or finds there. Every room must add a distinct activity or story, judged on the same questions as the station rooms ([room set](station-generation.md#room-set-decided-november-13)), or it is cut. What is built for each is under [rooms and furnishings](#rooms-and-furnishings). The station room rules hold in habs too: a free cell round tables, item frames at eye height, no stacked containers, costly blocks once per room, doors framed with solid posts, water and soil sunk into the floor. A larger hab room gets more **bays**, not bigger furniture. Any room can be in a sealed or unpowered wing; that is the [cost to clear](#what-stops-a-player-clearing-it-all), not a room property.

**Living wing**

- **Family quarters** (`FAMILY_QUARTERS`). The crew's homes, the room that says the outpost was lived in: one unit per family. Each unit has one **keepsake**, the hab's personal, varied loot, and a lectern holds one family's written log.
- **Dormitory** (the bunk room). The single crew: rows of bunks and lockers. A few occupants at most (toned down by the owner from a full ambush).
- **Commons and kitchen.** Where the crew ate and met. Food is the loot, and the furnaces and smokers are a cooking spot mid-dungeon.
- **Infirmary.** A small clinic. The deepest are **quarantine wards**, beds sealed behind iron bars, the first hint of what went wrong.
- **Chapel** (`CHAPEL`, at most one). A quiet room with a wall of names, one for every crew member. No fight and no loot but a log; a place to recover and understand.

**Works**

- **Workshop, foundry, stores, maintenance, EVA prep** as in the stations. Stores follow their wing.
- **Machine hall** (`MACHINE_HALL`, exactly one). The outpost's heart and **the first objective**: generators out of fuel keep the powered doors shut; feed them coal and the doors open. It is never behind a powered door.
- **Ore store** (the cargo hold). Raw ore from the seam waiting for a ship that never came: the miner's reason to go down.
- **Mine head** (`MINE_HEAD`, at most one). The shaft the crew dug to the seam. On the deepest floor it opens on a real cave: an optional deep trip for ore, against a short air clock.

**Gardens**

- **Growing bays and gardens** as in the stations, with custom floors and ponds.
- **Apiary** (`APIARY`). Bees for the crops and the honey, with the composters; the gardens' calm, dangerous room.
- **The grove.** The central tree, the dungeon's goal ([how it is generated](#how-it-is-generated)).

**Command**

- **Lab, archive, armory, brig** as in the stations. The archive holds enchanting books and the colony's logs.
- **Camera wall** (the operations room). The crew's eyes on the hab: it shows the other rooms, so the player can scout a route.
- **Grove gallery** (the observation room). Where the crew went to rest, looking at the grove through its camera.
- **Controller room** (`CONTROLLER_ROOM`, exactly one). The room the crew ran everything from and **the objective**: the Station Core on a dais, guarded by depth. Claiming it gives the hab's power, air and turrets ([layer 4](habs-and-rewards.md#how-a-hab-or-station-defends-itself)).

**Not in habs:** the lookout (it needs a window onto the outside), the bridge and receiving bay (they serve ships), and the cabin (replaced by family quarters).

## Trees

The golden apple tree and the enchanted golden apple tree ([`GoldenTrees`](../../src/main/java/com/nullandkale/nullspace/gameplay/trees/GoldenTrees.java)) work the same way:

- **Shape.** A trunk core at the foot (the block that remembers the tree), five oak logs above it, and a rounded crown of leaves that never decay ([`TreeShape`](../../src/main/java/com/nullandkale/nullspace/gameplay/trees/TreeShape.java)). Eight cells under the crown's lowest leaves can each hold a hanging apple: a small apple block on a stem, hanging from the bottom of the leaf above it.
- **Apples.** One apple for every Minecraft day, up to eight, counted from the game time the tree last looked, so a tree in a hab nobody is in has them when the hab loads again ([`TreeGrowth`](../../src/main/java/com/nullandkale/nullspace/gameplay/trees/TreeGrowth.java), [`TreeBlockEntity`](../../src/main/java/com/nullandkale/nullspace/gameplay/trees/TreeBlockEntity.java)). A full tree banks no time, so picking one starts the next day then. An apple is picked by hand (right-click) or punched off, and gives a golden apple from the plain tree or an enchanted golden apple from the enchanted one. A punched or picked apple leaves the tree's count, and an apple falls if its leaf is removed.
- **Saplings.** Breaking the trunk core drops **one sapling of its own kind**; leaves drop nothing. A sapling grows into its tree with light and room, as a vanilla sapling does. Destroying a tree gives one sapling, so a tree can be moved and never multiplied.
- **Only the golden apple tree is generated**, one in each hab's grove. **An enchanted tree comes only from nine golden apple saplings in a 3 by 3 craft**, one from each of nine hab groves.
- **Air.** A tree breathes out beside its foot like an Air Supply at normal power and needs no power ([`AirSystem`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/AirSystem.java)), so a sealed hab with a tree has air of its own. The enchanted tree does the same. How much air one tree gives a whole hab is not tuned.
- **Looking at them.** The materials gallery has both trees with all their apples ([`MaterialsGallery`](../../src/main/java/com/nullandkale/nullspace/dev/gallery/MaterialsGallery.java)); every hab's grove has the golden apple tree.

## A hab is a large station

A placed hab is a registered station vessel ([HabVessels](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/HabVessels.java)), so its Station Core in the controller room is the real thing: it shows the hab's power, fuel, air, leaks and doors, and the hab's machines run on the ship systems like a station's. A hab is given no free fuel; a generator needs coal. The gallery registers every hab it builds, and the station gallery registers each piece that has a Station Core.

A hab can be 512 blocks across, so it is a **large station**: its air grid is its whole footprint, up to 512 by 64 by 512 ([Atmosphere.Grid](../../src/main/java/com/nullandkale/nullspace/model/air/Atmosphere.java); an ordinary station stays at 128 by 32 by 128). A large station is simulated from its own records and not from the chunks round it:

- **Seals** are worked out once and saved with the vessel; a block change updates the cells round it ([AirSystem](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/AirSystem.java)). The air is worked out again from them without reading the world.
- **Air and seals are saved as runs** ([AirStore](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/AirStore.java)), written when the world is saved, since a dense grid of that size is tens of megabytes.
- **Its systems rebuild at most every two seconds**, and its device list is found again every five; a vessel runs when a player is near it and its controller's chunk is loaded.
- **It sleeps with nobody near.** Once no player is within 128 blocks, none of its chunks is loaded and no door batch is running, it lets go of what it holds for its air (about a hundred megabytes for the largest), keeping it in its record as at a save ([ShipSystems](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/ShipSystems.java)). A player within 80 blocks, anything that asks about its air, or a block changing in it reads it back. Nothing changes for a player: a vessel with nobody within 80 blocks was already not stepped.
- **Machines in unloaded chunks are off.** Generators, supplies and doors there count again when their chunk loads.
- **Its own blocks are recorded** (a list saved beside the world), because flooding outward from the controller through the rock round a buried hab would take in the whole hill.

Registering a hab takes about half a second at the largest size. (It once took minutes: the list of a hab's blocks was an immutable set, and block positions hash so badly that building one of two hundred thousand blocks probed almost linearly.)

Not yet tested: a large hab running with the chunks far from the player unloaded. The gallery test world has every chunk loaded.

## The controller

A hab's Station Core opens the helm's Ship Systems page, titled HAB SYSTEMS ([`ShipSystemsTerminal`](../../src/main/java/com/nullandkale/nullspace/ui/apps/ShipSystemsTerminal.java), its rows from [`SystemsView`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/SystemsView.java)):

- **The tree,** under the title: its kind, its apples of eight and the minutes to the next; or "Full", or "Stopped: no air reaches it", or that the hab has no tree yet. A tree without air grows no apples ([`PlantAir`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/PlantAir.java)); one without light still does.
- **The turrets,** after the machines on Machines and power: each on, off or without power, with its switch. A security turret shows as hostile and has no switch until the hab is taken.
- **Take control** in single player, **Claim hab** or **Unclaim** in multiplayer, beside the door buttons, with who holds the hab or why it cannot be taken yet ([`HabClaims`](../../src/main/java/com/nullandkale/nullspace/gameplay/claims/HabClaims.java), and [crews and claims](crews-and-claims.md#habs-as-built)). Using the core no longer secures the hab by itself; the button does.
- **Close** instead of Back to helm.

## Made habs

A player makes a hab ([`MadeHabs`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/MadeHabs.java)): dig a sealed room anywhere off a ship (on Terra, in the Nether or the End, on a planet), place a Station Core, plant a golden apple sapling (or have a tree), and use the core.

- **What it is.** The air is found from the core. The room's walls, floor, ceiling, tree and what stands in it are the hab's blocks.
- **How big.** At most 128 by 128 blocks and 32 high, or 64 high within 64 by 64, and at most 32,768 cells of air, clear of every other vessel.
- **Refused.** The core says why: the room is not closed in (and where the air escapes), it is too big, it has no sapling or tree, or it runs into another vessel.
- **It grows.** The room is found again each time the core is used, so the hab grows as its maker digs; a block placed against it joins it at once.
- **Whose it is.** The maker owns it. In multiplayer it is claimed at once when its tree has grown; with only a sapling it is claimed at the core once the tree has grown.
- **No free charge.** Its batteries start empty.

## Security by floor

Each floor below the lobby gets the security of a site of its danger ([`HabStructure.defences`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabStructure.java), the numbers in [`SiteDefences`](../../src/main/java/com/nullandkale/nullspace/worldgen/encounters/SiteDefences.java)):

- **Turrets:** 1, 2 or 4 by danger, each beside a doorway, one cell into the room and two along its wall, never in the grove.
- **Green fluid:** one leak at danger 2 and two at danger 3, on the floor of ordinary rooms three cells or more from their doors, never in the grove, the controller room, the machine hall, a corridor or the entry hall.
- **Armed when placed.** A placed hab arms its turrets ([`HabDepth.arm`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/HabDepth.java)); the gallery arms them only when it is live. A turret shoots only while the hab has power, and each shot burns fuel, so feeding the generators to open the doors wakes the turrets too.

An explosion in a hab takes its rooms' air as in a ship ([`ShipAir.blast`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/ShipAir.java)). [`HabControllerGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/habs/HabControllerGameTest.java) checks the controller, made habs, taking a hab, the blast and the security by floor.

## Fit with other features

| Feature | How it fits |
| --- | --- |
| [Golden apple tree](#trees) | The grove is the deepest room in every form (the ring shows it from the loop). It is the reward and the air. |
| Air and power | The machine hall holds the real generators; the controller shows them. |
| Security turrets and the controller | The controller room is the objective; turrets stand by doorways by floor ([security by floor](#security-by-floor)). |
| Cameras and viewports | The camera wall and the grove gallery give them a job; unset monitors show the nearest camera. |
| [Repair bay](habs-and-rewards.md#repair-bay-tier-2) | A rare find in the works at high danger, as in sites. |
| Lost crew and threats | The existing threats spawn per room from the same system; the depth ramp scales them. |
| Station planner and galleries | One planner, one structure builder, one gallery, so stations and habs stay the same kind of place, which the [two loops](habs-and-rewards.md#two-loops) require. |

## Not built yet

- **The trees and the hab-only rooms in the field guide.** They are not in it yet.
- **Room histories.** Hab rooms do not read differently by a history (left in order, left in a hurry, held to the end) as derelict stations do through [`DerelictHistory`](../../src/main/java/com/nullandkale/nullspace/worldgen/condition/DerelictHistory.java); only the machine hall's leak and the quarantine wards vary by chance and depth.

## Open points

1. **Only the entry hall at the surface.** The reading is a small building on top with everything below; the alternative is a surface deck as wide as the hab, which looks like a station standing on the ground.
2. **Floors and widths** in the table above. They follow the station sizes and the 32-block limit.
3. **The grove is its own room at a corridor's end.** It is not one of the program's rooms, so it adds to the hab and no other room is lost; it needs the free end of a corridor on the deepest floor.
4. **Windows only at the surface.** Underground rooms have none; a skylight shaft or a lit garden dome for the grove is possible and not decided.
5. **How hard clearing should be.** The air, power, reinforcement and depth costs are in place; their numbers need play, and whether a sealed, airless wing is common or rare is open.
6. **The apiary and chapel** are lore rooms; cut them if they do not earn their cost.
