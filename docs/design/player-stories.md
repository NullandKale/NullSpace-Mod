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
*Now:* the kit gives stone everywhere, wrecks give back 40 percent, and the airless crews drop finished goods. Open gaps: Jungle has no sand; with plants needing oxygen, the kit's sapling may never grow inside a small ship, which would leave an airless crash without wood ([soft locks](first-hour.md#soft-locks)); no test yet checks every type ([escaping a crash](planet-resources.md#escaping-a-crash)).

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
*Open:* how the possibility is first met. A long tutorial, a free book or a generated structure should not be assumed to be the answer before walking through the opening.

**B2. I build my first ship and understand why it works.**
*Done when:* I make progress in understandable steps and not a large unexplained checklist, choose the hull and interior from familiar materials, and when something fails I can find the part and fix it.
*Now:* [recipes](ship-recipes.md) and the [first-ship walkthrough](../player/first-ship-walkthrough.md) give the materials, a layout and the placement order. The free [Ship Beacon](shipyard.md) can bypass building a first ship, and its role in this start needs a decision.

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

## Why a station would matter

A station belongs in the loop when visiting it lets the player do something they care about, such as supplies, work on the ship, or a place to explore. The question for any station is: **what can I do here that makes this trip worthwhile?** Decide that before making more variants. Layout, equipment, signs and interactions follow from the purpose, and manufacturer style gives it character.

A player's public station allows ordinary door use and crafting but protects storage and machinery from visitors; the stations the world generates have no owner and are open to everyone ([stations](stations.md)). They should not be presented as fuel or food stops until those services exist.

## Where the build falls short

- The whole opening has not been playtested with a new player without timer acceleration or knowledge of the controls.
- Every planet type has the same ores, and richness depends only on distance; airless planets grow plants. The fixes are designed in [planet resources](planet-resources.md), not built. Surface sites are not built either ([procedural generation](procedural-generation.md#status)).
- Starting supplies are handed out, not placed in the ship, and each start sends two messages ([the first hour](first-hour.md)).
- Dev worlds supply equipment and builds, and testing with those shortcuts does not prove the normal starts work ([World 5 Horizon playtest](../development/dev-world5-story.md)).
- Free ship delivery is implemented, and its place in normal progression is unresolved.
- Waypoint and the Manufacturer Exchange do not yet have distinct jobs or reasons to visit.

## How a story gets refined

Walk **C1 → C4** first, since it is the default start, on a small ship and a large one, on Terra and on an airless planet. Then **A1 → A3**, the shared exploration loop, and **B1 → B3** from a genuinely fresh survival world. For each story: agree on the starting state and the wanted outcome, play it as a player who knows nothing, record the first gap, make the smallest useful change and play it again. Do not skip the part under evaluation with dev commands.

Give feedback a job: fuel catches, a machine starts, a launch completes, clamps engage, a door becomes safe to cross. Let the real state change drive the visible response and sound. Record what the player expected, what happened and the smallest change to try, for each moment: entering the game, choosing a first goal, making first progress, using an unfamiliar control, needing help, getting the first payoff, and choosing what to do next.

Related reviews: [recovery, ship and station design](recovery-stations-and-ship-design.md) (the November 5 playtest priorities), [UI refinement](ui-refinement-design.md) and the [UI audit](ui-audit-notes.md).
