# Stations and docking

A station is a place in orbit where ships dock, players live and build, and a ship's crew can stop, trade supplies and rest. This is the guide to using one, with the reasons behind how it behaves. The design is in [station pieces and systems](station-modules-and-systems.md), and every rule and limit is in [the station reference](station-reference.md). The docking mechanics themselves are in [space encounters and docking](space-encounters-and-docking.md).

Stations are real structures made of ordinary blocks. Docking, doors, air and power are the same systems a ship uses, so what you learn on your ship carries over.

## Dock and visit

New ships come with a compact docking port. To visit a station:

1. Launch, then open **Destination > Ports** at the Ship Controller. Regions populate on their own as you arrive (see [orbital population](space-world-generation.md)), and their ports appear in the list as they finish loading. There is no "prepare" button, and browsing never creates anything.
2. Back at the controller, press **Dock**. You can also select a port directly in Destination. Autopilot aligns and mates the ports, leaving clearance for small exterior steps and cameras.
3. A lit, enclosed docking tunnel bridges the gap. Open the normal dock door and walk through. A short loading transition carries you and your inventory aboard. Once clamped, the connection works even if either ship loses power.
4. Return through the same port. When everyone is back aboard, press **Undock**. Doors close and the tunnel retracts before the ships separate. A passenger standing in the tunnel prevents the tunnel retracting.

Occupied ports stay listed, with their status. Only completed stations with valid dock doors add usable ports.

### If it does not work

Clicking a blocked travel control asks the server for the current reason without starting any movement, and shows it on the controller, in chat and in the log (for example `Ship control EXPLAIN: Dock blocked: Destination port is occupied`). A later failure reports `Docking stopped: <reason>`, even after the controller is closed.

## Who may do what at a station

A station's **claim** decides who may change it ([crews and claims](crews-and-claims.md#stations-as-built)): the claim's crew build, use its storage and machines and run its construction, and a crew with more power may raid it. A station nobody has claimed, such as one the world generated or a derelict, is open to everyone: open its storage, use its machines, take it apart or build onto it. Sol's station and Terra Harbor are **neutral ground**: anyone uses them, nobody changes or claims them.

A claimed station is **public or private** to visitors. Visitors can open safe internal doors, including iron doors, and use the dock controls, the Station Core and the crafting table, but cannot touch storage or construction or edit blocks. Visitors already aboard keep their way back to their ship even if public access is later switched off.

Another player's ship must accept the dock request at its own controller. **Cancel** stops an approach before capture. Starting or moving a ship needs power, fuel and the crew in breathable cabins, but an established joint stays clamped without power. Cabin air stays finite throughout: losing breathable air never locks the boarding route, and docking never creates oxygen.

## Add a port to your ship

```text
[ door upper half ]
[ door lower half ]
[   Docking Base  ]
```

Any standard door works, including iron. Put the Docking Base **directly under the door**, in the pressure hull, facing outward, with a full frame, two blocks of walking room inside and a clear approach outside. The base operates an iron door without extra buttons. No second door, chamber or dedicated air supply is needed. A docking joint is airtight but does not refill cabin air.

Older saves replace removed equipment with solid iron blocks as areas load. For a dock, put the current base below its door and keep a solid lintel above. If the main controls were replaced, install a Ship Controller in the same position. Identity, cargo and generator fuel are kept.

## Build your own station

1. Bring a **Station Core**, a lit **Warp Core** ([warp core](warp-core.md#as-built-december-8)), **Station Module Kits** and a full space suit.
2. Choose **Deploy station** at the controller. A small construction platform is placed in a clear site with the Station Core and the Warp Core on it, and the ship docks to it. The station is yours from its first block: its core is the claim's heart. A creative player need not carry a core.
3. Open the dock door and walk through, wearing the suit. The tether uses the ship's finite oxygen, so keep the ship's air and power running. The ship cannot leave while builders depend on its return route.
4. At the Station Core open the **Station** tab and choose what the station grows into: **Rivet** (4 cargo piers), **Halcyon** (a docking ring of 8) or **Bastion** (8 docks on its arms). The whole station is planned once, in the background, as that maker's harbor ([procedural ships](ship-generator.md#harbors)), and its area grows to the plan's size, at most 128 × 128, so every berth stands on the edge where a ship can reach it.
5. Build the planned rooms from the list, one at a time, each joining what is built. A room takes one kit, or two for a large room or a long corridor. The **arrival hall** comes first: it moves the Station Core and the Warp Core off the platform into the hall, takes the platform away and brings whoever stood on it inside.

You can also build by hand anywhere in the station's area; a block in a planned room's way holds that room back until it is cleared. Ordinary framed doors become route nodes automatically, and rooms, power and air come from the blocks you place. New rooms get air from their own powered pumps, so allow time for them to fill. The lit core gives the station its power ([`StationPlans`](../../src/main/java/com/nullandkale/nullspace/gameplay/station/StationPlans.java) plans and builds it).

Stations built from the old tile pieces keep their blocks and are built onto by hand.

Screens: [the Station Core](../images/station-core.png), [a planned design](../images/station-design-planned.png), [complete ring](../images/full-station-ring.png), [seen from another ship](../images/full-station-remote.png), [far berth](../images/full-station-far-berth.png), [far-side port discovery](../images/far-station-port-discovery.png), [Waypoint ports](../images/discovered-waypoint-ports.png), [visiting in a purchased ship](../images/purchased-ship-station-visit.png), [docked blackout arrival](../images/docked-blackout-arrival.png).

## The Station Core

The Station Core opens the station's **Systems** page ([`ShipSystemsTerminal`](../../src/main/java/com/nullandkale/nullspace/ui/apps/ShipSystemsTerminal.java)): its warp core under the title (lit, failed containment, burnt out or cracked sockets), problems, endurance and machines, as on a ship. Its **Station** tab has the station's name and **Rename**, **Crew only** or **Let visitors in**, **Back to my ship** for whoever came by a ship, and, for the claim's crew, the design choice and then the room list with each room's kit cost and **Build**. A hab's Station Core opens the same page with its tree ([habs and what space is for](habs-and-rewards.md#the-hab-controller)), and a derelict's offers **Claim ship** ([the derelict's claim](../images/derelict-claim.png)).

## The places you will find

- **Orbital stations**: planned, furnished stations by Rivet, Halcyon or Bastion, in Sol's home orbit and some other zones, with berths for visiting ships. The old Waypoint Station and Manufacturer Exchange are no longer built.
- **Abandoned stations**: the same planner, found through FTL journey contacts.

**Sol's station gives air and a way to make fuel** (owner, December 10). It is neutral ground, so nobody can repair or change it ([crews and claims](crews-and-claims.md#neutral-ground)), and before this a player who reached it could do nothing there. Its plan keeps two services that the wreck's damage never touches ([`EncounterStations`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/EncounterStations.java)):

- **Air.** A working Air Supply stands in the arrival hall, where anyone can fill a canister, with a barrel of eight empty canisters beside it when the station is first built.
- **A tree farm.** One room becomes a garden of oak trees in dirt beds, each bed lit so its sapling grows, with a working Generator and Air Supply and a row of furnaces ([`RoomsLiving.treeFarm`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/RoomsLiving.java)). On neutral ground anyone may cut the trees' logs and leaves there, and nothing else ([`TreeFarms`](../../src/main/java/com/nullandkale/nullspace/gameplay/station/TreeFarms.java)). Each bed is sunk one block into the floor, since a room is five blocks high and an oak's sapling needs six clear. The farm and the arrival hall are left whole by the wreck's damage ([`EncounterStations.neutral`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/EncounterStations.java)). Breaking a tree's bottom log plants an oak sapling in its place, so the beds never empty. The logs burn in the Generator, which starts with eight coal, and keep the station's air on; furnaces turn them into charcoal to take away.

Terra Harbor gets neither: Terra has air and trees.

They are saved once and persist. Visiting never repairs, restocks or refills. If you break something, it stays broken until someone fixes it. See [orbital population](space-world-generation.md) for where they are.

For each block's screen see [equipment controls](ship-block-ui-design.md).

## Built December 8

- **Claims replace the owner and builder list.** A station is claimed by its lit warp core, and the claim's crew are its builders; protection and raiding follow [crews and claims](crews-and-claims.md#stations-as-built). Sol's station and Terra Harbor can never be claimed and are always protected.
- **Generated stations** are wrecks to repair and use, open to everyone until a crew relights the core and claims it ([warp core](warp-core.md#as-built-december-8)).
- **Building your own station** is rebuilt on the ordered harbor designs ([above](#build-your-own-station)); the old tiles screen, Assemble and Expand are gone.
- **The Station Core** opens the Systems page ([above](#the-station-core)), and is also a hab's controller.
- **What a station gives that a hab does not:** docks, so it is where crews meet and trade by hand, and orbit in a zone, so a station in a rock field mines with its Drone Bay while its crew is away.
