# Endgame testbed ship

Status: built and tested; the vault took the Cargo Scoop and every item of this mod on December 6, and the scoop became the Drone Bay, set into the hull, in 0.10.1. A ship to pick in the beacon's catalog (and the starting-ship list) for testing the late game: small, one deck, and able to feed and fuel itself. Its design is a catalog entry, `endgame_testbed`, in [`catalog/ships.json`](../../src/main/resources/data/nullspace/catalog/ships.json), the last one.

## What it is

A one-deck Rivet spine ship, 32 blocks at most each way like every ship: the bridge at the nose with the docking door, a hall, four rooms in two mirrored pairs and engineering at the stern. It is planned like the other ships ([`ShipPlanner`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/ShipPlanner.java)), except that its four side rooms are named in the catalog (`rooms`) and are deeper (13 blocks) than the ship rooms it draws from a role.

| Room | What is in it |
| --- | --- |
| Farm | Wheat and carrots in beds with water, cocoa pods ripe on a wall of jungle logs, sugar cane on sand beside water, composters and a chest of seeds ([`RoomsTestbed.farm`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/RoomsTestbed.java)) |
| Pen | One fenced pen with a gate, hay and a trough just outside its back fence (a block inside is a step over the fence): six chickens, two cows, two sheep and two pigs, and a chest of food |
| Lava farm | Three columns, each a source of lava over dripstone with a pointed dripstone hanging over a cauldron, walled in stone. The dripstone fills the cauldron with lava, and a bucket of lava burns in a generator for a hundred items' worth. A chest of buckets, lava and coal blocks |
| Vault | Down the left wall chests of materials, every item of this mod (four chests) and gear, then a bank of bookshelves; an enchanting table two cells from the shelves on two sides (sixteen shelves, full power); down the right wall the treasure chest, the air supply, smithing, anvil, grindstone, stonecutter, two brewing stands and the magic chest, which the left wall has no room for. In the back right corner the ship's Drone Bay, set into the hull (the back wall, else the right wall) so its drones launch into space, with four drones in its slot and an empty double chest running from it into the room for what they bring from rocks ([`RoomsTestbed.vault`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/RoomsTestbed.java)). The pen's chest is the ship's food |
| Engineering | The usual generators (a stack of coal in each), air supplies and engines |

## The stock

The rooms mark each chest as a `stock` point with a kind, and [`RoomEntities`](../../src/main/java/com/nullandkale/nullspace/gameplay/shipyard/RoomEntities.java) fills it when the ship is delivered ([`TestbedStock`](../../src/main/java/com/nullandkale/nullspace/gameplay/shipyard/TestbedStock.java)): a full set of netherite tools and armor, an elytra, totems, a trident and a mace; ender pearls and eyes, nether stars, enchanted golden apples, experience bottles, lapis and anvils; diamond, emerald, netherite and stacks of blocks; food; every item of this mod, a stack of each (or 16 of a thing that stacks higher), in the order the items were registered, across four chests: upgrades, suits, machines, the farm machines and drones, green gems, the Pad Package and the rest ([`TestbedStock.everything`](../../src/main/java/com/nullandkale/nullspace/gameplay/shipyard/TestbedStock.java)), so a new item joins the testbed by being registered; TNT for the Mining Laser with the materials; seeds, cocoa beans, bone meal, nether wart and saplings for a Tree Farm's ring; and lava buckets, coal and charcoal blocks. The treasure chest takes the highest vessel treasure table.

## Not done

Nothing checks yet that the dripstone fills a cauldron in a delivered ship (it is vanilla's mechanism and needs random ticks), that the ship delivers on a 32 by 32 pad with its ramp, or that all the stock works in play. [`EndgameTestbedGameTest`](../../src/gametest/java/com/nullandkale/nullspace/worldgen/ships/EndgameTestbedGameTest.java) checks the plan, the crops, the lava farm, the animals, the stock chests, that the four space chests hold every item of this mod (108 slots; there are 84 items since the alien plants and their berries, December 8), and the scoop with its drones and two chests. If the testbed's rooms do not fit, the catalog logs an error and leaves it out rather than failing to start.
