# Planet resources: what each world is for

**Status: built in 0.10.0 (December); the alien plants were added December 7 and 8.** The decisions below are the owner's, from the November 25 discussion. Anything marked *proposed* is Claude's proposal: it stands and gets built unless the owner changes it, now or after a playtest. Numbers are placeholders to tune in playtests. What a new player has, finds and is told at the start is in [the first hour](first-hour.md). The build order is in [the build plan](../history/first-hour-build-plan.md).

NullSpace adds the ship and the places; Minecraft supplies the things. A planet is worth visiting for which vanilla things it has, and a harder planet is worth more. The mod stays minimal and plays well with other mods.

## Decisions

**Planets and ores**

- Every planet needs a reason to go there instead of the Overworld: each is at least slightly richer than the Overworld in some ore. Ore richness is one of the main reasons to go to harder planets.
- Richer means **bigger veins, not more veins**.
- Each planet has **one difficulty score** from its world type and its distance. The score sets how rich it is, and the same score is used everywhere a difficulty is needed.
- **Distance counts hops, not light-years.**
- The score enlarges only each type's **signature ores**.
- The surface lift (veins raised toward the surface) follows the score, at about half today's strength.
- The score's numbers come from playtesting. Any first numbers are placeholders.
- A player must be able to leave whatever planet they crash on, and leaving needs everything the recipes call for, wood included.

**Plants**

- **No vanilla plants on airless planets:** none generates there, glow lichen included. Each airless type has its own alien plants instead ([plants](#plants)).
- **Plants need oxygen.** Nothing grows in space or on an airless planet. Plants in a ship or hab room with air grow normally.

**Toxic**

- Toxic gets its own set of biomes. No poisoned-air mechanic.

**Fuel**

- Fuel is a resource to manage, like air and food.
- Planets can offer different fuels. Lava is fine as fuel: buckets and inventory space limit it, and vanilla already has lava generators. Wood and charcoal on breathable planets stay a comparable fuel.
- 8 coal should run a small ship for about an hour (a working target), and a simple countdown shows how much running time is left. The fuel economy is designed, and investigated, in [ship fuel and power](ship-fuel-and-power-design.md#fuel-as-a-resource-to-manage-november-25).
- Starting fuel: 8 coal per generator.

**Mobs**

- Mobs drop too much, but should keep dropping something: fewer items, and raw (sand, not glass; sticks and redstone, not torches).
- One drop table per mob. **A mob's drops belong to the mob, not to where it is**, as in vanilla.
- The suited zombies, skeletons and the rest are **our mobs**, and become **their own mob types** (as vanilla has the Husk and the Stray).
- Breathable planets: regular mobs are the norm, with ours mixed in. Unbreathable planets: no regular mobs.

## The difficulty score

*Proposed placeholders, to be tuned in playtests.*

**Score = type points + hops.**

| Type | Points |
| --- | --- |
| Terra | 0 |
| Jungle, Ocean, gas giants | 1 |
| Desert, Ice, Barren, Toxic | 2 |
| Lava | 3 |

Hops are the jumps from Sol at the starting engine range ([`GalaxyPlan.hops`](../../src/main/java/com/nullandkale/nullspace/model/galaxy/GalaxyPlan.java)); a nebula, pulsar or black hole counts as one more. Every planet but Terra scores at least 1, so every planet beats Terra at something. *Built (chunk 1):* [`GalaxyPlan.score`](../../src/main/java/com/nullandkale/nullspace/model/galaxy/GalaxyPlan.java), read by the start menu and region danger; ore richness reads it through the danger band until chunk 2 rewrites it.

The score is used for:

- **Signature vein size:** 1 + 0.25 × score times Terra's. The number of veins stays Terra's.
- **Surface lift:** follows the score, at about half of today's (today 0, 16, 32 or 48 blocks by distance band).
- **The start menu's difficulty**, with a bigger ship making a crash easier ([choosing the starting planet](starting-planet.md#difficulty)).
- **Encounters and loot.** The region danger that sets derelict defenders, distress calls, site condition and loot becomes the score: around a planet, its score; away from planets, the hops alone. A nebula, pulsar or black hole counts as one more hop (the owner's decision, November 25).

## Signature ores

*Proposed.* The score enlarges these; every other ore stays Terra-sized.

| Type | Signature ores |
| --- | --- |
| Desert | gold, copper |
| Ice | diamond, lapis |
| Lava | ancient debris, quartz, gold |
| Ocean | copper |
| Jungle | iron |
| Barren | redstone, emerald |
| Toxic | copper, lapis (its dripstone caves keep vanilla's large copper veins at vanilla size; after the playtest of November 25 found them far too big, only its ordinary copper grows with the score) |

Every type keeps iron, copper, redstone and coal, so a crash can always be repaired ([escaping a crash](#escaping-a-crash)).

*Built (chunk 2):* [`SignatureOreFeature`](../../src/main/java/com/nullandkale/nullspace/worldgen/SignatureOreFeature.java) wraps a vanilla ore vein and grows it by [`OreRichness.veinSize`](../../src/main/java/com/nullandkale/nullspace/worldgen/OreRichness.java); [`generate_planet_surfaces.py`](../../scripts/art/generate_planet_surfaces.py) lists each type's signature ores as `nullspace:signature/<ore>`. Every planet's score, Sol's Ares and Luna included, is kept per dimension by [`PlanetDimensions`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/PlanetDimensions.java).

## Toxic

*Proposed.* A wet, rotten world: copies of vanilla's swamp and mangrove swamp terrain with every plant removed, so mud, clay and shallow murky water under a sickly yellow-green sky, with dripstone caves underneath. No air, like the other airless types, and no poisoned-air mechanic. Its signature ores are copper and lapis, and it scores as an airless type (2 points).

*Built (chunk 2):* the surface is swamp and mangrove swamp copies, mostly mud with patches of clay and a little coarse dirt, with murky water; underneath, a copy of vanilla's dripstone caves fills the depth range vanilla gives it. The sky is our renderer's: [`StarSystems.scene`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/StarSystems.java) gives a Toxic planet a visible atmosphere with [`AtmosphereProfile.toxic`](../../src/main/java/com/nullandkale/nullspace/model/optics/AtmosphereProfile.java) optics (it scatters red and green over blue, absorbs blue and is hazy), which nobody can breathe ([`PlanetSurfaces.breathable`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/PlanetSurfaces.java) is unchanged).

## Plants

None of vanilla's plants generates on an airless planet: trees, grass, flowers, dead bushes, cactus, sugar cane, pumpkins, mushrooms and glow lichen all go. No vanilla plant grows without oxygen: on an airless planet, in space, or in a ship or hab room without air. A plant in a room with air grows as normal. The alien plants below are the exception.

Before the alien plants, an airless planet offered no food and no wood of its own; both came from the ship ([soft-lock analysis](first-hour.md#soft-locks)).

**Alien plants (decided December 7).** Each airless type (Desert, Ice, Lava, Barren, Toxic) gets two to four alien plants: vanilla plants recoloured, as our mobs are recoloured vanilla mobs. Each drops what its vanilla relative drops, with its own block in the relative's place; the three berries and four caps are items of their own (owner, December 8: what a plant drops must match it). They grow without air, but only on their own world's ground, so they cannot be taken home to farm without air. One of each type's plants is a tree that drops logs, which ends the airless crash's want of wood and gives airless outposts food. Outside a claim they are anyone's ([crews and claims](crews-and-claims.md)). They make the alien worlds look different from each other on foot as well.

*Built (December 7):* [`AlienPlants`](../../src/main/java/com/nullandkale/nullspace/content/AlienPlants.java) registers 27 blocks; [`generate_alien_plants.py`](../../scripts/art/generate_alien_plants.py) recolours vanilla's textures (the grey leaves and grasses get their own tint, the rest have their greens and berries moved to a new hue, and a log's cut end takes the colour of its planks) and writes their models, loot, tags, recipes and worldgen, and the planet generation script lists each type's plants in its airless biomes.

| World | Tree | Small plants |
| --- | --- | --- |
| Desert | Rustwood, an acacia with rust-red leaves | Rust Berry Bush, Rust Bramble (the dead bush's kin) |
| Ice | Frostpine, a spruce with pale blue needles | Frost Berry Bush, Frost Fern |
| Lava | Cinder Fungus, a huge fungus of charred stems and an ember wart, grown on basalt | Cinder Roots, Ember Cap and Ash Cap (the red and brown mushrooms' kin) |
| Barren | Ghostbirch, a birch with grey-violet leaves | Dusk Berry Bush, Dusk Grass |
| Toxic | Blightwood, an oak with sickly yellow-green leaves | Blight Cap and Murk Cap (the mushrooms' kin), Blight Grass |

- **Where they grow:** on a world of their own type, with air or without, and nowhere else, not even in a room with air; elsewhere they stay as they are ([`PlantAir`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/PlantAir.java) asks `AlienPlants.atHome`). They stand on any solid ground (sand, snow, packed ice, basalt, gravel, stone, mud). A sapling grows its tree as vanilla's does, from random ticks or bone meal; the cinder fungus grows only with bone meal, on basalt, as vanilla's grows on its nylium.
- **What they drop (December 8):** what the vanilla relative drops, with the alien block where the relative drops itself. Leaves drop the alien sapling and sticks, and blightwood leaves apples. A bush, picked or broken, drops its own berries (Rust, Frost and Dusk Berries): food as sweet berries are, and they plant the bush, which has no item of its own, as vanilla's has none. A cap drops itself, and any two caps or mushrooms make mushroom stew, as two vanilla mushrooms do (the caps are in the mushrooms tag). Grass and ferns drop only themselves, with shears: wheat seeds would plant wheat, which no airless world grows. Roots drop themselves and brambles sticks. Logs and saplings burn and leaves compost as vanilla's do.
- **Wood (December 8):** each log makes the vanilla planks whose colour matches it, and its cut end is recoloured to that planks' colour while its bark stays alien (owner: a log's colour and its planks' must make sense). It is in that wood's log tag, so it makes four planks and charcoal as that wood does; bamboo planks come from no log, so blightwood has a recipe of its own and is in `logs_that_burn` itself. Every log burns as wood, the cinder stem included.

  | Log | Planks |
  | --- | --- |
  | Rustwood | acacia |
  | Frostpine | pale oak |
  | Ghostbirch | birch |
  | Blightwood | bamboo |
  | Cinder stem | dark oak |

- **How many** (Claude's numbers, to tune in playtest): rustwood and ghostbirch one tree in three chunks, frostpine and blightwood one a chunk, the cinder fungus three tries a chunk (only on basalt), a berry patch in one chunk in twelve, two patches of grass, ferns or roots a chunk, a few brambles a chunk, and a patch of each cap in one chunk in four.
- **Review:** `/nullspace shipyard plants` builds a plot for each world on its ground, with the tree grown by the world's own feature and every block on a labelled row, the log's planks beside it and the bushes young and ripe ([`PlantGallery`](../../src/main/java/com/nullandkale/nullspace/dev/gallery/PlantGallery.java)). It stands on Terra, which is no alien plant's home, so nothing in it grows.

*Built (chunks 2 and 3):* the generation script clears every airless biome's plants, in every step, keeping only its springs. [`PlantAir`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/PlantAir.java) decides where a plant may grow; [`PlantAirMixin`](../../src/main/java/com/nullandkale/nullspace/core/mixin/PlantAirMixin.java) stops random-tick growth, [`BoneMealAirMixin`](../../src/main/java/com/nullandkale/nullspace/core/mixin/BoneMealAirMixin.java) bone meal, and the golden apple tree grows no apples without air ([`TreeBlockEntity`](../../src/main/java/com/nullandkale/nullspace/gameplay/trees/TreeBlockEntity.java)).

## Fuel

What fuel buys today ([`FuelSystem`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/FuelSystem.java)):

| Use | Cost |
| --- | --- |
| Idling: the systems' power draw | 0.51 coal an hour per unit of draw; a small ship's idle draw of 8 is about 4 coal an hour |
| A jump within a system | 0.5 coal |
| A jump between stars | 1 coal plus 0.1 per light-year |
| A launch or landing | about 0.25 coal for a typical ship |

| Fuel | Where | Worth (coal = 1) |
| --- | --- | --- |
| Lava bucket | Lava seas | 12.5 |
| Dried kelp block | Ocean | 2.5 |
| Coal | ore on every type | 1 |
| Charcoal | from logs on breathable planets | 1 |
| Log | breathable planets | 0.19 |

Generators burn any vanilla furnace fuel and give back its container.

**8 coal is about two hours today.** In a crash in the Rivet Spark, one generator survives with 8 coal and the idle draw is about 8 (the bridge's Air Supply 4, controls 1, doors 1, scanner and camera 2), which runs the ship and its air for about two hours of play. The target is about an hour; when fuel runs out the Air Supply stops too, so this is also the ship's air timer. How long fuel takes to get on each planet is part of [the investigation](ship-fuel-and-power-design.md#investigation-how-long-fuel-takes-to-get-on-each-planet).

## Mobs

**Our mobs drop raw items, wherever they are.** *Proposed:* a player kill has a 50 percent chance of one item, equally likely raw iron, raw copper, redstone dust, sand or a stick, on top of the mob's vanilla drops. The repair bot always drops one. Never ingots, glass, planks or torches. Regular mobs keep their vanilla drops. The rate is a placeholder for playtests.

**Our mobs:** the six stowaways (ghost creeper, pale spider, pale cave spider, pale silverfish, violet slime, violet blaze), the repair bot, and new suited types: suited zombie, suited zombie villager, suited skeleton, suited stray and suited wither skeleton, each always in the suit.

*Built (chunk 4):* the five suited types are [`SuitedCrew`](../../src/main/java/com/nullandkale/nullspace/content/entity/SuitedCrew.java), dressing themselves when they spawn by any path; derelict crews use them ([`SiteThreats`](../../src/main/java/com/nullandkale/nullspace/worldgen/encounters/SiteThreats.java)). Every one of our mobs has its own loot table from [`generate_mob_loot.py`](../../scripts/art/generate_mob_loot.py): its vanilla kin's drops plus the raw pool, 50 percent per player kill, always for the repair bot. The location-based salvage (`AirlessCrews`) is gone; a suited vanilla mob already in a saved world keeps its suit and drops as vanilla. The repair bot's own copper ingot became raw copper, to keep "never ingots".

**Who spawns where:**

| Planets | Mobs |
| --- | --- |
| Breathable (Jungle, Ocean) | Vanilla mobs as normal, with ours mixed in at a small share |
| Airless (Desert, Ice, Lava, Barren, Toxic) | Our mobs only |

## Escaping a crash

What rebuilding costs, from the recipes. Raw materials for one of each machine a crash breaks, and the Pad Computer, which a crash always breaks:

| Machine | Iron | Copper | Redstone | Planks | Cobblestone | Sand (glass) |
| --- | --- | --- | --- | --- | --- | --- |
| [Engine](../../src/main/resources/data/nullspace/recipe/engine.json) | 7 | 6 | 1 | 3 | 14 | 0 |
| [Generator](../../src/main/resources/data/nullspace/recipe/generator.json) | 6 | 6 | 1 | 0.5 | 10 | 0 |
| [Air Supply](../../src/main/resources/data/nullspace/recipe/air_supply.json) | 7 | 8 | 3 | 4 | 4 | 1 |
| [Pad Computer](../../src/main/resources/data/nullspace/recipe/pad_computer.json) | 4 | 10 | 4 | 5 | 2 | 3 |
| **Total** | **24** | **30** | **9** | **12.5** | **30** | **4** |

On top of that come a crafting table, a furnace and pickaxes up to iron (about 10 planks, 11 cobblestone and 3 iron), and about 8 coal's worth of smelting. The wrecks give back about 40 percent of the machines' share. A small crash needs roughly 17 iron, 18 copper, 5 redstone, 3 sand, 17 planks, 40 cobblestone and some fuel. A larger ship breaks more machines and keeps more intact ones to move.

Where each comes from:

| Material | Breathable planets | Airless planets |
| --- | --- | --- |
| Stone | the kit's water and lava, the ground | the kit's water and lava, the ground |
| Wood | trees, the kit's sapling | each type's alien tree ([plants](#plants)) |
| Iron, copper, redstone | ore, our mobs | ore, our mobs |
| Sand | Desert's and Ocean's ground; Jungle's shores and the sand under its water | our mobs |
| Fuel | wood, charcoal, kelp, coal ore | coal ore, lava |

[`PlanetEscapeGameTest`](../../src/gametest/java/com/nullandkale/nullspace/worldgen/PlanetEscapeGameTest.java) reads the real recipe files and each type's ground, ores, seas and mob drops, and fails if any type has a material with no source. It is a native test so that it reads the recipes and the mob drops the game really uses.

**How much lies within the tether (survey, December 11).** The opt-in `repairMaterialsNearEachPlanetTypesLanding` in [`FirstHourSurveyGameTest`](../../src/review/java/com/nullandkale/nullspace/gameplay/start/FirstHourSurveyGameTest.java) counts, within 72 blocks of two spots on each type, the ore at any depth and the sand, logs and stone near the surface, and fails if a spot is short of a small crash's repair. Every type has thousands of iron, copper, redstone and coal ore blocks under each spot, and stone everywhere. Jungle has sand at both spots (16 blocks at one, its shores; tens of thousands at the other), so it needs no change. Wood is the one gap: at one of the two Toxic spots no tree stands within the tether, and on an airless world the alien trees are the only wood (the kit's sapling needs air). Ocean has no trees near either spot either, but it breathes, so the kit's sapling and dirt grow wood. *Open:* how an airless crash always has a tree in reach.

## How it worked before this design

Kept for the reasons behind the changes; the sections above describe the game now.

- **Planets are copies of vanilla biomes by type**, written by [`generate_planet_surfaces.py`](../../scripts/art/generate_planet_surfaces.py). Toxic uses Barren's terrain, biomes and ores; it differs only in name and chart colour. Luna is Barren and Ares is Desert.
- **Every type has the same ores**: coal, iron, copper, gold, redstone, lapis and diamond. Barren adds emerald; Lava adds ancient debris, quartz, Nether gold and magma.
- **Richness is by danger band.** [`OreRichness`](../../src/main/java/com/nullandkale/nullspace/worldgen/OreRichness.java) gives a planet more veins (1, 1.5, 2 or 3 times) and lifts them up to 0, 16, 32 or 48 blocks, by its danger (the score capped at 3). Chunk 2 changes this to bigger veins of the signature ores and half the lift.
- **Airless planets grow vanilla plants**, including trees in wooded badlands, ice spikes and frozen oceans, and nothing stops plants growing without air. *(Changed in chunks 2 and 3.)*
- **Sand is in Desert's and Ocean's ground.** Jungle's ground is grass, dirt and mud, but vanilla's sand patches lie under its water. *(Chunk 2 adds sand on its shores and makes the ground under its water sand.)*
- **Airless spawns** were vanilla zombies, skeletons, strays, zombie villagers and wither skeletons dressed in the suit when they appeared, plus the stowaways and the repair bot, and only on airless planets did they drop salvage (about 3.4 items a kill, as ingots, redstone and glass). Breathable planets spawned only vanilla mobs. *(Changed in chunk 4.)*
- **The region danger** is the zone's score capped at 3 (built in chunk 1; until then it went by light-years from Sol). It sets derelict defenders and their gear, distress calls, site condition and site loot ([star systems](star-systems.md#danger), [FTL journeys](ftl-journeys.md#danger)).

## What was built

- **Planet data** ([`generate_planet_surfaces.py`](../../scripts/art/generate_planet_surfaces.py)): signature ores per type with larger veins; no vegetation on airless types; sand on the jungle's shores and under its water; Toxic's own biomes.
- **Richness** ([`OreRichness`](../../src/main/java/com/nullandkale/nullspace/worldgen/OreRichness.java)): vein size and lift from the score instead of vein count and lift from the light-year band.
- **The score** in one place, read by richness, the start menu ([`StartDifficulty`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/StartDifficulty.java)) and region danger.
- **Plant growth** needs oxygen: no growth where the air system says there is none.
- **Mobs:** the five suited types as real mob types with their own loot tables; raw drops for all our mobs; airless spawn lists without regular mobs; our mobs added to breathable planets.
- **Fuel:** the idle burn and the countdown, after [the investigation](ship-fuel-and-power-design.md#investigation-the-fuel-economy).
- **Tests:** the escape test; updates to the richness, difficulty and mob drop tests.
- Existing worlds: worldgen changes apply only to new chunks. No reset or migration.

## Decided, not built yet

- **Other mods, later:** convention biome tags (`c:is_desert` and the like) on planet biomes, and what other mods' creatures do on airless planets.

## Open

Nothing waits on the owner: the proposals above stand until the owner changes them in review or after a playtest.
