# Planet farms: tree farms, mining lasers and asteroid mining

**Status (December 6): the foundation, the Mining Laser (0.10.0 commit 1), the Tree Farm with its drones (commit 2), asteroid mining (commit 3) and the Pad Package with hab pads (commit 4) are built.** The decisions below are the owner's, from the December 5 discussion. Anything marked *proposed* is Claude's proposal: it stands and gets built unless the owner changes it, now or after a playtest. Numbers are placeholders to tune in playtests.

Farms are how a planet keeps paying after the first visit: the player builds one where the planet is good for it, leaves, and comes back for what it made. They follow the rule of [planet resources](planet-resources.md): NullSpace adds the places and Minecraft supplies the things, so a farm makes vanilla items. They are modelled on MineFactory Reloaded's machines, and add as little as possible: **no pipes and no power network**. A machine takes from and gives to the containers touching it, and is powered by a generator touching it.

## What farms are for

**Automated farms are what Minecraft players already want.** Mods make them, and vanilla players build iron, gold, raid and tree farms, many of them on glitches such as TNT duplication, because a farm gathers in quantity what hands gather slowly. The two automations vanilla is worst at are felling trees and mining, which is why the first two machines are those. Vanilla farms also run only near a player, so players keep characters standing by them; chunk loading is what mods sell on top.

**A vanilla farm is built where the world gives something home can't**: a witch hut, an ocean monument, the Nether roof. Players travel there and keep going back, and that is an outpost. Ours need the same: a farm whose place doesn't matter gets built at home, and makes no outpost. Each tier's place matters for its own reason:

- **Tree Farm: the route.** Travel costs fuel and goes in hops, and the generator already puts stepping stones along every long link ([jumps and range](star-systems.md#jumps-range-and-fuel)). A tree farm on a breathable planet on the way is a fuel stop: land on its pad, take the charcoal, go on. This is Fallout 4's settlement in survival mode, a waypoint that makes long trips possible ([comparison](space-game-comparison.md)).
- **Mining Laser: the score.** Signature veins grow with a planet's difficulty, so a laser far out yields more.
- **Asteroids: the zone.** Rocks exist only in space.

**The ship processes what outposts make.** Farms put out raw things: logs, ore, sand, gunpowder. Turning them into charcoal, ingots and TNT happens in furnaces and at crafting tables, and the place for that is the ship during a journey, which is meant to be time aboard (improving the ship, sorting storage, restocking, tending crops and animals). Raw output gives the journey work. This is why charcoal stays a furnace's job.

**Sinks.** A farm is worth building only while what it makes is used up. Fuel goes to idling, jumps and the [repair bay](habs-and-rewards.md#repair-bay-tier-2) (a stack or more per repair); TNT goes to the laser; ore goes to ships, machines and upgrades.

## Decisions

- **Three tiers, built together.** A **Tree Farm** on a jungle world, whose drones plant and fell trees inside a cobblestone ring; a **Mining Laser** on a barren world, which blasts a shaft straight down with TNT, sweeps the ore around each shot and fills the chest above it; and **asteroid mining**, by the ship's cannon and a Cargo Scoop, or slowly by drones in the scoop, which in a nebula gives the sand and gunpowder the laser's TNT is made of. Each tier pays for the next: wood is fuel, fuel is range, asteroids are TNT, and TNT is ore.
- **Every output feeds the ship.** Starfield's outposts made things nobody needed; a farm here makes fuel, ore and explosives, which is what the ship and the next tier cost.
- **Charcoal comes from vanilla furnaces.** The Tree Farm puts out logs; the player builds furnaces with hoppers to make charcoal.
- **Power from a touching generator.** A machine runs only while a [`Generator`](../../src/main/java/com/nullandkale/nullspace/content/machine/MachineBlockEntity.java) touching it has fuel. Today a generator burns only as part of a ship ([`FuelSystem.generators`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/FuelSystem.java) reads ship equipment); a generator that is not part of a ship and touches a farm machine burns for that machine.
- **Machines chunk load.** In single player every machine keeps running while the player is away. On a server, each player switches chunk loading on per machine, and has a limited number set by the server owner, **5 by default**.
- **A charcoal block**, 9 charcoal, burning like vanilla's coal block: compact fuel for generators.
- **Farms cost green gems (owner, December 5).** Green gems grow only on airless worlds ([green gems](habs-and-rewards.md#green-gems)), so a farm comes after a trip out. A **Tree Farm** and a **Cargo Scoop** each take one gem; a **Mining Laser** takes a **green gem block** (nine gems), because it should be expensive. A drone takes none.
- **Gems become a far-trip find (owner, December 5).** There are far too many today: a green geode of nine or more gems is placed in one chunk in four on every airless world ([`green_geode` placement](../../src/main/resources/data/nullspace/worldgen/placed_feature/green_geode.json)), Luna and Ares included. Geodes become rarer overall and more common with a planet's difficulty score, like signature veins. *Proposed:* one chunk in `96 / score`, so one in 48 on Luna and Ares (score 2) and one in 12 at score 8. This also makes the repair bay (a gem block) and the portable beacon cost more, which fits them as rewards.
- **Half as many again (playtest, December 12).** Still about twice too many: a player who landed saw some 20 geodes around the ship. Counted in generated terrain within a server's default view distance (10 chunks each way) of each planet's landing site, at `96 / score`: 4 geodes on Luna (score 2), then 10, 16 and 11 at scores 3, 4 and 5, against 9, 14, 18 and 23 that the rate gives (about half the geodes placed do not fit the ground). The rate is now one chunk in `192 / score`: one in 96 on Luna and Ares, one in 24 at score 8. [`GreenGeodeSurveyGameTest`](../../src/gametest/java/com/nullandkale/nullspace/worldgen/GreenGeodeSurveyGameTest.java) counts the geodes in view on an airless planet of each score and logs them; since each test world has a new seed, it checks only that the count never runs past the rate.

## The loop farms serve

The owner's loop: **venture out far to explore, come back to resupply, then send out smaller missions to set up farms at places found on the first trip.** The long trip finds the places and the gems; the short trips build outposts there; the outposts then supply the next long trip.

## Tree Farm

**The area.** Placed like the [pad computer](pad-previews-and-hatches.md): inside a cobblestone ring with grass or dirt floor, found by the same scan ([`PadScanner`](../../src/main/java/com/nullandkale/nullspace/gameplay/pads/PadScanner.java), up to 32 blocks of floor each way). A ring registered as a landing pad cannot also be a farm, and the reverse.

**Drones.** The farm has one drone slot. *Proposed:* drones stack to 8 in it, and each drone in the slot is a worker; with none, the farm does nothing. A drone is a craftable item and, while working, a friendly entity with the [`RepairBot`](../../src/main/java/com/nullandkale/nullspace/content/entity/RepairBot.java)'s body: it flies, needs no air, and passes through the canopy it is cutting. Drones exist as entities only while they are out working, so an idle farm has none. **A drone can be destroyed (owner, December 6):** while working it takes damage like any mob (*proposed:* the repair bot's 16 health), and one that dies is lost, so a farm can lose workers and need restocking; its screen shows how many it has.

**Work.**

- The farm takes saplings from any container touching it, and puts logs, sticks, apples and spare saplings into containers touching it. With nowhere to put them, it stops.
- Drones plant on a fixed grid inside the ring. *Proposed:* four saplings of a kind that grows a giant tree (jungle, spruce, dark oak) go in as a 2×2; spacing is tuned in play.
- When a tree has grown, drones fly to it, take every log and leaf of that tree (connected to it, not its neighbours'), carry the drops back and replant.
- Plants still need air ([`PlantAir`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/PlantAir.java)): a farm grows on breathable planets or in a hab with air. On an airless world it grows that world's own alien saplings and nothing else ([alien plants](planet-resources.md#plants), December 8). It plants only saplings that would grow where it stands, and with none of them and no tree standing its screen says nothing grows here. The cinder fungus is not farmed: it grows only with bone meal.

**Power.** *Proposed:* it draws from its generator only while drones are out.

**Built (December 6)** as [`TreeFarmBlockEntity`](../../src/main/java/com/nullandkale/nullspace/gameplay/farms/TreeFarmBlockEntity.java), its grid and flood fill in [`TreeGrid`](../../src/main/java/com/nullandkale/nullspace/gameplay/farms/TreeGrid.java) and the drone in [`Drone`](../../src/main/java/com/nullandkale/nullspace/gameplay/farms/Drone.java). Claude's choices, to tune in playtest:

- **Floor.** The ring is found as the pad computer finds a pad; the floor is grass or dirt as a pad's is ([`PadFloor`](../../src/main/java/com/nullandkale/nullspace/gameplay/pads/PadFloor.java)), plus anything in the dirt tag a tree turns it into (podzol, rooted dirt), and on an airless world its own ground as well (sand, snow, basalt, gravel, mud: [`AlienPlants.GROUND`](../../src/main/java/com/nullandkale/nullspace/content/AlienPlants.java)), which its alien saplings grow on. A farm standing on a ring makes it the farm's: the pad computer refuses to register it.
- **Grid.** Sites every 6 blocks each way, centred on the floor: a 2×2 trunk and four blocks of room, so neighbouring trunks never touch. A full 32×32 floor has 36 sites. Four saplings of a giant kind (jungle, spruce, dark oak, pale oak) go in as a 2×2 where one fits; dark and pale oak only that way. Any sapling block counts, other mods' included, except a mangrove propagule, whose roots the farm could not fell.
- **Felling.** A tree is its logs connected through any of their 26 neighbours, and the leaves nearer its logs than any other tree's (a leaf's distance counts to the nearest log, so overlapping canopies split between their trees), at most 2,048 blocks. A drone takes one block a tick from the top down, coming at each from outside the tree, so it works in the air it has cleared. Drops are as from bare hands, so leaves give saplings, sticks and apples at vanilla's rates, and the saplings come back round.
- **Drones.** A drone flies straight at half a block a tick and passes through the canopy it is cutting; it is never saved, so a save or restart counts every drone at home with what it carried in the farm. A killed drone is lost and its load falls where it died. One out burns 8 generator units a tick, a furnace's rate: a coal flies a drone for 80 seconds, about a giant tree's worth of felling.
- **Full.** What comes home with nowhere to go waits in the farm, which stops until the chest has room; nothing is lost.
- **Recipes.** Tree Farm: a green gem between copper and iron over a hopper. Drone: copper round glass and redstone, no gem. Both appear with the first green gem.

**Charcoal.** Made by vanilla furnaces: the farm's output chest feeds a row of furnaces by hopper, and a hopper under them can feed the generator, so a farm fuels itself with vanilla blocks. A furnace burns one log in 10 seconds and a giant jungle tree is about 100 logs, so a large ring needs a row of furnaces; how many is the player's to build. One giant tree's charcoal runs a small ship for about 12 hours ([fuel](planet-resources.md#fuel)): after tier 1, fuel is no longer scarce, and that is the reward that buys the range for tier 2.

## Mining Laser

- **TNT.** One slot, one stack (64). Each shot uses one TNT and some generator fuel.
- **Output.** The container directly above the laser, a chest or a double chest. With none or a full one, it stops.
- **A shot.** A beam to the bottom of the shaft, then an explosion there that hurts entities but breaks no blocks and destroys no dropped items (vanilla's `ExplosionDamageCalculator` has `shouldBlockExplode` and `shouldDamageEntity` for exactly this). The 3×3×3 cube below the laser's current depth is removed into the chest, and the next shot is three blocks lower.
- **The ore sweep.** Each shot also takes every ore block in its three-block layer out to 8 blocks from the shaft, a 17×17 slab, and leaves the stone around them. Without it a shaft would find 5 to 10 ore blocks from the surface to the bottom (about half a percent of the ground is ore) for 55 TNT: a chest of cobblestone, which is the Starfield outpost the farms exist to avoid. With it a stack of TNT yields roughly 150 to 300 ore blocks, more on worlds whose signature veins have grown with their score. *Proposed:* an ore is any block in the `c:ores` convention tag, so other mods' ores count.
- *Proposed:* blocks drop as mined with an unenchanted diamond pickaxe, so every ore yields. Fluids in the cube are cleared, not kept; lava flowing back in is cleared by the next shot. The laser stops at bedrock or anything else that cannot be broken, and says so.
- **The rhythm.** The core alone is 27 blocks a shot × 64 shots, 1,728 items, one chest of full stacks; with the sweep's ore a double chest holds a stack's output. Surface to bottom is about 55 shots. Each visit is a stack in and a chest out.
- **Air.** On an airless planet the blast costs no air ([explosions take air](rewards-work-plan.md)); inside a ship or hab it drains air like any TNT.
- **Built (December 6)** as [`MiningLaserBlockEntity`](../../src/main/java/com/nullandkale/nullspace/gameplay/farms/MiningLaserBlockEntity.java), with the shot's reach in [`LaserShot`](../../src/main/java/com/nullandkale/nullspace/gameplay/farms/LaserShot.java) and the system in [`FarmMachines`](../../src/main/java/com/nullandkale/nullspace/gameplay/farms/FarmMachines.java). Claude's numbers, to tune in playtest: a shot every 5 seconds once fuelled (a stack lasts about five minutes), an eighth of a coal per shot (a stack burns eight coal). The recipe is a green gem block over a dispenser between iron blocks, with redstone and a circuit board ([`build-farm-art.py`](../../scripts/art/build-farm-art.py)); it appears in the recipe book with the first green gem. A shot whose ore would not all fit in the chest is not made, so nothing is lost; the laser waits until the chest changes. A ship or station in the next core stops the shaft; a hab is ground, so a laser works inside one. Its screen ([`FarmScreen`](../../src/client/java/com/nullandkale/nullspace/ui/screen/FarmScreen.java)) shows the TNT slot, why it stopped, the depth, the shots of fuel left in its generator and the chunk loading switch; the beam is drawn for a second after each shot.
- **Where.** Best on Barren worlds: no plants, no air to lose, and signature veins of redstone and emerald that grow with the planet's score ([signature ores](planet-resources.md#signature-ores)). Barren has no seas (its sea level is −63), but it does have lava lakes on the surface and underground, water and lava springs, and aquifers below ([`barren_stony_peaks.json`](../../src/main/resources/data/nullspace/worldgen/biome/planet/barren_stony_peaks.json)), so a shaft meets fluids.

## Asteroid mining

The laser eats TNT, and a stack of TNT is 320 gunpowder and 256 sand. Creepers average about one gunpowder each and spawn only near a player, so no farm makes gunpowder while its owner is away. Asteroids are the supply, and the one tier that is flown rather than built: the player's piloting and gunnery feed the machines that run while they are gone.

- **Rocks already have identities.** Every rock in a field is generated from its field cell with a stable id, radius and seed ([`SpaceDefinition.instances`](../../src/main/java/com/nullandkale/nullspace/model/space/SpaceDefinition.java)); a Drift asteroid field holds about 1,300, and systems have clusters of their own ([`StarSystems`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/StarSystems.java)). What is new is saved state: the region's list of broken rocks, so a broken rock stays broken for everyone and the renderer leaves it out.
- **Rocks by zone (owner, December 5).** What a rock holds depends on the kind of zone it is in, so each kind of stepping stone has a purpose. **TNT is one trip:** everything it is made of comes from one kind of zone, because two mining trips for the laser's fuel is one manual step too many. *Proposed:*

  | Zone | Rocks give |
  | --- | --- |
  | Nebula | gunpowder and sand, in TNT's ratio (5 to 4): the laser's whole supply |
  | Asteroid field, and the clusters in star systems | raw iron, raw copper, raw gold, gravel |
  | Rogue planet | coal, and now and then lapis, redstone or a diamond |

  Nebulae and rogue planets have one loose rock today and no fields; they get rock fields of their own. Existing worlds get them through the same one-time catalog update that added asteroid belts and comets ([space renderer plan](space-compute-renderer-plan.md)), keeping every body they have. Nebulae sit on routes as stepping stones, so the TNT outpost is also a waypoint.
- **Breaking.** The ship's cannon ([`ShipCombat`](../../src/main/java/com/nullandkale/nullspace/gameplay/combat/ShipCombat.java)) hits rocks as it hits hulls; bigger rocks take more hits. What a rock holds grows with its size.
- **Collecting: straight into the scoop (owner, December 5).** A **Cargo Scoop** is a ship block, powered by the ship like its other equipment. When a rock breaks within the scoop's reach, its items go straight into the containers touching the scoop; there are no debris clouds, so nothing new is saved or drawn in space beyond the broken-rock list. Aiming and flying close still pay. *Proposed:* the reach is 64 blocks from the ship; a rock broken out of reach, by a ship without a scoop, or into full containers loses what does not fit, and the scoop's screen shows the room left.
- **Slow and automatic, or fast and flown (owner, December 5).** The scoop has a drone slot, for the same drones the Tree Farm uses. While the ship, or a station, stays in a zone with rocks and the scoop holds drones, the drones break nearby rocks one at a time and bring what they hold back into the containers touching the scoop. It is slow; flying and shooting is the fast way. Drones mine the time the crew spends aboard anyway, parked in a zone while they smelt, craft and sort (the same reason for time aboard as during a journey). A ship cannot be left behind in single player, since its pilot is always aboard; only a player's own station in a zone with rocks mines while its owner is away. Rocks are scene data, not blocks, so automatic mining is a server operation that marks a rock broken and moves items: it holds a loading-only ticket on the scoop's chunk, and on a server it counts as one chunk-loaded machine ([chunk loading](#chunk-loading)). It stops when the containers are full or no rock is in reach.
- **The target.** *Proposed:* yields are set in playtest so that a half-hour nebula run feeds about a stack of TNT, and automatic mining is several times slower.
- **The Drone Bay (owner, the playtest of December 6, built in 0.10.1).** The owner asked for the scoop to be renamed, to have to touch space as an engine does, and for its drones to be seen mining: "I want to be able to park beside the asteroid field and it should be able to mine a significant amount of it without me moving, just make it slower the farther the rocks are, think Factorio's robots." It is now the **Drone Bay**, described under [the Drone Bay](#the-drone-bay) below.

**Built (December 6)** as [`Rocks`](../../src/main/java/com/nullandkale/nullspace/gameplay/rocks/Rocks.java) (each region's standing rocks, with a bounding-volume tree for shots), [`RockYield`](../../src/main/java/com/nullandkale/nullspace/gameplay/rocks/RockYield.java), [`BrokenRocks`](../../src/main/java/com/nullandkale/nullspace/model/space/BrokenRocks.java) and [`DroneBayBlockEntity`](../../src/main/java/com/nullandkale/nullspace/gameplay/rocks/DroneBayBlockEntity.java), and changed into the Drone Bay in 0.10.1. Claude's choices, to tune in playtest:

- **What a rock holds.** One item, and one more for every 6 blocks of radius, drawn by weight from its zone's list: nebula gunpowder 5 to sand 4; metals iron 3, copper 3, gold 1, gravel 3; rogue planet coal 20, lapis 2, redstone 2, diamond 1. A rock's seed fixes what it holds. It breaks after one hit, and one more for every 8 blocks of radius, so the largest rock in a field takes four.
- **The new fields.** A nebula or rogue planet gets the same two fields an asteroid field has: a wide belt of large rocks and a dense cluster of small ones near where ships arrive. They are drawn from the feature's seed, not from the random numbers the rest of the view uses, so every other body is generated exactly as before. Saved views from older versions are rebuilt the first time they are read (layout version 5). Ships and stations are not part of the view, so the rebuild does not touch them.
- **The cannon.** A shot is traced against the standing rocks as well as hulls and bodies, and the nearest thing it meets takes the hit. It reports the hits a rock still needs, what it held and where that went: a drone fetches it, a bay without drones takes it straight in, or it is lost because the rock broke out of the drones' reach (400 blocks from the muzzle), there was no powered Drone Bay, or there was no room. When a ship has more than one bay, the first with drones and a way out sends the drone, and bays without drones fill in turn.
- **The Drone Bay.** It is crafted from a green gem, a hopper, iron and copper, and appears in the recipe book with the first gem. Its registry id is `drone_bay`. A ship needs someone aboard; a station does not. Its screen shows the drones out, the free slots in the containers and why it stopped. The rest is in [the Drone Bay](#the-drone-bay).
- **Where bays are found.** Large ships may have a **mining bay**: the Drone Bay set into the hull, in the middle of the back wall or else in a side wall, with two drones, a double chest running from it into the room, and a scanner and a crafting table ([ship rooms](station-generation.md)). A generated bay with no hull wall falls back to the middle of the room, where it reports that it is sealed in. Freighters have one most often. The endgame testbed has a bay with four drones in its vault's hull ([endgame testbed](endgame-testbed.md)).
- **The scanner.** In space, the Ore Survey reports what the zone's rocks give, how many are standing and how often one comes back. It needs the ship's cameras powered.
- **Not changed.** Field rocks still do not block piloting, as before. The single loose rocks in star systems do, until they are broken.

### The Drone Bay

Built in 0.10.1 after the playtest of December 6 ([notes](../history/playtest-2026-12-06.md)), in [`DroneBayBlockEntity`](../../src/main/java/com/nullandkale/nullspace/gameplay/rocks/DroneBayBlockEntity.java):

- **It must touch space.** One of its sides must have a clear way out of the hull: every block from the bay to the edge of the vessel's area is air, as an engine's exhaust needs. Any side will do, tried in a fixed order, so the bay has no facing to set. Walled in, it says "sealed in", and the Ship Systems page lists it as a problem with Locate.
- **Trips, not ticks.** A drone leaves through the open side, flies in a straight line to the surface of its rock at 10 blocks a second, mines it for 20 seconds, and flies home with what it held. A trip is a timer on the server; nothing moves in the world. Drones leave half a second apart, up to 8 out at once, so a nearby rock gives its haul in under half a minute and a rock 400 blocks off in about a minute and a half. Far rocks are slower, as the owner asked, and none is out of the bay's work.
- **Reach 400 blocks** from the bay, measured to the rock's surface ([`Rocks.REACH`](../../src/main/java/com/nullandkale/nullspace/gameplay/rocks/Rocks.java)): parked beside a field, a ship works through most of it without moving.
- **Each rock is claimed** while a drone is on its way or mining it, so two drones, or two bays, never take the same one. A drone takes the nearest unclaimed rock whose haul still fits in the containers, with what the drones already out are bringing, so nothing is lost.
- **A ship that moves calls its drones home.** If the bay has drifted more than a block and a half among the rocks since its drones left, every drone is home at once. A drone that broke its rock brings its haul. A rock not yet broken stays standing and is let go.
- **Fetching.** What the cannon breaks within reach, a drone fetches: it flies to where the rock broke, takes a second over it and brings it home. Fetches go before mining.
- **Containers.** What comes home goes into the containers touching the bay. What finds no room waits in the bay and goes in first, and no drone leaves while any waits. If the bay is broken, what waits is dropped.
- **Power.** It is its own kind of machine (drones) and draws nothing while its drones are home: 2 at its normal level while any are out ([`MachinePower`](../../src/main/java/com/nullandkale/nullspace/model/power/MachinePower.java)).
- **Seeing them.** Each time its trips change, the bay sends them to the players within 512 blocks ([`DroneTrips`](../../src/main/java/com/nullandkale/nullspace/gameplay/rocks/DroneTrips.java)). Each client draws every drone from the times alone ([`DroneTripRenderer`](../../src/client/java/com/nullandkale/nullspace/render/effects/DroneTripRenderer.java)): a small lit body with a glowing point that stays visible far out, easing out of the bay and into it. While it mines, a pulsing beam runs from the drone, holding two blocks off the surface, to the rock; a fetch shows a green glow instead. The drones are not entities, so nothing is loaded or tracked for them at 400 blocks, and the server never reads the picture back.

## Valuable places

Farms make some places worth much more than others, and on a server everyone shares one chart, so those places draw players and become places people want to hold.

- **The crowded system.** The chart has Sol and four random systems, whose planet counts come from the bands 1–2, 3–4, 5–6 and 7–9, one each ([star systems](star-systems.md)). So every world has exactly one crowded system of seven to nine planets. Planet types are set by distance from the star (lava, desert and toxic close in; ocean and jungle in the middle; ice and barren far out), so the crowded system is the one most likely to hold every type: fuel, ore and gems in one place.
- **Nebulae.** With rocks by zone, every stack of TNT starts in a nebula, and nebulae are stepping stones on long routes.
- **A free-for-all, for now (owner, December 5).** No zone can be claimed. Fields are large, so several crews can mine one at once, and what holds a place comes down to ship cannons and turrets. A player's station stays protected as it is: visitors cannot open its storage or use its machines ([station reference](station-reference.md)). Farms on a planet's surface have no protection of their own; server owners who want land claims use a claims mod.
- **Collision may be needed.** Ships today avoid bodies and each other instead of colliding: there is no impact damage, and asteroid fields are obstacles for routing only ([ship navigation](ship-navigation.md)). Contested fields with cannons in them may need real collisions, between ships and with rocks. That is its own design, not part of this one.
- **What limits crowding.** Each player's chunk-loaded machines (5 by default on a server), and how fast rock fields come back ([rock regrowth](#rock-regrowth)).

### Pad holding

Landing needs a free registered pad, and pads have no owner ([`PadRegistry`](../../src/main/java/com/nullandkale/nullspace/gameplay/pads/PadRegistry.java)). A ship parked on a pad blocks it for as long as its owner or any crew member is online; only after all of them have been offline for an in-game day may anyone store it away ([abandoned ships](ship-recall.md)). A group can therefore hold a pad indefinitely by lifting off only when a friend is ready to land, whose request reserves the pad as it frees. Each planet's first pad is the starter pad near its origin, and any other pad must be built on the surface, so **holding a planet's only pad closes the planet**: nobody else can land to build another.

- **No eviction (owner, December 5).** Pads stay unowned; a parked ship leaves when its crew lifts off or when it is abandoned. Holding a pad is a real way to hold a place, at an outpost or anywhere else.
- **The way past a held pad is a found Pad Package (owner, December 5)**, which lands the ship at the nearest generated pad instead of the starter pad: a village port on Terra, or a hab's pad on any planet. It is not craftable; it is found in station loot. See [the Pad Package](procedural-generation.md#pad-package), built in 0.10.0. Holding a planet's pads then costs the holders something only as long as nobody has found a package.

## Rock regrowth

**Decided (owner, December 5): each field regrows at a fixed rate, the same in single player and on a server.** Broken rocks re-form one at a time over world time, back up to the field's full count, and never beyond it. A zone therefore yields a fixed amount per in-game day: all of it to a player alone, and shared between everyone mining it on a server, which is what makes a rich zone worth being in. In single player, world time passes only while the game runs, so a field regrows while the player plays. This is how the world refills, like a crop growing; it does not limit how fast anyone mines.

- **Large fields.** *Proposed:* nebula and rogue planet fields are as large as an asteroid field's (about 1,300 rocks), so a contested zone holds room for several crews.
- **The rate.** *Proposed:* set in playtest so that a field fully mined out is back in about a week of in-game days, and one drone barge working a field alone takes rocks out a little faster than they come back.
- **Saved state.** Each broken rock is saved with the world time it broke, and is back once its time has come; nothing ticks while nobody looks, and the renderer and the drones both read the same list.

**Built (December 6).** A region's saved view holds two lists: the broken rocks, and the time each comes back, in the order they come back. Rocks return at a fixed interval, a week divided by the region's rock count (about 130 ticks for a field of 1,300). No rock returns sooner than an in-game day after it broke, and each returns at least one interval after the rock queued before it. The whole field therefore comes back in about a week and a day, one rock at a time, however fast it was mined. The day's rest came from testing. Without it, a rock broken while no others were waiting came back after one interval: six seconds in a large field. A rock just shot would reappear in front of the ship, and drones parked in one spot would keep mining the same few rocks. With the rest, the rocks cleared around a ship stay cleared while it is there. The lists are trimmed whenever the region is read, so nothing ticks, and every change raises the region's revision, so viewers are sent the new list.

## Chunk loading

**What a ticket costs (Minecraft 26.3).** A chunk ticket carries flags: loading (in memory), simulation (blocks, entities and random ticks run) and keep dimension active. `/forceload` sets all of them. A level with no players and no active ticket stops ticking entities after 300 ticks. A farm's cost is which flags it holds and for how long.

**Who gets it.**

- **Single player:** every machine is loaded while it has work. The host of an integrated server keeps this when the world is opened to LAN; the limit applies to guests.
- **A server:** each machine's screen has a chunk loading switch. Switching it on counts against the player who switched it; switching it off or breaking the machine frees the place. At the limit, the switch refuses and names the player's loaded machines and where they are. A machine without it runs only while a player is near, as vanilla does. **A switched-on machine keeps running while its player is offline (owner, December 6)**; the limit bounds the cost.
- **The limit** is a game rule, `nullspace:chunk_loaded_machines` (`/gamerule nullspace:chunk_loaded_machines 3`), default 5; 0 turns machine chunk loading off for players. A game rule rather than a config file, because vanilla already gives server owners the command for it. Lowered below what a player has switched on, their earliest switches stay loaded and the rest wait for room ([`FarmMachines.keptLoaded`](../../src/main/java/com/nullandkale/nullspace/gameplay/farms/FarmMachines.java)).

**Only while there is work.** A loaded machine holds its ticket only while it can make progress, and releases it when it has no fuel, no drones, no TNT, nothing planted or to plant, or a full output. How long it runs unattended is set by what it holds, not by a timer: a laser fires at most 64 times between visits.

**Which flags.**

- A **Tree Farm** holds simulation on its ring's chunks (up to 3×3 for the largest ring, 4×4 where it straddles chunk edges): its saplings grow by vanilla's random ticks. Random ticks need one ticket level more than loading, so the ring's neighbouring chunks are loaded too, but nothing ticks in them. It keeps no dimension active, so its drones, which the farm system moves itself, need no entity ticking.
- A **Mining Laser** needs no simulation: each shot is a direct block edit made by the farm system, so it holds a loading-only ticket on the one to four chunks its shaft covers, and its planet can go idle between shots.

**The farm system** is a managed server system ([lifecycle](lifecycle.md)) that owns every machine's ticket and saved state, and re-takes the tickets of loaded machines when the server starts. A machine's work across ticks is an operation ([operations](operations.md)).

## Balancing

Every number in this design is a placeholder; this is how they get set. Each lever is checked against a story in [player stories](player-stories.md#d-outposts-and-farms), which names the number a playtest records.

**Measure in player time.** Every output is compared as real minutes of play per unit (a stack of charcoal, a stack of TNT, a stack of ore), three ways: gathered by hand in vanilla, made by a farm, and flown for.

**The rules the numbers must keep.**

1. **A farm beats hands, but costs a trip.** Per real hour it makes more than a player gathering by hand, and it costs gems, which come from far away, plus the trip to build it. It should repay its setup within one long trip.
2. **Being there beats automation.** Flying and shooting mines several times faster than drones; drones only fill time the crew is aboard anyway.
3. **Far beats near.** A farm's place must matter: a laser far out yields about twice one near Sol, and gems come mostly from far worlds.
4. **Output matches what is used.** A tree farm makes about what the ship burns on its route; a laser about what ships, machines and upgrades take. Chests that fill and are never emptied mean a farm makes too much.
5. **Processing fills a journey.** A full farm's haul takes a modest hopper-fed smelter row about one journey to work through.

**The levers.**

| Lever | Placeholder | Checked by |
| --- | --- | --- |
| Geode rate | one chunk in `192 / score` (was `96 / score` until the December 12 playtest) | D1 |
| Gem costs | 1 for a Tree Farm or Drone Bay, a gem block for a laser | D1, D2 |
| Drones per slot | 8 | D2, D4 |
| Ring size | up to 32 blocks of floor each way, as a pad | D4 |
| Generator draw | while drones are out, or per laser shot | D2, D4, D6 |
| Output store | the containers touching the machine | D3 |
| Laser core and sweep | 3×3×3 core, ore out to 8 blocks | D6 |
| TNT per shot | 1 | D6 |
| Rock yield, hits to break | grows with a rock's size | D7 |
| Drone Bay reach | 400 blocks, to the rock's surface | D7, D8 |
| Drone trip | 20 seconds at the rock, flying at 10 blocks a second each way, 8 drones | D8 |
| Field size, regrowth | about 1,300 rocks; back in about a week of in-game days | D9 |
| Chunk-loaded machines | 5 per player on a server | D3 |
| Pad Package rarity | one treasure chest in 3 from danger 1, nowhere else (December 7; was also one bridge or cargo chest in 16) | D9 |

## Review galleries

Operators build two galleries for review, each on a grass field in the Overworld, rebuilt in the same place on each visit:

- **`/nullspace shipyard farms`** ([`FarmGallery`](../../src/main/java/com/nullandkale/nullspace/dev/gallery/FarmGallery.java)), going east: a Tree Farm on its ring with a giant jungle tree, a birch, a spruce and a sapling, four drones out and a generator; a Mining Laser on a mound of stone and ore with TNT and a generator, firing into the chest on top; and a Drone Bay between two double chests with drones in its slot, a stack of charcoal blocks, and the six new items in frames on the wall behind. Both farm machines belong to the player who ran the command and are started. The bay stands idle, since it works only aboard a ship among rocks.
- **`/nullspace shipyard pads`** ([`PadGallery`](../../src/main/java/com/nullandkale/nullspace/dev/gallery/PadGallery.java)): a hab's pad as the hab builds it, the same pad wrecked as a landing wrecks it, and a Pad Package in a frame between them. Neither pad is registered.

The mining bay is in `/nullspace shipyard rooms` with the other station and ship rooms. [`FarmGalleryGameTest`](../../src/gametest/java/com/nullandkale/nullspace/dev/gallery/FarmGalleryGameTest.java) and [`PadGalleryGameTest`](../../src/gametest/java/com/nullandkale/nullspace/dev/gallery/PadGalleryGameTest.java) check what each builds and that a second build replaces the first.

## Not in this design

- **Farms on ships.** A machine on a ship would draw from the ship's power bus as a new kind of load; the first version runs from a generator on the ground.
