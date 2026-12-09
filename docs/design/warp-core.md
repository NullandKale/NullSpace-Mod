# Warp core

Status: built December 8 ([as built](#as-built-december-8)). Written November 14 from a design talk; [the design](#the-design-decided-december-7) settled the questions that were open on December 7.

## Why

Stations need a better power source, and player-made stations need something hard to get so that they are an end-game goal. Today a station's power comes from generators and batteries ([`PowerBus`](../../src/main/java/com/nullandkale/nullspace/model/power/PowerBus.java) shares it between the systems). The nether star already exists only at the top of the loot: it is in the singularity treasure at danger 3 (pulsar and black hole sites), so it is rare and tied to danger without any extra gate.

## Decided November 16

The warp core is a **tier 1 reward**, not a prize: every station has to have one, and its job is to make building a station expensive. Player-made stations cannot be finished without one. The later rewards (a hab's golden apple tree, the repair bay, the salvage turret and the portable beacon) are in [habs and what space is for](habs-and-rewards.md).

## The idea

The November 14 idea, kept for its reasons. Where it differs (a crafted block, one beam straight up), [the design](#the-design-decided-december-7) holds.

- A **warp core** is a custom beacon, built, not crafted, from colored glass. It takes on the color of the glass. It uses a nether star, powers its station and gives a beacon effect to it, and a station needs exactly one.
- Generated warp cores (in derelicts) only ever use bright colors. A player can build any color.
- The core's beam is a thing to deal with: **the beam may touch vacuum but may never touch breathable air** in the station's air system. If it ever touches air, containment has failed, and the core spawns **violet slimes and violet blazes in the core's color** until the leak is sealed. Sealing a gap with glass or a solid block fixes it, which keeps it Minecraft-like.
- The beam may travel in more than one direction (all six, or four); how many is undecided, and so is exactly how it is blocked.
- A derelict's damage pass can punch holes in a core's shaft, so a wrecked station can come with a leaking core.

## Stowaways connection

The violet slime and violet blaze exist already ([`Stowaways`](../../src/main/java/com/nullandkale/nullspace/content/entity/Stowaways.java)), placed for now in danger 3 derelicts. Their texture is a fixed violet. A core of any color needs the mobs tinted per instance, which means a grey base texture and a color stored on the entity (like a dyed sheep), drawn by [`StowawayRenderers`](../../src/client/java/com/nullandkale/nullspace/render/entity/StowawayRenderers.java). The vanilla slime and blaze are untouched, so planets and the Nether stay vanilla.

## The design (decided December 7)

Stations are taken or built, and claimed with a heart ([crews and claims](crews-and-claims.md#hearts)). A lit warp core is a station's heart, so a living station still costs a wither killed once.

1. **Generated stations have a core, burnt out.** A nether star relights it.
2. **A player's station gets a Warp Core block,** crafted around a nether star as vanilla crafts a beacon.
3. **A lit core** is the station's heart, and gives the station power with no fuel, about as much as eight generators, and a beacon effect. Generators stay: a station runs on them before its core is lit.
4. **The beam goes straight up,** as a vanilla beacon's does, through glass, and stops at a solid block. If any cell of the beam is breathable air in the station's air system, containment has failed.
5. **A failed containment** spawns breach monsters (the violet slime and blaze, in the core's color) slowly, up to a cap, until the leak is sealed with glass or a block. A wreck's damaged shaft can come leaking, so relighting it may mean sealing it first.
6. **The color** is set by the stained glass the beam passes through, and is for looks only.
7. **Stations only;** a ship carries no core.
8. **A raid that breaks a core out** gets it as an item with its nether star kept: the prize. Breaking it out cracks containment as above. Stealing a generated station's core does the same, as decided November 16.

## As built (December 8)

The Warp Core block and its rules are in [`WarpCores`](../../src/main/java/com/nullandkale/nullspace/gameplay/warpcore/WarpCores.java); the beam is traced by [`WarpCoreBlockEntity`](../../src/main/java/com/nullandkale/nullspace/gameplay/warpcore/WarpCoreBlockEntity.java).

- **The recipe** ([`warp_core.json`](../../src/main/resources/data/nullspace/recipe/warp_core.json)): three glass on top; machine casing, nether star, machine casing in the middle; three obsidian on the bottom.
- **A lit core** gives its station 128 power with no fuel, used before any generator burns. Every four seconds it gives Haste I and Regeneration I to the claim's crew aboard, or to everyone aboard while the station is unclaimed.
- **The beam** goes straight up through glass and stops at a solid block. Stained glass sets its color; it is violet by default.
- **Containment fails** when any cell of the beam is breathable air in the station's air system. Breach monsters, the violet slime and blaze tinted the beam's color, then come through as from a vanilla spawner: at most 6 in the room, and ones that wander out do not count, so a leak has to be sealed with glass or a block.
- **A lit core broken out** comes away as a lit item, nether star kept, and leaves a **cracked socket** that leaks the same way until any block fills it. A burnt-out core leaves no crack.
- **Generated stations** have a burnt-out core in engineering under a glass shaft ([`StationBlueprint`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationBlueprint.java)). A derelict's shaft is cracked: the glass just above its core is missing. A nether star used on a burnt-out core relights it.
- **A player's station** is deployed with a lit core, which stands in its arrival hall once that is built ([stations](stations.md#build-your-own-station)). The core is the station's heart ([crews and claims](crews-and-claims.md#stations-as-built)).
- **Sol's station** is a protected wreck: it keeps its crews and loot, nobody breaks or places blocks there, and its core never fails containment.
