# The first hour: supplies, the start message and soft locks

**Status (November 25): built** (chunk 6 of [the build plan](../history/first-hour-build-plan.md)), not yet playtested. The decisions below are the owner's, from the November 25 discussion. Anything marked *proposed* is Claude's proposal: it stands and gets built unless the owner changes it, now or after a playtest. Planets, ores, plants, fuel and mobs are in [planet resources](planet-resources.md); the stories this serves are in [player stories](player-stories.md). The build order is in [the build plan](../history/first-hour-build-plan.md).

## Decisions

**Supplies**

- Supplies take away the need to search the ship, and we want players to search and explore. So hand out as little as possible, and never leave a player soft-locked.
- **Things are placed around the ship to encourage searching:** in chests, on armor stands, in item frames.
- **The suit is on the bridge.**
- **No coal in the inventory.** Everything else goes in the ship.

**Soft locks**

- Soft-locked means effectively stuck. No food and no way to get food is a timer, and the suit matters for the same reason on unbreathable planets.
- Soft locks need analysis and more thought ([below](#soft-locks)).
- **Food is the limit on how long a player has before they must leave the first planet.**
- **A crashed player respawns on their ship:** every start sets an initial spawn point on the ship.
- **Wood on an airless planet comes from its alien trees** (December 7, [plants](planet-resources.md#plants)). The kit's sapling still needs a taller room with air.
- **A cabin keeps its air, and can lose it when doors are opened.** That is correct. Finding fuel is a need.
- **Canisters start empty**, and fill in 30 seconds in an Air Supply ([machine power model](ship-fuel-and-power-design.md#the-machine-power-model)). A crashed player on an airless planet fills one before going outside.
- **Recall cannot recover a crashed ship** that was never registered on a pad, and that is expected.
- **A crashed large ship that cannot power all its rooms** is correct and wanted.

**Messages**

- Messages are the only player guide, so they are hugely important.
- As few as possible, while still clear and giving the player what they need.
- **One message when the player starts.** No location-specific or triggered messages.
- Messages that answer a player's action stay (for example "Not enough fuel" on Engage).
- The start menu shows only the difficulty, no other text. *Built.*

## What each start gave before the first hour was built

From [`SpaceStart.giveSupplies`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/SpaceStart.java), `giveCrashSupplies` and [`CrashStart.hangBuckets`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/CrashStart.java):

| | Orbit start | Crash start |
| --- | --- | --- |
| Fuel | 8 coal in each generator; 16 coal in the inventory | 8 coal in each working generator |
| Food | 16 bread, in the inventory | 16 bread, in the inventory |
| Tools and stone | iron pickaxe, iron axe, 32 cobblestone, in the inventory | none |
| Kit | none | water bucket, lava bucket, oak sapling and dirt, in item frames by the helm |
| Air | the suit, worn | the suit, worn; one Air Canister in the inventory on a planet without air |
| Guide | the field guide, in the inventory | the field guide, in the inventory |

Messages today, each sent once when the start finishes:

- **Orbit:** "Welcome aboard *ship*. You are above *planet*. Use the Ship Controller to explore. Fuel is in the generator; food is in your inventory."
- **Crash:** "Your ship crash-landed on *planet*. Replace its burnt-out machines; the recipes are in your recipe book."
- **Only on the `/nullspace guide` command:** "NullSpace Field Guide: right-click the book. Contents and recipe links jump between pages." ([`FieldGuide`](../../src/main/java/com/nullandkale/nullspace/content/guide/FieldGuide.java)). It answers that command, so it stays.
- **Only on failure**, for the operator: "Your ship could not be set up…" and "Your starting ship could not finish setting up…". These stay.

## Placing things in the ship

Built in [`StartSupplies`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/StartSupplies.java). The player starts with an empty inventory, standing at the helm, in a cabin with air.

| Item | Where |
| --- | --- |
| The suit | on an armor stand on the bridge |
| Air Canister (airless crash and orbit start) | in an item frame by the main exit door; a starting ship keeps one more canister frame by each exit door |
| Bread | in the galley's chest (or the crew quarters', or cargo's) |
| Field guide | in the crew quarters, on a lectern if the room has one, otherwise in its chest (or the lab's, or cargo's) |
| Orbit start's pickaxe and axe | in the workshop's chest (or engineering's); never for a crash start |
| Orbit start's cobblestone | in cargo's chest (or engineering's) |
| Crash kit (water, lava, sapling, dirt) | in item frames by the helm, as today |
| Coal | only in the generators |

Changed after the playtest of November 25: only the suit stays on the bridge, and everything else is spread over the other rooms, one room each where the ship has enough, so the player looks around the ship. Every room of a starting ship has air, so none of it is out of reach of the cabin's air.

How it is placed:

- **The suit's stand** stands beside the bridge's door (the door nearest the helm), inside the room against the wall, facing away from the door into the room, as a suit waiting to be put on (the owner, November 26; it used to face the helm and stare at the player). The doorway stays clear. A bridge with no door near the helm puts it in the free cell nearest the helm, its back to the nearest wall.
- **The canister's frame** goes on the eye-height wall cell nearest the stand, the same search the crash kit's frames use.
- **The rooms.** Each item has a list of rooms it prefers, in order (above). It takes the first one no other item has taken that still has a chest; failing that, any other room but the bridge; failing that, a room already used; and the bridge last. So every ship size works: a tiny ship with only a bridge and engineering puts everything but the suit in engineering.
- **The chests** are the rooms' own supply chests, or if a crash destroyed one, the chest or barrel nearest the room's doorway within six blocks. Whatever does not fit is dropped at the helm.
- **The guide** goes on an empty lectern near its room's doorway if there is one, otherwise in the room's chest.
- **Canister frames.** Once per starting ship, the canister frames its rooms hung are trimmed to the one nearest each exit door; the airless crash's own canister hangs by the main exit (the exit nearest the helm). The large ship in the playtest held about eight.
- **Each player gets their own share.** A later survivor in a shared single crash gets another stand and another 16 bread.
- **A player put where there is no air** (a later survivor beside the pad because the wreck has no air left) keeps the suit on and the supplies in hand, so nobody wakes in vacuum without a suit.

## The spawn point

Built in [`ShipRespawns.bindStart`](../../src/main/java/com/nullandkale/nullspace/gameplay/crew/ShipRespawns.java). Every start binds the player's respawn to the ship bed nearest the helm within eight blocks, as if they had slept in it, without a message; a design with no bed that close binds the spot in front of the helm. Respawning at the spot needs it clear and in air (or on a breathable planet); otherwise the player is told why and respawns at Terra Harbor, as for a missing bed. In a single crash every player who wakes in the shared wreck gets the same binding. The binding follows the ship, as a slept-in ship bed already does ([`ShipRespawns`](../../src/main/java/com/nullandkale/nullspace/gameplay/crew/ShipRespawns.java)).

## The start message

One per start, sent when the player stands in the ship. Built:

- **Orbit:** "You are aboard the *ship*, above *planet*. Your suit and supplies are on board; fly from the Ship Controller."
- **Crash:** "Your ship crashed on *planet*. Rebuild its burnt-out machines (recipes are in your recipe book), then fly from the Ship Controller."

The field guide's line goes. The guide is on a lectern where the player can see it.

## Soft locks

### Investigation: soft locks

**Question.** In every start (orbit and crash, small and large ship) on every planet type, with an empty inventory and everything placed in the ship as above, can a player end up with no path forward? The list goes to the owner before any fix is proposed.

**Method.** Read the starts ([`SpaceStart`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/SpaceStart.java), [`CrashStart`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/CrashStart.java), [`CrashDamage`](../../src/main/java/com/nullandkale/nullspace/gameplay/start/CrashDamage.java)), where a player respawns, and what each starting design holds. Walk each path a player needs (air, food, the first tool, wood, stone, the machines, fuel, launch) and note where it can break. Where reading is not enough, a small opt-in native test checks the fact, for example whether an oak sapling can grow inside the Rivet Spark.

**Output.** A table of start × planet type × need, each marked safe, slow or stuck, with the reason.

### Results so far (November 25)

From reading the starts, the respawn code and the recipes, and one run of the opt-in [`FirstHourSurveyGameTest`](../../src/review/java/com/nullandkale/nullspace/gameplay/start/FirstHourSurveyGameTest.java). These assume the decided changes: plants need oxygen, airless planets have no plants, and supplies are placed in the ship.

| Need | Orbit start | Crash on a breathable planet | Crash on an airless planet |
| --- | --- | --- | --- |
| Wood | safe: the ship already flies, so nothing needs wood at first | safe: trees | safe: the world's alien trees (December 7, see below) |
| First tool | safe: tools in the ship | slow: punch a tree | slow: the first planks come from the grown tree |
| Stone | safe: cobblestone in the ship | safe | safe once there is a pickaxe: the kit's water and lava make cobblestone |
| Food | slow: 16 bread, then what the player finds | safe: animals and crops | safe since December 8: each airless type's berry bushes ([plants](planet-resources.md#plants)) |
| Air | safe while fuel lasts | safe | slow: the cabin has air while fuel lasts (about 2.2 hours for a crashed Rivet Spark), then the suit |
| Coming back after dying | built: the respawn point is on the ship | built: the respawn point is on the ship | built |
| Fuel to fly | safe | safe: wood and coal | safe once there is a pickaxe: coal ore is plentiful ([fuel results](ship-fuel-and-power-design.md#investigation-results-november-25)) |

**Wood on an airless planet: superseded December 7 by the alien plants.** Every airless type now grows its own tree (a huge fungus on a lava world), whose logs make vanilla planks ([plants](planet-resources.md#plants)). What follows is the earlier analysis and decision. **The player expands the ship (the owner's decision then).** The tallest clear space anywhere inside a crashed Rivet Spark is 3 blocks, and the kit's oak sapling planted on dirt in front of the helm did not grow in 200 growth attempts. With plants needing oxygen it cannot grow outside either. The only other wood is the broken Pad Computer's salvage, about 4 planks (a binomial roll), barely one wooden pickaxe; the repair needs about 12 planks for its machines alone (circuit boards, pistons, the Pad Computer). The ship's own crafting table, barrel and bed give back only themselves. Today a player escapes this only because plants still grow outside on airless planets. With no tools at all, the first extra room has to be made by hand, for example by breaking through the floor and digging into the ground below so the room's air reaches a deeper pit; checking that this works is part of building it.

**Coming back after dying: fixed with an initial spawn point on the ship (the owner's decision; built, [the spawn point](#the-spawn-point)).** Neither start sets a respawn point; a player respawns at their ship only after sleeping in its bed ([`ShipRespawns`](../../src/main/java/com/nullandkale/nullspace/gameplay/crew/ShipRespawns.java)). A player who knows nothing will often die before sleeping, and then respawns at the world spawn on Terra, which after a crash on another planet may be in another star system. The wreck has no registered pad, so the recall list ([ship recall](ship-recall.md)) likely does not offer it. Their inventory also stays where they died.

**Settled by the owner:** the cabin keeps its air unless doors are opened; recall cannot reach a wreck with no pad, as expected; a crashed large ship that cannot power all its rooms is intended.

## Open

Nothing waits on the owner: the placement, the spawn point and the two start messages above stand until the owner changes them in review or after a playtest.
