# Player stories

Features here are judged by whether a player can do something they care about, and not by whether a system exists. This document records the experience the game is aiming at, as player stories with "done when" conditions, and how close each is in the current build. It is the lens for deciding what to build or fix next, and it is deliberately honest that a passing structural test does not show a ship, station or screen is enjoyable. Review the actual build and the player's actions.

**Every story is written for a player who knows nothing about the mod.** They have not read the guide, do not know the blocks, and get one message when they start ([the first hour](first-hour.md#the-start-message)). Each story says what that player sees and can work out from it. A story that only works for someone who already knows the mod is not done.

## The loop

Every start leads into one game:

**Explore → find food, fuel and materials → bring them aboard → maintain or improve the ship → explore farther.**

Food keeps the player going, fuel keeps the ship going, and materials let them build, repair and improve. NullSpace adds the ship and the places; Minecraft supplies the things. A planet is worth visiting for which vanilla things it has, and harder planets are richer ([planet resources](planet-resources.md)). This loop should be well established before the game adds more resource types, quests, currencies or station templates.

| Start | Starting situation | First motivation |
| --- | --- | --- |
| Crash start (the default for a new world) | A ship that has crash-landed, hull torn and some machines broken; on Terra by default, or any planet ([crash-landing start](crash-start.md)) | Rebuild the broken machines, or reconfigure a big ship, and fly |
| Ship start | In orbit aboard a working ship ([starting in space](space-start.md)) | Explore to find fuel, food and materials, keep the ship going and improve it |
| Vanilla start | An ordinary new Minecraft world | Build a first ship, launch it and begin exploring space |

## C. Starting in a wreck

The default start. Two choices set how hard it is: **the ship** and **the planet**. A small ship needs its machines rebuilt. A large ship can be reconfigured instead: it still has intact machines, and a player who knows the power budget can pull Air Supplies to free power for the engines, so a large crash is a fast start for players who know the mod. The planet decides what the land offers and how far Terra is.

**C1. I choose how hard my start is.**
*What I know:* nothing but the menu. It shows a coloured difficulty for the ship and planet I pick, and no other text.
*Done when:* the difficulty matches what I meet in the game, harder planets are harder and richer, and a bigger ship makes a crash easier.
*Now:* the menu shows only the difficulty ([choosing the starting planet](starting-planet.md#difficulty)). It will use the planet's difficulty score ([planet resources](planet-resources.md#the-difficulty-score)).

**C2. I wake in a wreck and work out what is wrong.**
*What I know:* one message, saying my ship crashed and I must rebuild its burnt-out machines, with recipes in my recipe book. I stand at the helm with an empty inventory.
*What I see:* charred, smoking copies of machines in place of the real ones; torn hull; the ship computer working. On the bridge, a suit on an armor stand, bread in a chest, the guide on a lectern, and a water bucket, lava bucket, sapling and dirt in item frames.
*Done when:* without reading the guide, I can point at each broken machine, find its recipe in the recipe book, and know the suit is what lets me go outside on a planet without air.
*Now:* the wreck is built ([crash start](crash-start.md#lore-and-content-identity)); the supplies are placed in the ship, the single message is sent and the respawn point is on the ship ([the first hour](first-hour.md)). Not yet watched by a new player.

**C3. I rebuild, or reconfigure, with what this planet gives me.**
*What I know:* the recipes, from the recipe book; that ore is in the ground; that the creatures here drop raw materials when killed.
*Done when:* on every planet type I can get everything the repair needs (iron, copper, redstone, sand, wood, stone, fuel) from the ship, the wrecks, the ground, the ores and the creatures, without ever being stuck; and on a large ship I can see from the ship's power screen that freeing power is a way to fly.
*Now:* the kit gives stone everywhere, wrecks give back 40 percent, the airless crews drop finished goods, and each airless type grows its own trees and berries. A survey of every type (December 11) finds the ores, stone and sand of a repair within the tether everywhere, Jungle's sand included. Open gap: an airless crash may land where no alien tree stands within the tether (one of the two Toxic spots surveyed), and there the alien trees are the only wood ([escaping a crash](planet-resources.md#escaping-a-crash)).

**C4. My first flight off the planet.**
*What I know:* the message said to fly from the Ship Controller.
*Done when:* once the machines are in, launch works first time, the controller shows what fuel I have and what a trip costs, and from orbit I join the loop at A2 without another introduction.

## A. Starting aboard a ship

**A1. I understand the small ship I have been given.**
*What I know:* one message, saying which ship I am on, which planet I am above, that my suit and supplies are on board and that I fly from the Ship Controller. I stand at the helm with an empty inventory.
*What I see:* the controller; the suit on an armor stand; a chest of bread; the guide on a lectern; generators with coal; a chest of tools in engineering.
*Done when:* by looking around I find the suit, food, tools and fuel and can say what each is for, and I can name a reasonable next action without reading every machine screen.
*Now:* the supplies are placed in the ship and there is no inventory coal, only the 8 in each generator ([the first hour](first-hour.md)). Not yet watched by a new player.

**A2. I choose my first useful expedition.**
*What I know:* that fuel and food run out, from watching the generators and my hunger.
*Done when:* I can form a concrete intention (food, fuel, a material for a change), judge whether a trip is worth it, and have a real chance of getting those things on arrival.
*Now:* during a timed jump a signal names a growing station, damaged freighter, salvage ship or drifting cargo. Investigating pauses the trip, the player docks, collects real supplies, returns and resumes ([FTL journeys](ftl-journeys.md)). Supplies are normal items in the matching rooms ([rooms and resources](ship-rooms-and-resources.md)). Whether a new player understands the signal needs a playtest.

**A3. I return with something that matters.**
*Done when:* I can get back aboard, store my finds and use them for food, fuel or a chosen improvement, understand what the trip achieved and pick another goal. The payoff comes from what I found and did, with no reward screen or invented currency.

## B. Starting in vanilla Minecraft

**B1. Building a ship becomes a goal.**
*What I know:* ordinary Minecraft.
*Done when:* I can see a path from familiar gathering and crafting to a small working ship, and what reaching space would let me do.
*Now (decided December 10):* about one Terra village in three has a port, and its pad holds a crashed tiny ship that belongs to nobody ([the Pad Package and village ports](procedural-generation.md#pad-package)). A player who finds it sees charred machines and a Ship Controller, and from there the crash story's repair applies. Not yet walked by a player from a fresh world.

**B2. I build my first ship and understand why it works.**
*Done when:* I make progress in understandable steps and not a large unexplained checklist, choose the hull and interior from familiar materials, and when something fails I can find the part and fix it.
*Now:* [recipes](ship-recipes.md) and the [first-ship walkthrough](../player/first-ship-walkthrough.md) give the materials, a layout and the placement order. The [Ship Beacon](shipyard.md) delivers a ship for green gem blocks (16 for a tiny ship, decided December 10), which a vanilla start cannot have yet, so it does not bypass building.

**B3. My first launch makes the building worthwhile.**
*Done when:* departure and arrival are clear, I can orient myself and I know how to get back. My ship and belongings stay mine throughout, and I join the same loop as the ship start without an unrelated introduction.

## Stories after the starts converge

| Story | What the player needs to understand | What proves it works |
| --- | --- | --- |
| I plan an outing | Where I want to go, what I can learn about it, whether I have enough supplies, how to return | I choose a sensible trip without commands or a developer interpreting the screen |
| I go where my need is | Which kind of planet is rich in what I am short of | A need points at a planet type, and the trip beats digging for it on Terra ([signature ores](planet-resources.md#signature-ores)) |
| I go to harder places for more | Harder and farther planets are richer | Their veins are bigger, worth the fuel and risk ([the difficulty score](planet-resources.md#the-difficulty-score)) |
| I explore and gather | How to leave the ship safely, interact with the place and bring things back | Exploration produces real supplies, materials or a place I want to build |
| I keep myself and my ship running | Where food and fuel go, what they support, what a shortage means | Fuel, air and food are resources I manage; a shortage points to an action |
| I make the ship more useful | What a change improves and what it costs | I choose an improvement for a reason and notice it in play |
| I recover from trouble | What went wrong, what I can still do, how to retrieve my ship or belongings | A mistake gives me a way forward ([recall](ship-recall.md)) |
| I play alongside other pilots | I use my ship while friends use theirs | [Independent ship actions](independent-ship-actions.md): ships travel, dock and recall at once, with clear reservations for shared pads and berths |

Travel works like this today: click a place on the controller's Trip tab (or set a farther one at the Scanner) and press **Engage**, which previews and runs every phase; a landing first flies close to the planet (the individual **Launch**, **Jump**, **Land**, **Dock** and **Undock** buttons remain under Manual steps; see [ship navigation](ship-navigation.md)).

## D. Outposts and farms

*Designed December 5, built in 0.10.0* ([planet farms](planet-farms.md), [the Pad Package](procedural-generation.md#pad-package)); not yet playtested. These come after the starts converge, so the player knows how to fly, land and keep the ship running, but has not read the guide and knows nothing about farms. The owner's loop: **venture out far to explore, come back to resupply, then send out smaller missions to set up farms at places found on the first trip.** Each story names the screens it needs, for the menu audit ([comparison](space-game-comparison.md#menus-what-the-player-stories-show)), where the aim is a machine's own screen and nothing more; and how it is balanced: the lever, and the number a playtest checks ([balancing](planet-farms.md#balancing)).

**D1. A long trip finds places worth coming back to.**
*What I know:* the chart shows each place's contents; harder places are richer.
*Done when:* I come home from a far trip with green gems and a short list of places I mean to return to: a breathable planet on my route, a hard barren world, a nebula. Gems are rare near Sol and common far out, so the trip is why I have them.
*Screens:* the chart I already use.
*Balance:* the geode rate (one chunk in `192 / score`). A far trip should bring home about a farm set: one gem each for a Tree Farm and a Drone Bay and most of a laser's gem block, one or two geodes.

**D2. I set up my first farm.**
*What I know:* picking up a green gem showed new recipes in my recipe book (*proposed:* the farm recipes appear when the first gem is picked up, as vanilla recipes appear with an ingredient).
*What I see:* the Tree Farm's slot for drones, and a screen that says what it is missing.
*Done when:* without the guide I lay a cobblestone ring on dirt, place the farm, put saplings in a chest touching it, a fuelled generator touching it and drones in its slot, and watch drones plant. Whenever it stops, its screen says why in plain words: no air, no drones, no fuel, no saplings, the ring is broken, the output is full.
*Screens:* the farm's own.
*Balance:* the setup cost (a gem, the recipes, the drones, a generator). It should pay back its fuel and materials within one long trip.

**D3. My outpost works while I am away.**
*Done when:* I come back to a full chest. On a server, I know the machine keeps running only with its switch on, how many of my places I have used (5 by default), and where my loaded machines are when I run out.
*Screens:* the machine's own; the list of my loaded machines appears only when the switch refuses.
*Balance:* the output store. A farm stops when its chest is full, so the chest sets how long being away pays: a full-sized farm should fill a double chest in about the length of a long trip.

**D4. My outposts are stops on my route.**
*Done when:* on a long trip I land at my tree farm's pad, take the charcoal, refuel and go on, and that beats flying home for fuel. The outpost is a waypoint, as Fallout 4's settlements were in survival.
*Screens:* the controller, as for any landing.
*Balance:* fuel made against fuel used. One visit to a full farm should refuel the ship for the next long leg; the levers are the ring's size, the drone count and the generator's draw while drones are out.

**D5. I spend the journey working aboard.**
*Done when:* during an FTL journey I process what the outposts made, and the journey feels like time I used, not time I waited. The farms put out raw things on purpose: logs, ore, sand and gunpowder. Aboard, I build **hopper-fed smelters** from vanilla furnaces, cargo chests feeding them and chests catching what comes out, so logs become charcoal and ore becomes ingots while I craft TNT, sort the cargo and tend crops and animals. Automating the ship's own processing is part of improving the ship.
*Screens:* vanilla furnaces, hoppers, crafting tables and chests.
*Balance:* processing against journey length. A full farm's haul should take a modest smelter row about one journey to work through (a furnace takes 10 seconds an item), so a bigger smelter is a real improvement and a journey is never idle.

**D6. I mine a hard world with a laser.**
*Done when:* I see the rhythm without being told: a stack of TNT in, a double chest of ore out. A laser on a far, hard world clearly yields more than one near Sol, and that is why I put it there. When it stops, it says why: no TNT, chest full, bedrock, no fuel.
*Screens:* the laser's own.
*Balance:* TNT per shot, the sweep's reach (8 blocks), fuel per shot and the gem block it costs. A stack of TNT should give 150 to 300 ore, about twice as much far out as near Sol, and more ore than the same real time spent mining by hand.

**D7. I mine asteroids by flying.**
*Done when:* I learn from the scanner that a nebula's rocks hold gunpowder and sand, shoot rocks within the Drone Bay's reach, watch a drone fly out to fetch what broke, and see the items arrive in the containers touching the bay, with the room left shown on its screen. One nebula run gives me everything for a stack of TNT.
*Screens:* the scanner and the Drone Bay's own.
*Balance:* what a rock holds by size, hits to break it, and the drones' reach (400 blocks). A half-hour nebula run should make about a stack of TNT.

**D8. My ship mines while I work aboard.**
*Done when:* parked beside a nebula's field while I smelt, craft and sort (the same time aboard as in D5), I can see the Drone Bay's drones fly out, mine rocks with their beams and come home, the far rocks taking longer, and I come out of a work session with more than I went in and a good part of the field mined without moving the ship. Flying and shooting is several times faster, so drones mine the time I would spend aboard anyway. A ship cannot be left behind in single player, since its pilot is always aboard; the only thing that mines while its owner is away is the owner's own station in a zone with rocks. The bay tells me when its containers are full, no rock is in reach, or it is sealed in with no way out to space.
*Screens:* the Drone Bay's own, and the Ship Systems page's Problems.
*Balance:* the drone trip (20 seconds at a rock, 10 blocks a second each way, 8 drones). A work session's worth of drone mining should bring about a quarter of what the same time flying would.

**D9. Rich places are shared, and contested.** (multiplayer)
*Done when:* I can find the crowded system and the nebulae on the chart and see why everyone goes there. Several crews can mine one field, and a field mined out comes back over the days, the same for everyone. If another crew holds a planet's pads by keeping a ship on them, a Pad Package found in a station gets me down at a hab's pad, which the landing wrecks; I can rebuild it into my own pad.
*Screens:* the controller and the chart.
*Balance:* the field's size (about 1,300 rocks) and regrowth (a mined-out field back in about a week of in-game days); the Pad Package's rarity in station loot. A nebula should keep two or three crews supplied without emptying for good.

**D10. My crew holds a place.** (multiplayer)
*Done when:* by keeping a ship on a pad, and lifting off only when a friend is ready to land, my crew keeps a landing spot for as long as one of us is online, and everyone can see a pad is occupied before they set off.
*Screens:* the controller's place list, which already marks a pad occupied.
*Balance:* none beyond D9: holding is limited by being online, and broken by a found Pad Package.

## The stages of a game

*Agreed with the owner, December 7.* Every start runs through the same stages: **overcome the start** (rebuild the wreck and fly), **sustain** (fuel and food), **explore** (places worth coming back to, dungeons, wrecks, gems), **exploit and build** (farms, outposts, bases of one's own), then **bosses** (the wither, the space wither, the dragon). Generated habs and stations serve the explore stage as dungeons; the player's own hab and station serve exploit and build; golden apples and the warp core serve the bosses. On a server, crews and claims run through all of it ([crews and claims](crews-and-claims.md)).

## E. Bases

*Decided December 7, built December 8* ([habs](habs.md), [habs and what space is for](habs-and-rewards.md), [stations](stations.md)); not yet playtested. The ship is the player's home: they respawn on its bridge. A base is worth having only for what a ship cannot give: work while the player is away, air that costs nothing, a fixed place on the route or for meeting, and room.

**E1. I clear a dungeon and it is mine.** *Done when:* having fought down a hab, I can claim it at its controller, as long as its tree lives and my crew can hold it. Most players take the loot and the sapling and go; a crew that wants a fortress keeps it.

**E2. A hab where I already am.** *Done when:* I dig a sealed space next to home, by my tree farm, in the Nether or in the End, place a controller and plant the sapling from a dungeon, and it is a hab: free air from the tree, apples while I am away, claimable.

**E3. My base works while I am away.** *Done when:* I come back to apples on the tree, a turret's haul and a station's drone mining, within the five machines a player keeps running on a server ([chunk loading](planet-farms.md#chunk-loading)).

**E4. A better base is farther out.** *Done when:* a far, dangerous dungeon or wreck is clearly worth more than a near one.

**E5. I make it my own.** *Done when:* everything in a base is ordinary blocks, and its controller follows what I build.

## F. Crews and claims

*Decided December 7, built December 8* ([crews and claims](crews-and-claims.md)); not yet playtested. Multiplayer; in single player none of this shows.

**F1. I start or join a crew.** *Done when:* one command and my name turns my crew's colour.

**F2. My crew claims our ship, hab and station.** *Done when:* one button at the controller, once the place has its heart (the Ship Controller, a living tree, a lit warp core).

**F3. I can see whether we are safe.** *Done when:* the controller's header and `/crew` tell me who holds a place, at what power and charge, and whether my crew could take it.

**F4. I come back after a weekend.** *Done when:* I understand why our unvisited claims ran down while everyone was away, and that two hours at home fill them again.

**F5. We hold our home.** *Done when:* against an equal crew our occupied home is a stalemate, and against a stronger crew I know to keep out of their reach.

**F6. We besiege a rival.** *Done when:* by killing them as they come out, holding their pads, refusing their docking and waiting for them to leave, we get their claim's power below ours, break in, break the heart and claim the place.

**F7. A late crew still finds somewhere.** *Done when:* farther dungeons are uncleared, and old claims nobody visits have run down.

**F8. There is neutral ground.** *Done when:* Sol's station and Terra Harbor are open to every crew and nobody can own or wreck them.

**F9. Friends share without raiding.** *Done when:* on a friends' server the full-power rule makes a crew simply shared ownership.

## G. Automating the ship

The Computer Terminal runs NullOS: a shell, files, and scripts that use the ship's own controls ([computer review](computer-review.md)). It is for the player who wants to make the ship do things itself.

**G1. I automate my ship.** *What I know:* the terminal block's recipe, and that it opens a console. *Done when:* without reading outside the game I can list the commands, write a short script that does a job I would otherwise do by hand (close every door, report air and fuel, run a trip), and run it again later. *Now:* built and kept by the owner (nano added November 26); not yet watched by a player who did not write it.

## Why a station would matter

A station belongs in the loop when visiting it lets the player do something they care about, such as supplies, work on the ship, or a place to explore. The question for any station is: **what can I do here that makes this trip worthwhile?** Decide that before making more variants. Layout, equipment, signs and interactions follow from the purpose, and manufacturer style gives it character.

Sol's station answers it with air and a tree farm for fuel, on neutral ground ([stations](stations.md#the-places-you-will-find)). A player's public station allows ordinary door use and crafting but protects storage and machinery from visitors; the stations the world generates have no owner and are open to everyone ([stations](stations.md)). They should not be presented as fuel or food stops until those services exist.

## Where the build falls short

- The whole opening has not been playtested with a new player without timer acceleration or knowledge of the controls.
- Planet types have their own signature ores, richness grows with a planet's score, and nothing grows without air ([planet resources](planet-resources.md)). Surface sites other than habs and their pads are not built ([procedural generation](procedural-generation.md#status)).
- The farms, asteroid mining and the Pad Package (the D stories) have not been playtested, so their numbers are Claude's guesses.
- Dev worlds supply equipment and builds, and testing with those shortcuts does not prove the normal starts work ([World 5 Horizon playtest](../development/dev-world5-story.md)).
- The field guide is full and misses the whole late game; it needs a redesign of both its UI and its content ([field guide](field-guide.md)).
- Nothing in space is hostile enough to shoot at: patrol and hostile ships are deferred, so in single player the Ship Cannon only breaks rocks ([the ship generator](ship-generator.md#not-yet)).
- Generated stations other than Sol's give loot and a claim but no service; Sol's gives air and a tree farm ([stations](stations.md#the-places-you-will-find)).

## How a story gets refined

Walk **C1 → C4** first, since it is the default start, on a small ship and a large one, on Terra and on an airless planet. Then **A1 → A3**, the shared exploration loop, and **B1 → B3** from a genuinely fresh survival world. For each story: agree on the starting state and the wanted outcome, play it as a player who knows nothing, record the first gap, make the smallest useful change and play it again. Do not skip the part under evaluation with dev commands.

Give feedback a job: fuel catches, a machine starts, a launch completes, clamps engage, a door becomes safe to cross. Let the real state change drive the visible response and sound. Record what the player expected, what happened and the smallest change to try, for each moment: entering the game, choosing a first goal, making first progress, using an unfamiliar control, needing help, getting the first payoff, and choosing what to do next.

Related reviews: [recovery, ship and station design](recovery-stations-and-ship-design.md) (the November 5 playtest priorities), [UI refinement](ui-refinement-design.md) and the [UI audit](../history/ui-audit-notes.md).
