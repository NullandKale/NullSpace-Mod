# Procedural generation: design and status

The galaxy should be worth exploring: sites that look good inside and out, vary between visits, get more dangerous further from Sol and reward the fuel it costs to reach them. This document records the design decisions behind generated content, the pipeline every site follows, and what is built and what is not. The pieces are described in [orbital population](space-world-generation.md), [FTL journeys](ftl-journeys.md), [the ship generator](ship-generator.md) and [station generation](station-generation.md).

The brief is to add as little to Minecraft as possible: reuse structure templates, loot tables and mobs with equipment wherever they fit, and add a few blocks and mobs only where vanilla cannot do the job.

## Decisions

| Topic | Decision |
| --- | --- |
| Exteriors | Exteriors matter as much as interiors |
| Threats | One new robot mob (the repair bot), plus space-themed versions of existing mobs. No turrets |
| Repair bot | Always hostile on derelicts. A friendly one aboard the player's own ship is later work |
| Hull plating and scrap | None. Generated builds use cheap vanilla blocks. Demolishing a wreck is allowed and must not pay out valuable blocks |
| New ores | None for now. Vanilla resources placed by planet type, and rare vanilla loot, do the job |
| Nether and End | Both stay reachable by portal as in vanilla. The game adds to Minecraft and never takes away |
| Danger | The zone's difficulty score, capped at 3: a planet's type plus its hops from Sol on the [galaxy chart](star-systems.md#danger) |
| Site reset | A reset disposes of everything in the site's bounds, player blocks included. Player stations and bases outside the bounds are never touched |
| Persistence | Random sites between FTL locations vanish. Fixed sites reset after 2.5 in-game days with nobody in the zone |
| New blocks and ores | Allowed, very sparingly |

## One pipeline for every site

1. **Context.** World seed, place, zone and danger 0 to 3.
2. **Archetype.** What the site is.
3. **Layout.** Pieces chosen and joined for that archetype, in a manufacturer's style.
4. **Condition.** Damage, breaches that leak air, dead power and sealed sections, using the real air and power systems. More danger is worse condition.
5. **Contents and threats.** Loot tables and mobs for the archetype and danger.

Ships, stations and habs cover steps 2 and 3 by being *generated* from rules (see [the ship generator](ship-generator.md) and [station generation](station-generation.md)), and steps 4 and 5 run on derelicts as described below, with the damage of a derelict's history ([`DerelictDamage`](../../src/main/java/com/nullandkale/nullspace/worldgen/condition/DerelictDamage.java)). There is no path that assembles hand-made pieces; it was removed unused, with its authoring commands.

## Exteriors and materials

A good exterior has a clear silhouette from 30 blocks (a distinct nose, body and engine section, not a plain box), two or three exterior materials per manufacturer plus one accent colour, visible function (engine bells, cargo doors, antennae, docking collars, rows of lit windows) and damage that shows outside (torn plating, missing sections, scorch marks). Generated hulls are bevelled with engine pods and an accent stripe; swept wings, fins and landing gear are not built (see [the ship generator](ship-generator.md#not-yet)).

Generated builds use a **cheap vanilla palette**: stone bricks, smooth stone, deepslate, terracotta and concrete colours, glass and lamps. No metal or gem blocks (iron, gold, copper, diamond, emerald, netherite), so tearing a wreck apart yields only cheap blocks. [`GenerationPalette`](../../src/main/java/com/nullandkale/nullspace/worldgen/blueprint/GenerationPalette.java) enforces this, and a test checks it for every generated ship.

## Threats and danger

| Danger | Where | Threats |
| --- | --- | --- |
| 0 | Sol | None |
| 1 | Near systems | Lost crew (zombies in space suits) |
| 2 | Mid systems, nebulae | Adds a skeleton and a repair bot |
| 3 | Far systems, black holes, pulsars | Three zombies, two skeletons, two repair bots |

**Lost crew** are the suited crew types ([`SuitedCrew`](../../src/main/java/com/nullandkale/nullspace/content/entity/SuitedCrew.java)): a zombie, zombie villager, skeleton, stray and wither skeleton that always wear the space suit (8% drop chance per piece) and carry a crew name. Like all our mobs they have a 50 percent chance at one raw item when a player kills them ([planet resources](planet-resources.md#mobs)). They keep their ordinary AI and do not need air. **The repair bot** is the one new mob: a small hovering drone with 16 health and a 3-damage attack that flies but cannot pass through walls, and patches itself and nearby wounded crew for 2 health every 2 seconds. It drops iron nuggets and sometimes redstone or copper. Repairing the derelict's blocks is a later addition. Threats appear once, when a player first reaches an unclaimed derelict's zone, and persist. The counts are in [FTL journeys](ftl-journeys.md#danger).

## Rewards

Fuel is the main reward everywhere. Everything else is vanilla, made rare by where it comes from.

**Site loot** comes from vanilla loot tables per room use and per danger (see [rooms and resources](ship-rooms-and-resources.md#searching-a-derelict)): treasure at danger 1 to 2 adds enchanted books, golden apples, diamonds, shulker shells and armor trim templates, danger 3 adds echo shards, totems of undying, the netherite upgrade template, enchanted golden apples and music discs, and black holes and pulsars add elytra and nether stars.

**Progression.** Upgrade tiers need materials from far away: a System Upgrade needs iron, circuit boards and redstone (Tier I), an Advanced one needs amethyst (Tier II), and an Exotic one needs netherite scrap or echo shards (Tier III). Since engine range comes from upgrade tier ([fuel and power](ship-fuel-and-power-design.md#upgrades)), reaching further needs materials from further out.

**Planet resources** (built): each planet type has signature ores, its own plants and mobs, and a difficulty score; see [planet resources](planet-resources.md).

## The Nether and the End

Both stay reachable by portal exactly as in vanilla. **The End by ship:** once someone builds and registers a pad in the End, it appears as a landing destination for ships in Sol / Terra orbit, and only there ([`PlanetSurfaces.surfaceOf`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/PlanetSurfaces.java)). A ship launched from an End pad returns to Terra orbit. Until a pad exists, there is no ship route to the End.

## Site catalog

| Where | Archetypes | Status |
| --- | --- | --- |
| Orbit zones | Derelict freighters and survey ships | Built |
| Orbit zones | Abandoned stations, mining outposts at asteroid fields, research stations near nebulae and pulsars, smuggler hideouts | Not built |
| Between FTL locations | Distress calls, drifting cargo, an abandoned growing station | Built |
| Planet surfaces | Crashed ships, outposts, research domes, mining camps, ruins and supply caches, with a set for each planet type | Not built |

For surfaces the intended density is one guaranteed site within about 200 blocks of each landing pad, and further sites on a coarse grid of roughly one per 300 to 500 blocks.

### Pad Package

**Redesigned December 5 (owner)**, as the way down when a planet's pads are held ([pad holding](planet-farms.md#pad-holding)). It finds a generated pad instead of making a new one, and is found instead of crafted.

- **What it finds.** Used aboard a ship in orbit of a landable body, it sets the ship's destination to the nearest generated pad on that body that is free: a **village port** on Terra ([`VillagePorts`](../../src/main/java/com/nullandkale/nullspace/worldgen/sites/VillagePorts.java) builds one beside about one village in three), or a **hab's pad** on any planet.
- **A village port holds a wreck (owner, December 10).** A tiny ship that crashed on the port's pad stands on it: one of the three tiny ships, chosen by the port's seed, with the crash start's damage (broken machines and hull wounds, [`CrashDamage`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/CrashDamage.java)) and its Ship Controller whole ([`VillagePorts`](../../src/main/java/com/nullandkale/nullspace/worldgen/sites/VillagePorts.java)). It is no one's ship. The pad itself is whole and registered, but the wreck fills it, so no ship can land there from orbit. (Until December 11 no port's pad had ever passed the pad check: its floor was smooth stone and its Pad Computer stood beside the ring, not on it. The floor is grass now, and the hut's east wall, with the computer in it, stands on the ring.) A player on the ground clears it: rebuild its broken machines, open its controller to make it their ship as with one they built, and fly it off; or break it up. It is how a vanilla world first shows a player a ship ([player stories](player-stories.md#b-starting-in-vanilla-minecraft)). A Pad Package that picks the port clears the wreck from orbit when it sets the course, as a hab's pad is wrecked by its landing: the wreck's blocks are blown off the pad and the player is told.
- **Habs get pads (owner's direction).** Each hab gets a registered pad outside its box, lined up with its entrance, built with the hab (see *Not beside the door* below). Hab sites are a pure function of the world seed, one per 768-block cell ([`HabSites`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/HabSites.java)), so a hab's place is known before it exists, and every planet with habs has landing places beyond its starter pad.
- **A hab pad is wrecked by the landing (owner, December 5).** Landing on it does to the pad what the [crash start](crash-start.md#generation-methods) does to its pad: 35 percent of the ring blown away, a broken Pad Computer, and explosions around the outside that leave craters, with the ship's footprint shielded so the ship itself is unharmed ([`CrashSites`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/CrashSites.java)). The pad is no longer registered. To land there again, or to make it an outpost, the player rebuilds it: mend the ring and replace the computer. So each hab gives one free landing, and a held planet opens by one site per package.
- **A repair kit at every hab pad (playtest, December 12).** A crew that landed unprepared was stranded by the wrecked pad, which was no fun. Each hab keeps a chest just inside its surface door, against the wall two to four cells to one side ([`HabStructure.kit`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/HabStructure.java)). It holds cobblestone for the whole ring (132, more than any wreck takes) and a Pad Computer ([`HabPads.stockKit`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/HabPads.java)). A site with no hab keeps its kit on the ring beside the computer, where the blasts never reach. The pad itself is wrecked as before; reaching the hab is enough to mend it and fly out. A mended pad is the player's, and no landing wrecks it again: only a site's own pad is wrecked, and only by its first landing. The Pad Package's course message says where the kit is.
- *Proposed:* "nearest" is measured from the planet's starter pad, so each package opens the next site outward. A site not built yet is built by the package's use, as an operation, and the landing goes ahead when it is ready.
- **Not craftable.** Found only in treasure chests (December 7; see *Where it is found* below).
- It is consumed when the destination is set, and fails without being consumed if no free generated pad can be found.

**Built (December 6, 0.10.0).** Claude's choices, to tune in playtest:

- **Hab pads** ([`HabPads`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/HabPads.java), built by [`NaturalHabs`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/NaturalHabs.java)). A 32 by 32 dirt floor in a cobblestone ring, three blocks outside the hab's box on the side nearest its entrance and lined up with the entrance, with the Pad Computer on its west ring. **Not beside the door (owner, December 6):** a hab is a station whose box covers its whole underground footprint and rises through the entrance pavilion, and a ship landed inside that box would share the hab's air and systems. The entrance hall is in the middle of the footprint, so the pad is 50 to 250 blocks from the door, depending on the hab's size. The floor is level with the highest ground or water under the ring, with stone filled below and 40 blocks of air cleared above, so the pad stands on a plinth on a slope instead of sinking into a pit (seen in the first screenshot). Its blocks are part of the hab's build, so the checks that refuse a site (inhabited chunks, another vessel or pad, the world's border) cover the pad too, and the terrain cover that hides the rooms leaves its columns alone. It is registered as "Hab X Z" when the hab is built, and its id is kept in the hab's record. Habs built before 0.10.0 have none.
- **The wreck** ([`HabPads.landed`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/HabPads.java), called by [`TravelService`](../../src/main/java/com/nullandkale/nullspace/gameplay/travel/TravelService.java) once a landing has moved the ship). The crash start's damage, shared through [`CrashSites.wreckRing`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/CrashSites.java) and its blasts, which now spare the hab's box as well as the pad. Landing on any other pad changes nothing.
- **The package** ([`PadPackages`](../../src/main/java/com/nullandkale/nullspace/gameplay/pads/PadPackages.java)). Used aboard a ship in space whose zone has a surface, and not while cruising. "Nearest" is measured from where the starter pad is made: Terra's spawn, a planet's middle, so pads players build do not move it. The search looks at hab cells within 4 cells (about 3,000 blocks), only on a generated planet surface (a flat world has none: [`NaturalHabs.surface`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/NaturalHabs.java)), and, on Terra, village regions within 4 regions, nearest first. A hab not planned yet is planned and built, and the search waits for it. **In a world with structures turned off (owner, December 6)** no hab is built: the site gets only its pad, where the hab's would stand (the hab is planned to find the place, with the same site checks), registered as "Landing X Z" and wrecked by the first landing like a hab's pad ([`NaturalHabs.consider`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/NaturalHabs.java) with `padOnly`). A village region chosen for a port whose chunk has not loaded is checked for a village from its structure starts, and the port is built if there is one. The first pad that is free and big enough for the ship becomes its destination; village ports are 16 by 16, so a larger ship passes them. The package is taken when the search starts and given back if nothing is found, or if the ship leaves orbit, to the player or else beside the helm. The search is saved on the ship and taken up again after a restart.
- **Where it is found** ([`generate_site_loot.py`](../../scripts/art/generate_site_loot.py)). One treasure chest in 3 from danger 1, and nowhere else, so no vessel or hab holds more than one. Up to 0.10.1 it was also in one chest in 16 of a found vessel's bridge and cargo hold and of a journey site's cargo, with one treasure chest in 6, and five came out of one derelict ([playtest, December 7](../history/playtest-2026-12-07.md)).
- **What it says (December 7).** It speaks of searching for a hab, since a hab has one pad and nobody in it to clear one: "Pad Package activated: searching Luna for a hab to land at." (on Terra "a hab or a village"), then while a site is built "Found a hab. Locating its landing pad: stand by in orbit.", then "Course set for Hab X Z's landing pad at x, z. The pad is wrecked: you will set down on what is left of it. A repair kit to mend it is just inside the hab's door." (for a site with no hab, "on its ring beside the Pad Computer") Otherwise "This ship's Pad Package is already searching.", "The Pad Package searched Luna and found no free landing pad." or "The ship left orbit, so the Pad Package stopped searching." Up to 0.10.1 it spoke of hailing landing beacons and a pad crew clearing the pad, and said the pad would not survive the landing.

*Superseded:* the earlier design placed a new pad at a random clear spot at least 1,000 blocks from every other pad, crafted from a Pad Computer and a diamond.

## Persistence and reset

- **Journey sites** exist only while a signal is live, and vanish afterward. ([`EncounterSites.vanish`](ftl-journeys.md#how-a-signal-exists).)
- **Fixed sites** reset 2.5 in-game days after a player last left their zone, rebuilding the blocks and rolling a new variation of damage, loot and mobs ([orbital population](space-world-generation.md#persistence-removal-and-reset)). A site never resets while a player is in its zone.
- A derelict a player claims becomes their ship and stops being a site.

## Status

| Step | What | State |
| --- | --- | --- |
| 1 | Palette test and review galleries | Built (the earlier authoring commands and marker blocks were removed unused) |
| 2 | Foundations: cheap palette, chart-based danger, loot tables by room and danger, site reset, End pads, upgrade materials | Built |
| 3 | Shipyard exteriors | Superseded: ships are generated. Further exterior variety is open |
| 4 | Orbit sites with condition | Generated: derelicts, stations and station tiles. The kit and assembler path was removed unused |
| 5 | Planet sites, resources by planet type, the Pad Package | The Pad Package and hab pads are built (0.10.0); planet sites are not |
| 6 | Journey sites with ambushes | Built |

Later ideas: ship weapons using copper, iron, gold and diamond as ammunition (each stronger and costlier), a friendly repair bot on the player's own ship, and hostile ships with an AI pilot.
