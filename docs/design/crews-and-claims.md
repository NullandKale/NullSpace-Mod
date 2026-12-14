# Crews and claims

**Status (December 8): crews, power and claims on player ships and habs are built ([ships](#ships-as-built), [habs](#habs-as-built)); stations, wrecks and dungeons come next, with the warp core.** Until then stations keep their own owner and builder list. Multiplayer works like vanilla multiplayer with a bare-minimum Factions layer on top: crews, power, and claims on ships, stations and habs. Raiding is possible but is not the goal; what made the Factions plugin interesting was how it met ordinary Minecraft play, and here the ordinary play is ours: air, breaches, power, fuel, pads, docking, cannons and turrets. How it fits the game's stages and the other work is in [player stories](player-stories.md#f-crews-and-claims) and [habs and what space is for](habs-and-rewards.md).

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

**Claim** is one button at the place's controller (the Ship Controller, or the Station Core for stations and habs), there while the heart is alive. A wreck or a dungeon is claimed only with its power running, which is today's securing a site ([`SiteDefences.secure`](../../src/main/java/com/nullandkale/nullspace/worldgen/encounters/SiteDefences.java)). New, delivered and player-built ships are claimed for their crew automatically. Owners have **Unclaim**. A player who claims the vessel they stand in becomes its crew, with no other ship to go back to ([`LifeSupport.joinCrew`](../../src/main/java/com/nullandkale/nullspace/gameplay/crew/LifeSupport.java)).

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

## Ships, as built

Built December 8 for player ships. The numbers are in [`ClaimRules`](../../src/main/java/com/nullandkale/nullspace/gameplay/claims/ClaimRules.java), each player's power in [`Power`](../../src/main/java/com/nullandkale/nullspace/gameplay/claims/Power.java), the crews in [`Crews`](../../src/main/java/com/nullandkale/nullspace/gameplay/claims/Crews.java) and [`CrewCommand`](../../src/main/java/com/nullandkale/nullspace/gameplay/claims/CrewCommand.java), and the claims in [`ShipClaims`](../../src/main/java/com/nullandkale/nullspace/gameplay/claims/ShipClaims.java).

### What is claimed

- Claims are on on a dedicated server or a world opened to LAN. A ship is claimed while it has an owner and is not stored: every ship that already had one is claimed, started, delivered or flown.
- The claim belongs to the owner's crew, so an owner who changes crew takes their ships along. An owner in no crew gets a crew of one named after them.
- On a server where everyone starts in one shared wreck, the first player to join owns it (the owner's choice). The others need an invite to the owner's crew to build in, use or fly it. Where each player starts in a ship of their own, it is theirs.

### Who may do what

| Who | May |
| --- | --- |
| The owner's crew | Break and place blocks, open containers, use machines, fly |
| The owner only | Store, recall, scrap, unclaim, sign the title over. Players who could recall a ship before claims existed cannot while claims are on |
| A crew that may raid it | As its crew, but not the owner's part |
| Outsiders | Nothing on a private ship; the doors of a public one |
| Operators | As its crew |

An outsider who is refused reads, above the hotbar, who holds the claim and at what. Hitting players aboard follows the server's PvP setting, not the claim; item frames, armour stands and animals aboard are protected as blocks are.

### Ending and claiming

- The claim ends when the Ship Controller is broken or blown up, when its owner unclaims, or when the minute's check finds the controller gone. The owner is cleared, the title is void, and the ship is open to everyone, marked unclaimed.
- Flying an ownerless ship makes its pilot the owner, but not an unclaimed one: only the controller's **Claim ship** button claims it. Claiming needs a controller, the player aboard, and no travel or docking under way; the claimant gets a new title.
- **Claim ship** and **Unclaim** are on the controller's More tab. In single player neither they nor the claim line appear.

### Charge, and the friends' server

A member of the crew tends a claim while online and aboard. The charge fills in 2 hours with one there and runs down over 48 without, a minute at a time while the server runs. The `nullspace:full_power` game rule keeps every player at 10 and turns raiding off altogether: otherwise a crew of three would always outweigh a crew of one.

### Explosions

- A mob's explosion never breaks a claimed block, and neither does an outsider's. Its crew's, and those of a crew that may raid it, break as usual.
- An explosion with no entity behind it (a crash landing, a bed) is the world's own and breaks what it breaks.
- A TNT lit by redstone, a dispenser or another blast is charged to the player who placed its block, or else to the owner of the claimed ship it was lit in, so a raiding ship's cannon fires for its crew ([`ClaimTntMixin`](../../src/main/java/com/nullandkale/nullspace/core/mixin/ClaimTntMixin.java)).
- Every explosion still takes air.
- Not yet: a blast held in the queue for a ship that is travelling loses who made it, and when it lands it breaks the ship's blocks as the world's own would.

### Turrets

A turret on a claimed ship also shoots players outside its crew who are not in creative or spectator, while the server has PvP on ([`Turrets`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/Turrets.java)). On an unclaimed ship it shoots no players.

### What it shows

- The controller's **Claim** line, under its status: "Claimed by X: holds at N (charge P%)", and to the right of the tabs the reader's "Your crew: M", with "You can raid it" when that crew may. An unclaimed ship reads "Unclaimed: open to everyone" and "Your crew: M. You can claim this".
- `/crew`: the crew, each member's power (the leader and the offline marked), its total of its most, and every claim with what it holds at and its charge.

### `/crew`

A crew's name is one word of up to 16 letters, digits, - or _. A player creates or joins one only from no crew or a crew of one, and a crew left empty is gone. When the leader leaves, the longest-standing member leads and keeps leading if the old leader comes back. There is no field guide page: the guide is at its 100-page limit.

## Habs, as built

Built December 8 ([`HabClaims`](../../src/main/java/com/nullandkale/nullspace/gameplay/claims/HabClaims.java), with the hearts and protection of [`ShipClaims`](../../src/main/java/com/nullandkale/nullspace/gameplay/claims/ShipClaims.java)). A hab is taken at its Station Core, on its Ship Systems page ([habs](habs.md#the-controller)).

- **The heart** is the golden apple tree the hab was claimed with. A tree that has stopped growing still counts.
- **Claiming** needs a living tree, the hab's power on, and the player in the hab. It makes the hab private for the player's crew, and its security turrets stand down and its locked doors open.
- **Cutting down or blowing up that tree** ends the claim, and the hab is open to everyone. Unclaiming ends it too, but its turrets stay stood down.
- **An unclaimed generated hab** is open to everyone. A hab a player makes is theirs, claimed at once when its tree has grown ([made habs](habs.md#made-habs)).
- **Charge, raiding, explosions and turrets** work as they do for ships.
- **Single player:** there is no claim. **Take control** makes the hab the player's and stands its security down.

## Stations, as built

Built December 8 ([`StationClaims`](../../src/main/java/com/nullandkale/nullspace/gameplay/claims/StationClaims.java), with the hearts and protection of [`ShipClaims`](../../src/main/java/com/nullandkale/nullspace/gameplay/claims/ShipClaims.java)). A station is claimed at its Station Core, on its Systems page ([stations](stations.md#the-station-core)).

- **The heart** is the station's lit [warp core](warp-core.md#as-built-december-8). The owner and builder lists are gone: the claim's crew are the station's builders. A station saved with an owner but no core became public when the world was loaded.
- **Claiming** needs a lit core, the station's power on, finished construction and travel, and the player aboard. A burnt-out core is relit with a nether star first.
- **A player's own station** is claimed from its first block: deploying it takes a lit Warp Core, which is its heart.
- **Taking out the warp core** ends the claim at once, and the station is open to everyone. Unclaiming ends it too.
- **A dungeon station's** security turrets stand down when it is claimed.
- **A derelict ship** is claimed with its power running, and becomes a live ship of the claimer's, ready to fly.
- **Neutral ground** (Sol's station, Terra Harbor) is never claimed: nobody breaks or places there, and explosions break none of its blocks, even in single player.
- **Charge, raiding, explosions and turrets** work as they do for ships. **Single player:** there is no claim, and an unclaimed station is the player's to use and build.
