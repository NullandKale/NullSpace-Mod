# Ship fuel, power and upgrades

A ship's machinery is a small economy: fuel goes in, electricity and thrust come out, and the player's job is to keep them balanced. This document describes how fuel, generators, batteries, engines and upgrades work, and the reasons for the choices. The hardware overview and its UI rules are in [ship systems](ship-systems-and-viewports.md#hardware-and-controls); the controls on each block are in [the block UI reference](ship-block-ui-design.md). The code is [`gameplay/systems`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems) ([`FuelSystem`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/FuelSystem.java), [`PowerSystem`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/PowerSystem.java), [`ShipSystems`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/ShipSystems.java), [`SystemsUpgrade`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/SystemsUpgrade.java)) and `model/power/PowerBus`.

## The loop

Build an engine and a generator, load fuel into the generator, and keep the engine's exhaust clear. The generator turns fuel into electricity, which powers the controls, air, doors, cameras and engines through one shared bus. Surplus charges batteries, and batteries cover a shortfall. Engines draw on the same fuel for thrust. Everything on this page is one ship's loop, and a ship can fail in two different ways: a full battery and no fuel, or fuel and a dead bus. The controller names which.

## Fuel

**Any item the server's furnace accepts as fuel works.** A stick, a log, coal, a lava bucket: each is valid, using its relative burn value, so a stick simply lasts less time than coal. Fuel goes in the generator's fuel slots like a furnace's, by hand or through a hopper. There is no tank block or pipe. A container return (an empty lava bucket) goes to an output slot.

- **Hoppers.** A hopper inserts fuel from the top or sides and extracts container returns from the bottom. Invalid fuel stays in the hopper. The upgrade slots are never reachable by hoppers. Output space is reserved *before* a container-returning fuel is consumed, so a full output cannot delete or duplicate a bucket. Fuel automation needs no open GUI.
- **One store.** Engines draw their fuel from the generator's store. Each item is consumed once, and its remaining burn energy persists between uses and through travel. Electrical systems keep drawing fuel while the ship is stationary, which is why an idle ship still burns about four fuel an hour.
- **Units.** Internally, fuel is furnace burn time × 8, so one coal is 12,800 units, and the player sees it as 1.00. Amounts are always integers, so rounding can never make fuel from nothing.

### What things cost

| Action | Cost |
| --- | --- |
| A jump within a system | 0.50 fuel |
| A jump between systems | 1.00 + 0.10 per light-year (see [the galaxy](star-systems.md)) |
| Launch or landing | `(400 + captured blocks) × 2` units, about 0.25 fuel for a typical ship |
| Hand flight | Spent each tick any flight input is held |
| Electricity | A steady draw of power, at 11 power per fuel unit |

Engine tiers reduce a travel cost to `(cost × 4 + 3 + tier) / (4 + tier)`, always at least 1. The controller shows available fuel and the cost before the player acts. A generator that has nothing to power or charge throttles down and stops burning.

## Power

Electricity is **integer power units per tick**, and one delivered unit consumes one unit of energy a tick ([`PowerBus`](../../src/main/java/com/nullandkale/nullspace/model/power/PowerBus.java)). It has six subsystems: **controls, air, doors, engines, cameras and weapons**. Each tick the bus pools generation plus what the batteries can discharge, then serves the subsystems in priority order. The default order is controls, air, doors, cameras, engines, weapons, with an option to put air first. A subsystem receives the smaller of what it asked for, its equipment's capacity and what is left. Whatever generation is left over charges batteries, up to their rate and capacity, and anything beyond that is wasted.

- **Generators** deliver 16 power plus 8 per upgrade tier, limited by the fuel they hold. A generator the player turned off supplies nothing.
- **Batteries** hold 1,200 energy per tier step (`1200 × (1 + tier)`) and charge and discharge at `4 × (1 + tier)` per tick. They store electricity, never fuel. A battery is a short buffer, enough for roughly 15 seconds of a 4-power load at tier 0, and not a survival blackout reserve. A new battery starts empty.
- **Engines** need power for their support electronics, and their thrust budget comes from how many are switched on with a clear exhaust: each counts as one plus its tier, to a maximum of eight units of thrust, further limited by the power the engines bus delivers. Without fuel, controls power or a working engine the ship gets no thrust.
- **Air Supply** takes 4 power each for normal output and up to 8 for 150%, which is why the air request is per supply.

Loading enough fuel to start generation from an empty battery must always be possible. That is the rule that keeps a new player from stranding a ship on its first launch.

## Upgrades

Upgrade items are one family used the same way in the engine, generator, battery and scanner, and each block has three slots. A block's tier is **the number of upgrades installed, capped by the best grade installed**: no items gives stock operation, and a tier needs both enough items and a good enough one. There are no separate tier blocks.

| Item | Recipe | Lets a block reach |
| --- | --- | --- |
| System Upgrade | Iron, circuit boards and redstone | Tier I |
| Advanced System Upgrade | A System Upgrade ringed by amethyst shards | Tier II |
| Exotic System Upgrade | An Advanced one with netherite scrap, or between two echo shards | Tier III |

So three plain System Upgrades still only make Tier I, and Tier III needs an Exotic one plus two more. Because the grades need materials from further away, a ship's reach (engine tier sets jump range) follows how far its crew has gone.

| Block | What each tier improves |
| --- | --- |
| Engine | Thrust and travel efficiency (the cost formula above, and one more effective engine) |
| Generator | Output (+8 power per tier) |
| Battery | Capacity and transfer rate |
| Scanner | Range (1,024 blocks doubled per tier) and, from the first, distant destinations |

Installed modules are real items. Installing or removing one never refills fuel, creates charge, duplicates items or loses stored energy. A battery module cannot be removed while the charge would not fit the smaller capacity, and its screen shows the threshold.

One family of items for every block was a deliberate simplification of an earlier design with separate tier recipes: an upgrade found in a derelict can be used in any machine without checking which one it is for.

## Fuel as a resource to manage (November 25)

**Decisions (the owner's).**

- Fuel is a resource the player manages, like air and food.
- **8 coal should run a small ship for about an hour**, not the two hours it does today. This is a working target: the [investigation](#investigation-the-fuel-economy) checks it against how long fuel takes to get on each planet before anything changes.
- **A simple countdown shows how much running time the ship's fuel has left**, at the current draw, **on the ship controller**. It also lets a player see how adding or switching off machines changes it.
- **The fuel economy needs a design**, drawn from how other games handle resource economies ([research](#design-research-november-25)). Finding fuel is a need.
- **What comes in is measured by effort, not by how much is in the ground.** Getting the coal is the hard part: the tools, the digging, and on an airless planet every minute outside on canister air.
- **Every machine idles at a fixed cost and draws more while in use**, and what "in use" means depends on the block ([the machine power model](#the-machine-power-model)).
- **Each machine has its own power level, and the helm's level for each kind of machine sets the most the machines of that kind can have.** (Changed in 0.10.1: the helm's levels were removed, and each machine draws what its own level asks.)
- **Levels keep today's 8 power steps.**
- **Air Supplies and engines can be overclocked**, as Air Supplies are today: above normal, more power gives more output, less efficiently.
- **The tether adds load in space while it is in use.** It works only in space, and not inside other ships or stations (a docked station or ship included), because there it would make canisters pointless.
- **Refilling a canister takes 30 seconds for now**, with the canister left in the Air Supply while it fills. **Every canister starts empty**: starting, crash, found and crafted.
- **The canister trade-off stays:** the more canisters a player carries, the longer they can stay out of the ship, and the less they can bring back. Canisters do not stack, so each takes an inventory slot. Most crashed ships have only one or two (the item frames in their command, hab and work rooms, and the kit's one on an airless planet).
- Planets offer different fuels. Lava is fine as fuel: buckets and inventory space limit it, and vanilla already has lava generators. Wood and charcoal on breathable planets stay a comparable fuel ([planet resources](planet-resources.md#fuel)).
- Starting fuel: 8 coal per generator ([`FuelSystem.STARTING_COAL`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/FuelSystem.java)); no coal in the player's inventory ([the first hour](first-hour.md)).

### The machine power model

Decided by the owner on November 25 and built in chunk 5 of [the build plan](../history/first-hour-build-plan.md): the numbers are in [`MachinePower`](../../src/main/java/com/nullandkale/nullspace/model/power/MachinePower.java) and the allocation in [`PowerSystem.allocate`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/PowerSystem.java). The idle numbers are placeholders to tune in playtests, against the target of about an hour per 8 coal for a small ship.

**Idle and in use.** Each machine draws a small fixed amount while switched on, and more while it is doing its job. What counts as in use depends on the block:

| Machine | In use when | Idle (placeholder) |
| --- | --- | --- |
| Helm (ship controller) | the ship is flying: a launch, a landing approach, a jump, docking or manual flight | 1 |
| Scanner | a player has its screen open | 0 |
| Drone Bay | its drones are out mining or fetching | 0 |
| Air Supply | it is filling its room (below 95% of full air, for example after a door opened or a breach; read from the whole room, since the cell at its outlet holds more than full while the room fills) or filling a canister | 1 |
| Engine | it is thrusting | 1 |
| Camera | a player is viewing through it | 0 |
| Doors | a door is moving | 0 |
| Battery | it is charging | 0 |
| Weapon, turret, repair bay | as today: each shot or repair spends fuel directly | 0 |
| Tether (space only) | a suited player outside is breathing from it | 0 |

**Levels.** Every machine has a power level of 0 to 8, set on its own screen or from the Ship Systems page at the helm; 0 is off. A machine draws what its own level asks, as an Air Supply does: nothing at the helm limits it (the playtest of December 6, "the power should work more like air"). The helm's limits per kind, its priority order and its power profiles were removed in 0.10.1.

**One pool, a fixed order when short.** Generators and batteries fill one pool each tick ([`PowerBus`](../../src/main/java/com/nullandkale/nullspace/model/power/PowerBus.java)). When it holds enough, every machine gets what it draws, and a machine that got all it draws may use more of what is spare, up to its level, so a door that starts moving or an engine that starts thrusting has power at once. When it is short, air is served first, then the helm, then doors; every other kind (engines, scanners and cameras, weapons, Drone Bays) shares what is left in proportion to its draw, and the remainder goes one unit at a time in a fixed order, so the split is the same each time. A machine held short shows "Power: short" on its screen and on the Ship Systems page, and the J air view marks it amber. Air first has a cost the owner accepted (December 7): a vessel with more Air Supplies than its generators can feed starves its helm and doors while its rooms refill. Generated ships and stations are built with a generator for every 16 power their Air Supplies can draw ([`StationStructure`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationStructure.java)), so only a player's own build can run into it.

**Overclocking: Air Supplies and engines.** Normal output is at level 4. Above it, more power still gives more output, but at half the rate, as an Air Supply does today: level 8 gives 150% output for twice the power ([`SpatialAir.output`](../../src/main/java/com/nullandkale/nullspace/model/air/SpatialAir.java)). An overclocked Air Supply refills a room or a canister faster; an overclocked engine pushes harder. Other machines stop at their normal level.

**The countdown.** The ship controller's status line shows how long the fuel aboard lasts at the current draw ("Fuel 3 h 22 min left"; the plan text gives the amount too) ([`FuelSystem.secondsLeft`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/FuelSystem.java)), so turning a machine up, down or off shows its effect at once.

**Fuel per power.** A generator burns half a fuel unit a tick for each power unit drawn ([`FuelSystem.POWER_PER_FUEL_UNIT`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/FuelSystem.java) is 2, a placeholder; it was 11). A small ship at rest (the helm, one Air Supply and one engine idling, 3 power) burns 8 coal in about 57 minutes. Jump costs are unchanged.

**The tether** draws only in space while a suited player is outside breathing from it, and gives no air inside another ship or station, docked or not (today it already gives none inside a derelict).

**Canisters.** A canister goes into the Air Supply, by using it on the supply or placing it in the slot on the supply's screen, and fills while the supply has power and counts as in use; the player takes it out of the screen when full. Every canister starts empty. **A supply fills the room or a canister, not both** (the owner, after the playtest of November 25): a canister takes all of the supply's output and the room gets none until it is full. The fill time follows the output: 30 seconds at the normal level, 20 at level 8.

**What the Air Supply's screen says.** "Filling canister" while one fills, "idle, room full" when the room is full, otherwise its output as a percent of normal; and "Power: short" while the pool cannot give it what its level asks.

**Running low.** The countdown on the controller is green, amber under 30 minutes and red under 10. Under 10 minutes the ship hum drops in pitch and a quiet chime (`fuel.low`) sounds every 30 seconds aboard, in space or on a world ([`ShipAmbience`](../../src/main/java/com/nullandkale/nullspace/gameplay/sound/ShipAmbience.java)). There is no message, in keeping with the rule against triggered messages. In the playtest the owner ran out without noticing and had to load the coal they carried.

### Investigation: the fuel economy

What we need to know before tuning anything.

1. **What burns fuel while the ship sits still.** For each subsystem (controls, air, doors, cameras and scanner, engines, weapons, batteries): does it draw when idle, how much, and does the draw change with what it is doing (a room already full of air, doors not moving, engines not thrusting)? Does a generator stop when nothing needs power?
2. **When a ship burns at all.** With no player aboard, with its chunks unloaded, with the owner logged off, landed, docked, in space.
3. **Each starting design.** The idle draw by subsystem, hours per coal, and how long the starting fuel lasts, in the orbit start and after a crash (with the broken machines out).
4. **How machines change it.** One more Air Supply, engine, camera or battery; a generator upgrade; switching a subsystem off.
5. **Travel against idling.** What a jump, a landing, an approach and docking cost, next to an hour of idling.
6. **What the player sees today.** Where fuel is shown, in what units, and whether anything shows time left.

**Method.** Read [`PowerSystem`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/PowerSystem.java), [`PowerBus`](../../src/main/java/com/nullandkale/nullspace/model/power/PowerBus.java), the air supply's power use, the ship tick scheduling and the controller and generator screens for 1, 2, 4, 5 and 6. For 3, an opt-in native test builds each starting design, in orbit and crashed, lets its systems settle, and records the draw by subsystem and the fuel spent over a fixed number of ticks. It runs only when asked, never in the normal suite.

**Output.** A table per design (draw, hours per coal, hours of starting fuel), the answers to 1, 2, 4, 5 and 6, and what has to change to reach the one-hour target.

### Investigation: how long fuel takes to get on each planet

The one-hour target only makes sense against how long it takes to get 8 coal's worth of fuel.

1. **What fuel is near a landing site,** per planet type: coal ore, lava, logs and kelp within 72 and 200 blocks, by depth.
2. **What it takes to get 8 coal's worth:** the tools needed, the blocks dug, and a rough time.

**Method.** An opt-in native test generates each planet type's terrain around its landing site over several seeds and counts the fuel blocks by kind and depth. Plants are being removed from airless planets, so wood is counted separately and set aside for those types. Coal is not a signature ore, so its amount will not change with the [richness work](planet-resources.md#the-difficulty-score).

**Output.** A table per planet type: fuel within reach, coal-equivalents, and an estimate of the time to gather 8.

### Investigation results (November 25)

From reading the power code and one run of [`FirstHourSurveyGameTest`](../../src/review/java/com/nullandkale/nullspace/gameplay/start/FirstHourSurveyGameTest.java), which is opt-in (`-Dnullspace.survey.firsthour=true`) and does nothing in the normal suite.

**1. What burns while the ship sits still.** Each tick the bus serves each subsystem the smaller of its request, its equipment's capacity and its demand, and generators burn for what is served plus any battery charging ([`PowerSystem.allocate`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/PowerSystem.java), [`PowerBus.tick`](../../src/main/java/com/nullandkale/nullspace/model/power/PowerBus.java)). A starting ship requests 1, 4 per Air Supply, 1, 3, 2 and 0.

| Subsystem | Idle draw | Changes with |
| --- | --- | --- |
| Air | 4 per Air Supply, always | Nothing: an Air Supply draws its full request even when its rooms are full |
| Controls | 1 for the whole ship | Nothing |
| Doors | 1 for the whole ship, if it has doors | Nothing: closed doors draw the same |
| Cameras and scanner | up to 2 together | The request, not the number of cameras |
| Engines | 0 at rest | Thrust: only manual flight or a maneuver draws |
| Weapons | 0 | A shot spends fuel directly |
| Batteries | Charging from empty, once | Stop drawing when full |

So **Air Supplies are almost all of the idle burn**, and a ship's idle burn is close to 4 × its Air Supplies. A generator that has nothing to serve or charge burns nothing. A generator upgrade cuts fuel per unit of power by a fifth per tier.

**2. When a ship burns at all.** Only while a player is within 80 blocks of the ship (or it is docking) and its chunks are loaded ([`ShipSystems.initialize`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/ShipSystems.java)). Walking farther away, or logging off, stops the burn, and it also stops the air and doors. On a planet the tether gives air only inside the ship's own hull ([`LifeSupport`](../../src/main/java/com/nullandkale/nullspace/gameplay/crew/LifeSupport.java)); outside it, on an airless planet, canisters are the only air. In space the tether reaches 72 blocks, and today it also works inside a docked station or ship (not inside a derelict).

**3. Each starting design** (worked out from each design's machines; one design measured):

| Design | Decks | Generators | Air Supplies | Orbit: draw, coal, hours | Crash: working generators and Air Supplies, draw served, coal, hours |
| --- | --- | --- | --- | --- | --- |
| Rivet Spark, Halcyon Wisp, Bastion Dart | 1 | 2 | 2 | 12, 16, 2.6 | 1 and 1, 8, 8, 2.0 |
| Rivet Bolt, Halcyon Swift, Bastion Ward, Endgame Testbed | 1 | 4 | 7 | 32, 32, 2.0 | 2 and 5, 24, 16, 1.3 |
| Rivet Hauler, Halcyon Courier, Bastion Tender | 2 | 4 | 11 | 48, 32, 1.3 | 2 and 8, 32 of 36, 16, 1.0 |
| Rivet Ranger, Bastion Pioneer | 3 | 6 | 16 | 68, 48, 1.4 | 3 and 12, 48 of 52, 24, 1.0 |
| Halcyon Horizon | 4 | 6 | 21 | 88, 48, 1.1 | 3 and 17, 48 of 72, 24, 1.0 |

Measured: a real crashed Rivet Spark on Ares, once its batteries were full, burned 3.58 coal an hour, so its 8 coal lasts about 2.2 hours, a little longer than the worked-out 2.0. The tiny ships are the outliers: every other design already runs about an hour to two on its starting coal, because a generator running flat out burns its 8 coal in about an hour. A crashed medium or large ship cannot power all its surviving Air Supplies (the generators deliver at most 16 each), so some of its rooms get no air until the player frees power, which is the reconfiguration the large-ship start relies on.

**4. How machines change it.** Each Air Supply adds 4 (8 at 150%). More cameras add nothing beyond the request of 2. More engines add nothing at rest. More generators add fuel storage and output, not burn. A battery adds a one-time fill. A generator upgrade cuts the burn by a fifth per tier. Switching a subsystem off removes its draw.

**5. Travel against idling.** A jump within a system is 0.5 coal, a jump between stars 1 coal plus 0.1 per light-year, a launch or landing about 0.25, a landing approach about 0.04 and docking a few hundredths. Only jumps between stars cost much compared with idling: at the crashed Rivet Spark's 3.6 coal an hour, a jump within a system is about 8 minutes of idling.

**6. What the player sees today.** "Fuel aboard: 7.92" in coal on the controller and the generator screen, the cost of the next launch, landing or jump, and a refusal when fuel is short. **Nothing shows the burn rate or time left.**

**What fuel is in the ground.** Within 72 blocks of two spots on each planet type, counted by kind (coal ore within 16 blocks of the ground and deeper, lava sources, logs, kelp). This is how much exists, not how easy it is to get:

| Type | Coal ore near the ground | Coal ore deeper | Lava near the ground | Logs | Kelp |
| --- | --- | --- | --- | --- | --- |
| Desert | 122 and 4 | 2,815 and 671 | none | none | none |
| Ice | 2,008 and 48 | 3,644 and 2,395 | 1 and none | none | none |
| Lava | 1,667 and 1,026 | 3,477 and 1,030 | 589 and 39,207 | none | none |
| Ocean | 2,031 and 917 | 3,381 and 1,013 | none | none | 1,809 and none |
| Jungle | 949 and 805 | 4,397 and 1,116 | 1 and none | 5,042 and 1,364 | none |
| Barren | 2,166 and 1,093 | 3,404 and 938 | 1 and none | none | none |

**Coal exists on every type; getting it is the cost.** What it takes is a pickaxe, finding the ore, digging to it, and on an airless planet doing all of that outside the ship on canister air: 2 minutes a canister, then back to an Air Supply to refill. Measuring that effort (how many canister trips 8 coal takes on each type) is the next step, once refills take time. A trip is limited both ways: 2 minutes of air for each canister carried, and the inventory slots those canisters take from the haul.

**What would reach the target.** About an hour per 8 coal for a small ship means roughly doubling the tiny ships' idle burn; the larger designs are already near it. The owner's machine power model (idle cost plus use, per-machine and helm levels) is the way to set it.

### Design research (November 25)

How other games handle a resource like this, and what each suggests here.

- **Faucets and sinks.** A resource economy is where it enters (faucets) and where it leaves (sinks); when faucets outrun sinks, stockpiles grow and the resource stops mattering. Players take the best faucet and avoid sinks ([Medium: designing game economies](https://medium.com/@msahinn21/designing-game-economies-inflation-resource-management-and-balance-fa1e6c894670)). Here a faucet is measured by the effort to use it (tools, digging, canister air), and the sinks are the machines' draw.
- **Survival is time management.** Seth Rosen (Don't Starve, Pacific Drive): the player is always deciding what to do before the next constraint closes; the pressure is sequencing, not counting ([GameDev.net](https://gamedev.net/news/resource-management-survival-games-are-about-time-management-r3987/), [PC Gamer](https://www.pcgamer.com/how-driving-survival-game-pacific-drive-is-being-built-for-people-who-dont-like-survival-games)). Here: food sets how long the first planet lasts, fuel sets how long the ship can hold its air, and a canister sets how long a trip outside the ship lasts on an airless planet or beyond the tether in space.
- **Show the drain.** Players dump fuel at once unless they can see time remaining; and they need to know when they are in trouble ([itch.io discussion](https://itch.io/post/15707157)). Here: the countdown on the controller.
- **Don't punish forgetting with a chore.** No Man's Sky's launch fuel was one of its most criticized systems: a tax on every take-off and a way to strand a careless player. Hello Games made one refill cover several launches ([Game Informer](https://gameinformer.com/b/features/archive/2016/09/05/fixing-no-man-s-sky), [TV Tropes](https://www.tvtropes.org/pmwiki/pmwiki.php/AntiFrustrationFeatures/NoMansSky)). Here: travel is already cheap; keep it so, and put the pressure on time away from fuel instead.
- **Fuel from places, with risk.** Elite Dangerous refuels by scooping at stars, limited by heat: fuel is where you are, and getting it is a skill and a risk ([fuel scoop guide](https://roguey.co.uk/elite-dangerous/help/fuel-scoop)). Here: lava worlds as the dense fuel source, on the hardest planets.
- **Scarcity erodes when one faucet is easy.** The Long Dark's lantern fuel was meant to be scarce, but fishing made it plentiful and a nuisance more than a constraint ([wiki](https://thelongdark.fandom.com/wiki/Lantern_Fuel)). Here: no fuel should become that one easy faucet.
- **Two grades of fuel.** Space Engineers has high-output, low-refuel uranium and fuel-hungry hydrogen ([wiki](https://spaceengineers.fandom.com/wiki/Large_Reactor)). Here: vanilla already gives grades (a log, coal, a coal block, a lava bucket); they differ only in how long they burn.
- **Processing chains.** Galacticraft and Ad Astra make rocket fuel from oil in a powered refinery ([Galacticraft wiki](https://wiki.micdoodle8.com/wiki/Refinery), [Ad Astra](https://www.minecraft-guides.com/wiki/ad-astra/rocket-fuel/)). It makes fuel a project, but adds machines and items, against keeping the mod minimal.

## Starting supplies and old ships

A player-placed generator starts empty. A delivered ship, a starting ship and a generated station each get a finite starter stock of coal once (8 per generator for a starting ship, 64 per generator for a shipyard delivery, 64 for a station). Existing builds keep what they have and need fuel loaded by hand. Inspection, upgrading or revisiting never refills anything.

## Not built

These were part of the original proposal and are kept as ideas, not as current behavior:

- **Residues.** Burning fuel producing items (mineral ash and carbon-rich residue) with farming and construction uses, and output reservations while fuel burned.
- **Clean fuels.** A refined pellet that burns with less waste, and fuel classifications that make dirty fuel's waste the cost of burning it.
- **Engine alternators.** An engine able to generate electricity at about a 10% fuel penalty, in a thrust mode and a stationary mode.
- **Solar panels** sampled from the server's celestial definition and ship pose, accounting for weather, occlusion and eclipses.
- **Hardware tiers as separate blocks**, with engines at 2, 4 and 8 thrust units and batteries at 1,200, 4,800 and 19,200 energy. The upgrade item replaced this.
- **Reserves and priorities**: battery modes (charge-only, discharge-only, emergency reserve) and a reserve percentage that protects life support first. The fixed shortage order (air, the helm, doors) now does the life-support part; the helm's own priority order and power profiles were removed in 0.10.1.
- **Separate engine fuel inventories** with hopper-fed residue slots, instead of the shared generator store.

If any of these are revived, the principles above hold: fuel and electricity are separate ledgers with integer arithmetic and no free energy, no resource is changed by inspecting it, and UI previews never consume anything.

## Where this is tested

Unit tests cover the power bus allocation ([`PowerBusTest`](../../src/test/java/com/nullandkale/nullspace/model/power/PowerBusTest.java)). Native tests ([`ShipSystemsGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/systems/ShipSystemsGameTest.java), [`ShipHardwareGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/systems/ShipHardwareGameTest.java), [`EngineeringGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/systems/EngineeringGameTest.java)) cover fuel costs, upgrade effects, conservation, hopper automation, container returns, upgrade install and removal, and exact totals through travel rollback. See [air balance testing](../development/air-balance-testing.md) for the air side.
