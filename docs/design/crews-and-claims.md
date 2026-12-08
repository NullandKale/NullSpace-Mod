# Crews and claims

**Status (December 7): decided with the owner, not built.** Multiplayer works like vanilla multiplayer with a bare-minimum Factions layer on top: crews, power, and claims on ships, stations and habs. Raiding is possible but is not the goal; what made the Factions plugin interesting was how it met ordinary Minecraft play, and here the ordinary play is ours: air, breaches, power, fuel, pads, docking, cannons and turrets. How it fits the game's stages and the other work is in [player stories](player-stories.md#f-crews-and-claims) and [habs and what space is for](habs-and-rewards.md).

## Crews

A crew is a vanilla scoreboard team, so name colours, the tab list and friendly fire work as vanilla's do. Vanilla's `/team` needs an operator, so players manage their crew with `/crew`; operators can still use `/team`, and both act on the same team.

| Command | Who | Does |
| --- | --- | --- |
| `/crew` | anyone | Members and their power, the crew's total, and every claim with its charge and power |
| `/crew create <name>` | a player in no crew | Makes the crew; the maker leads it |
| `/crew invite <player>` | leader | Sends an invite |
| `/crew join <crew>` | the invited player | Accepts |
| `/crew leave` | member | Leaves; when the leader leaves, the longest-standing member leads |
| `/crew kick <player>` | leader | Removes a member |

There are no officers and no relations between crews. Friendly fire is off in crews made this way. A player who claims something while in no crew gets a crew of one, made for them and named after them, so every claim belongs to a crew.

The players aboard a ship were called its crew before crews existed ([independent ship actions](independent-ship-actions.md)). Everything a player reads says "aboard" for those now, so "crew" means one thing.

## Power

| | |
| --- | --- |
| A player's power | 0 to 10 |
| Online | +5 an hour: two hours of play fill an empty player (the owner's number) |
| Offline | Falls evenly to 0 over 48 hours: half at 24 hours (the owner's numbers) |
| A death | −2.5, from any cause; half an hour of play wins it back |
| A crew's power | The sum of its members' power |

Offline time counts only while the server runs, so a server that was down for a weekend does not wake with every claim open.

## Claims

Ships, stations and habs can be claimed. Journey derelicts cannot (they are signal content and fade), and pads stay unowned: holding a pad by keeping a ship on it still works ([pad holding](planet-farms.md#pad-holding)).

### Hearts

**A claim needs a heart, and a heart adds no power.** With a heart worth power, a crew of one could never be raided; without it, two equal crews stand off, and breaking that stalemate takes a siege.

| Place | Heart |
| --- | --- |
| Hab | A living golden apple tree or enchanted golden apple tree ([`TreeBlockEntity`](../../src/main/java/com/nullandkale/nullspace/gameplay/trees/TreeBlockEntity.java)) |
| Station | A lit [warp core](warp-core.md), and nothing else |
| Ship | Its Ship Controller |

**Claim** is one button at the place's controller (the Ship Controller, or the Station Core for stations and habs), there while the heart is alive. A wreck or a dungeon is claimed only with its power running, which is today's securing a site ([`SiteDefences.secure`](../../src/main/java/com/nullandkale/nullspace/worldgen/encounters/SiteDefences.java)). New, delivered and player-built ships are claimed for their crew automatically. Owners have **Unclaim**.

**Destroying the heart ends the claim at once,** and the place is open to everyone. A tree that has stopped growing is still alive.

Stations cannot be claimed before a player has a nether star. A repaired wreck can be used, open to everyone, until its core is lit.

### Charge and power

A claim is not weakened by its crew having others. Instead, a claim nobody looks after runs down:

- **Charge** falls while no member of the crew is in the claim (half after 24 hours, empty at 48) and fills again after 2 hours with one there. A member counts while online and inside the claim, or aboard a crew ship docked at the crew's station.
- **A claim's power** is its crew's power, but no more than its charge allows. A crew that is entirely offline loses claim power at the same rate as its own, not twice as fast.

So a claim holds as long as its crew keeps coming back. A crew can claim as much as it likes and holds only what it visits; visiting costs fuel and time. A ship its crew is aboard stays full; a spare ship left parked runs down and opens, which deals with abandoned ships.

### Raiding

A crew whose total power is **greater** than a claim's power may raid it. Offline members count at their decayed power. For that crew the claim is open: they may break and place blocks and open containers, their TNT and cannon shots break its blocks, and they may take it over. To everyone else it is still protected. **Equal power is a stalemate.**

On a protected claim, outsiders cannot break or place blocks, open containers, use machines or claim it, and their explosions and shots break none of its blocks. A public claim lets outsiders open its doors and dock; a private one admits only its crew. The crew are its builders: this replaces the station owner and builder list of [`StationAccess`](../../src/main/java/com/nullandkale/nullspace/gameplay/station/StationAccess.java). Mob explosions never break claimed blocks. Every explosion still takes air: that is physical, not protection ([explosions and air](habs-and-rewards.md#air-and-explosions)).

A raid that has opened a claim:

1. Break in.
2. Destroy the heart. The tree drops its sapling. The core drops as an item and keeps its nether star; breaking it out cracks containment, and breach monsters come until it is sealed ([warp core](warp-core.md)).
3. The claim ends.
4. Put in your own heart (replant the sapling, light your core) and claim it.

### Sieges

With the defenders at home their claim is at full charge, and an equal crew is held off. The attackers camp outside and kill whoever comes out (2.5 power a death), hold the defenders' pads and refuse their docking so they cannot restock, take the fields they mine, and wait for them to leave. The defenders inside need fuel for their air and food to eat. A hab with a tree is the best fortress: its air is free and its apples are food.

### Showing it

Each controller's header says "Claimed by <crew>: holds at 14 (charge 70%)", and "Your crew: 22. You can claim this" when the reader's crew could. `/crew` lists every claim with its charge and power.

## Turrets

A player's turret shoots mobs. When the server has PvP on, it also shoots players outside its claim's crew ([`TurretBlockEntity`](../../src/main/java/com/nullandkale/nullspace/gameplay/defence/TurretBlockEntity.java)). Turrets on an unclaimed place shoot no players. A dungeon's security turrets shoot every visitor until it is claimed, as now.

## Neutral ground

Sol's station and the Terra Harbor arrival hall ([`TerraHarbor`](../../src/main/java/com/nullandkale/nullspace/worldgen/sites/TerraHarbor.java)) can never be claimed and are always protected, so every crew has somewhere to meet. PvP there follows the server's setting.

## Kinds of server

- **Single player:** all of this is off; the player's ship, stations and habs are simply theirs and no power is shown. A world opened to LAN turns it on.
- **A friends' server:** a game rule keeps every player's power full, so crews are shared ownership and nothing ever opens.
- **A competitive server:** the defaults.
- Land outside our structures is a claims mod's business, as on any vanilla server.
