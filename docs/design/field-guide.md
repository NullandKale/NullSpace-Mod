# Field guide: needs a redesign

**Status (December 10): open, needs design before any code.** The owner decided on December 10, after the gameplay audit, that:

- **The written book is abandoned.** The guide stops being a vanilla written book.
- **The guide's UI and the guide's information are two separate designs.** Each gets its own design pass and sign-off.
- **There may be a different guide for each start** (crash, ship, vanilla), since each start's player needs different things first.

The start message and the guide are the only teaching a player gets ([the first hour](first-hour.md#decisions)), and every player story is written for a player who has not read anything else ([player stories](player-stories.md)). So the guide decides whether a player who knows nothing can find out what to do.

## What the guide is today

[`FieldGuide`](../../src/main/java/com/nullandkale/nullspace/content/guide/FieldGuide.java) is a vanilla written book. [`GuideContent`](../../src/main/java/com/nullandkale/nullspace/content/guide/GuideContent.java) builds its pages from [`chapters.json`](../../src/main/resources/data/nullspace/guide/chapters.json), followed by a recipe page for each of 34 recipes, which [`GuideRecipes`](../../src/main/java/com/nullandkale/nullspace/content/guide/GuideRecipes.java) draws as crafting grids. Starts put it on a lectern in the ship ([placing things in the ship](first-hour.md#placing-things-in-the-ship)), and `/nullspace guide` gives a copy.

## What is wrong with it

- **It is full.** A written book holds at most 100 pages, and the guide uses all 100: a cover, 4 contents pages, 56 chapter pages and 39 recipe pages. Nothing more fits.
- **Its recipes duplicate the recipe book, and miss some.** Every NullSpace recipe is already in the player's recipe book, and the start message points there. The guide's own list leaves out the Tree Farm, Drone Bay, Mining Laser, Repair Bay, Salvage Turret, beacon helmet and green gem block.
- **The late game is missing.** No chapter covers the crash rebuild, alien plants and berries, green gems and geodes, habs and the golden apple trees, the Repair Bay and Salvage Turret, crews and `/crew`, the warp core, the space wither and beacon helmet, the Pad Package or the Synth. For a player who knows nothing, stages E and F of the [player stories](player-stories.md#the-stages-of-a-game) are invisible.
- **Chapters follow the systems, not the player.** The 28 chapters run from pads to the native ship API in the order the features were built. They are not ordered by what a player needs at each stage.
- **The book UI is poor at both jobs.** Short fixed pages split topics mid-thought. Contents links are the only navigation, and there is no search.

## The two designs to do

**The information.** What each start's player needs to learn, in what order, and in what words; which topics are shared and which belong to one start; and what is left to the recipe book, the machines' own screens and the start message. The audit's list of missing topics above is the starting inventory.

**The UI.** How the guide is opened (the item, the lectern a ship keeps it on, the command), how a player finds a topic and reads it, and how it shows the items and machines it names. A proposal from the audit, not decided: a screen with topics grouped by stage and a search box on the left, the topic's text on the right with each named item drawn as its icon, and no recipes, since the recipe book has them all.

Until both are designed, the book stays as it is and no chapters are added.
