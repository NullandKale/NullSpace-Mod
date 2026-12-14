# Ship generation

Shipyard ships are generated, not hand built. A **spec** always builds the same ship, so a catalog entry is a short recipe, and a derelict or encounter can ask for a random one. This document covers the manufacturers and roles a ship is designed around, how a planned ship is laid out and built, the tiny starter ships, the station tiles that share the older grid machinery, the review galleries, and the manufacturer harbors. How ships are delivered is in [the shipyard](shipyard.md), and how stations are generated, wrecked and stocked is in [station generation](station-generation.md).

The code is [`ShipSpec`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/ShipSpec.java), [`ShipPlanner`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/ShipPlanner.java) and [`ShipStructure`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/ShipStructure.java) for planned ships, [`TinyShipGenerator`](../../src/main/java/com/nullandkale/nullspace/worldgen/shipgen/TinyShipGenerator.java) for tiny ships, and [`ShipBlueprints`](../../src/main/java/com/nullandkale/nullspace/worldgen/ships/ShipBlueprints.java) for the catalog.

## Manufacturers

Ships and stations should have a recognizable manufacturer, a clear job, useful rooms and a distinctive outline, while staying buildable from ordinary blocks and editable after placement. Manufacturer and role are separate choices. The manufacturer defines *how* a ship is designed and the role defines *what it must do*, so a freighter and a scout from one maker should look related without sharing a floor plan. The names are working names.

| Manufacturer | Personality | Hull habits | Interior habits |
| --- | --- | --- | --- |
| Rivet Works | Practical, repairable industrial equipment | Exposed engine pods, broad cargo sections, a blunt or stepped nose, a strong structural spine | Direct service corridors, workshop beside engineering, cargo near the dock |
| Halcyon Aerospace | Quiet, efficient exploration ships | Tapered nose, swept shoulders, a narrow tail, integrated engines, grouped windows | A forward bridge, brighter crew areas, observation spaces, machinery apart from living space |
| Bastion Shipbuilding | Durable, disciplined fleet hardware | Angular bow, recessed windows, a compact bridge, heavy shoulders, protected engines | Short routes to controls and machinery, compartment bulkheads, compact crew rooms, an alternate route on larger ships |

Colors reinforce an identity, and changing paint alone does not make a different manufacturer.

**What the generator does today.** The maker ([`Spec.Maker`](../../src/main/java/com/nullandkale/nullspace/worldgen/shipgen/Spec.java)) chooses the palette and accent colour, and a little of the outline: Halcyon ships have a wider bridge and engineering, and Bastion ships a broader hall. The tapered noses, swept shoulders, angular bows and protected engines of the table above are the design target for a future exterior pass, not current behavior.

## Roles

| Role | Space priorities | Shape priorities |
| --- | --- | --- |
| Scout | Bridge, sensors, small engineering and compact crew space | A small forward section and a clear propulsion arrangement |
| Freighter | An accessible hold, workshop and engineering, with a modest bridge and crew area | Cargo volume visibly dominates |
| Explorer | Crew space, workshop, stores, observation and engineering | A longer inhabited section, with extra decks when size allows |
| Patrol (not built) | Bridge, supported cannon placement, engineering and compact stores | A clear firing direction, protected machinery and a compact outline |

Small ships combine functions in one room, and larger ships earn separate rooms and routes. A tiny scout is not given a kitchen, bedroom, cargo room and engineering room as four unusable closets. The role sets the wish list of rooms (see [rooms and resources](ship-rooms-and-resources.md)).

## Planned ships: a small station with a helm and engines

A planned ship is laid out and built by the station pipeline. That pipeline separates a pure planner (`StationPlan`: rooms, doors, berths) from a renderer ([`StationStructure`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationStructure.java)) and the room designs (`StationRooms`, `RoomKit`), so ships get the station shell, two-block floors, pressure-plate doors, log piers, palette rules and every room design. The spec is maker, **size** (small, medium, large), role and seed, and a design may also name its side rooms instead of drawing them from its role (the [endgame testbed](endgame-testbed.md) does).

[`ShipPlanner`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/ShipPlanner.java) lays a ship on one straight spine, nose to tail, in mirrored pairs, and [`ShipStructure`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/ShipStructure.java) renders it and adds what makes it a vessel:

- **Bridge** at the nose, 13 wide, with the docking door in its nose wall, the helm a few steps in with a walkway either side, forward screens, a terminal, a scanner and two pilot seats. The helm is the ship's controller. A camera looks out over the door.
- **The ramp.** The docking door sits two blocks above the ground, because the hull has a floor layer under it, so a three-wide flight of stairs, solid under each step, climbs from the ground to the door as part of the ship and it works on any pad. [`HullScan`](../../src/main/java/com/nullandkale/nullspace/gameplay/ship/structure/HullScan.java) ignores a pad's own computer and a delivery beacon even when the ramp's first step touches one.
- **Engineering** at the stern with four engines in the stern wall behind two clear rows, and generators with batteries down the side walls. Every room has an Air Supply, so engineering grows with the ship: four generators and batteries on a small ship, up to eight on a large one.
- **Small** ships have one deck and two pairs of side rooms: a large pair (12 deep) and a small pair (8 deep), in either order.
- **Medium** and **large** ships have two to four decks around a stair hall behind the bridge. Every deck has a hall with a mirrored pair of side rooms, alternating large and small down the ship, and the upper decks add a room at the nose above the bridge and one at the stern above engineering. Decks follow the station level rule: a two-block floor and five clear rows.
- **Roles** pick the rooms: a freighter always carries a cargo hold, an explorer a lab, a scout a commons; the rest come from weighted pools that avoid repeating a room. Only a large ship's pool holds the **mining bay** ([`RoomsWork.miningBay`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/RoomsWork.java)): a Drone Bay in the middle of the back wall with two drones in its slot, a double chest each side touching it for what it gathers, a scanner to name the zone's rocks, a crafting table and a drone in a frame. A freighter draws it most often, then an explorer, then a scout. A derelict's wrecked bay has lost its drones.
- **Sizes.** Small ships are about 23 wide and 29 long on one deck, medium about 25 by 31 on two, and large about 27 by 32 on three or four, all within 32 by 32 by 32 with the ramp included.
- **Doors before air.** A planned ship sets the `generatedRooms` flag, so its doors are powered before its Air Supplies, and a delivered planned ship spawns its frames and stands once.
- **Derelicts and encounters.** A derelict planned ship keeps its frames and stands, one chest per room is marked to hold supplies, and a blocked freighter door is the door of the hoard room ([station generation](station-generation.md#the-derelict-state-built-november-14)).

The room designs themselves, with their rules, entities and empty containers, are described with the station rooms ([station generation](station-generation.md#room-set-decided-november-13)); a room that cannot be furnished well at a ship's size is not offered.

## Tiny ships

The three tiny ships (Rivet Spark, Halcyon Wisp, Bastion Dart) are a bridge and engineering on one deck, built by [`TinyShipGenerator`](../../src/main/java/com/nullandkale/nullspace/worldgen/shipgen/TinyShipGenerator.java). The bridge combines controls, sleeping, crafting and small storage; engineering holds working power, air, battery and propulsion. There is no additional bedroom, workshop, cargo or airlock room. The footprint is 9 by 15 including equipment and trim, 5 blocks high, fitting a 16-by-16 pad; the bridge interior is 7 by 6 and engineering 7 by 5, with a central bulkhead door and a clear aisle. The dock enters the bridge and the engines occupy the stern. The [earlier sketch](../images/tiny-ships-and-stations-draft.svg) remains a design reference.

One shared two-room program serves all three makers with simple maker treatments. New space starts default to Rivet Spark unless configured otherwise. Tiny presets are for new starts and beacon delivery, and are excluded from random population and salvage selection. A tiny design must be a scout (the catalog refuses anything else).

## The catalog

[`catalog/ships.json`](../../src/main/resources/data/nullspace/catalog/ships.json) holds every design, and each one must carry a `generate` block. The nine full-size designs are planned ships, one small, medium and large per maker, recorded as maker, size, role and seed:

| Maker | Small | Medium | Large |
| --- | --- | --- | --- |
| Rivet Works | Bolt (scout) | Hauler (freighter) | Ranger (explorer) |
| Halcyon Aerospace | Swift (scout) | Courier (freighter) | Horizon (explorer) |
| Bastion Shipbuilding | Ward (scout) | Tender (freighter) | Pioneer (explorer) |

The tiny designs set `"tiny": true` and carry maker, role and seed. [`ShipBlueprints`](../../src/main/java/com/nullandkale/nullspace/worldgen/ships/ShipBlueprints.java) plans every design at startup (the plan is pure geometry, so sizes, decks and helm positions are known to the unit tests and the client without block registries) and builds a design's blocks the first time they are needed. A design that names rooms that do not fit is left out with an error in the log instead of taking the catalog down. To change a design, change its spec or the generator; there are no hand-edited templates.

Captures: [Rivet Bolt](../images/rivet-bolt.png), [Halcyon Swift](../images/halcyon-swift.png), [Bastion Ward](../images/bastion-ward.png), [Rivet Hauler](../images/rivet-hauler.png), [Halcyon Courier](../images/halcyon-courier.png), [Bastion Tender](../images/bastion-tender.png), [Rivet Ranger](../images/rivet-ranger.png), [Halcyon Horizon](../images/halcyon-horizon.png), [Bastion Pioneer](../images/bastion-pioneer.png), [showcase exterior](../images/manufacturer-station.png), [Rivet workshop](../images/rivet-workshop.png), [Halcyon observation](../images/halcyon-observation.png), [Bastion operations](../images/bastion-operations.png). The ship captures predate the generator and show the earlier hand-built versions of the same nine designs.

## What a finished ship must pass

- It fits the pad and the 32 × 32 × 32 allocation, including trim and equipment, and keeps launch, docking approach and engine exhaust clear.
- It has exactly one Ship Controller and the engines, generator and air equipment its job needs, using current hardware and real upgrade slots.
- It has a framed standard door on a Docking Base with usable boarding space inside and a clear approach outside.
- A checked walking route runs from the dock to every room and machine. A graph edge alone does not prove clearance. Each stair flight has a landing cell in front of its first step, so a person walks in line with it, and [`StairWalkGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/shipyard/StairWalkGameTest.java) walks a real player up every flight of a medium and a large planned ship's stair hall.
- Occupied compartments are sealed and supplied with air, and the power demand is met. Fuel, upgrades and starting resources initialize once and survive delivery, travel and recovery.
- **No spikes.** An iron bar or glass pane with nothing beside it to join stands as a bare post. The last pass of a station, hab or ship build, and of a wreck's damage, removes every bar and pane that joins nothing on any side ([`StationStructure.removeLonePosts`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationStructure.java)), so a stair rail ends where its line ends; [`StationStructureGameTest`](../../src/gametest/java/com/nullandkale/nullspace/worldgen/stations/StationStructureGameTest.java) and [`HabFurnishingsGameTest`](../../src/gametest/java/com/nullandkale/nullspace/worldgen/stations/HabFurnishingsGameTest.java) fail on one.
- It has a readable front, rear and propulsion arrangement and useful rooms, which is judged in game from the outside and by walking through it.

Generation has a fixed attempt budget. An impossible brief returns a clear failure before anything is placed and never loops or substitutes a different manufacturer or role. [`ShipPlannerTest`](../../src/test/java/com/nullandkale/nullspace/worldgen/stations/ShipPlannerTest.java) checks the plans, and [`RandomYardGameTest`](../../src/gametest/java/com/nullandkale/nullspace/dev/gallery/RandomYardGameTest.java) checks that every gallery ship is sealed, breathable and walkable from the ground up its ramp.

### Keep three views of a ship separate

The *design graph* says which rooms should connect and why. The *walking graph* says whether a player can really use those routes, including doors, stairs, headroom and landings. The *pressure compartments* say what is sealed with the doors closed and which outlets supply it. Once a ship is delivered, the placed blocks are authoritative: breaking walls or moving equipment updates topology and air, and generation data never restores the original layout. Keep a full-block pressure shell, since stairs and slabs can shape the exterior trim around it, and every pod and engine must remain face-connected to the ship.

## Station tiles: the grid machinery

The older grid generator in [`worldgen/shipgen`](../../src/main/java/com/nullandkale/nullspace/worldgen/shipgen) works on cell kinds, not blocks: a layout of rooms ([`Space`](../../src/main/java/com/nullandkale/nullspace/worldgen/shipgen/Space.java)) becomes walls, a hull envelope, frames, windows and doors ([`ShipGenerator.assemble`](../../src/main/java/com/nullandkale/nullspace/worldgen/shipgen/ShipGenerator.java)), and a mapper ([`ShipBlocks`](../../src/main/java/com/nullandkale/nullspace/worldgen/shipgen/ShipBlocks.java)) turns the kinds into blocks in the maker's materials. Today it builds the station tiles ([`StationGenerator`](../../src/main/java/com/nullandkale/nullspace/worldgen/shipgen/StationGenerator.java), furnished by [`StationFurnishings`](../../src/main/java/com/nullandkale/nullspace/worldgen/shipgen/StationFurnishings.java)) and carries the tiny ships' cells. A tile is 16 x 16, and each tile is one piece: an entrance, a workshop, a bedroom, a power room, a tunnel (promenade), a garden dome or an observation dome. Every piece comes in a few-windows and a many-windows version (`<id>_bright`); a dome is always roofed in glass, with mostly solid walls when it has few windows and glass all round when it has many.

- **Two stories.** Each story is six blocks tall with a one-block slab between, over a solid two-block floor, so the tile is 16 high and has no basement void. A flight of stairs runs along the south wall and another along the north, each with its landing, and the space under each step is solid. The slab is open over the last steps, where a person's head would meet it. [`StairWalkGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/shipyard/StairWalkGameTest.java) walks a real player up every tile's flights.
- **Doors.** Each side of a tile has two doorway slots, three blocks in from either corner, on each story. A slot is solid wall until a neighbour is joined, when a closed iron door goes in the first tile's wall and the second tile's wall is cut open behind it: four doors on every shared edge. The door approaches stay clear of furniture.
- **Furnishing.** Each hall is furnished in units against the west and east walls (the stairs hold the south and north), with open cells at the ends of each unit and a table to meet at in the middle. Every tile has an air supply (a power room has two, mirrored), the entrance holds the station core and its terminal at a reception counter, and a hall has at most one terminal and one scanner. Halls are lit by ceiling lanterns, wall lanterns at head height and flush floor lanterns, because the ceiling is six blocks up. [`StationGeneratorTest`](../../src/test/java/com/nullandkale/nullspace/worldgen/shipgen/StationGeneratorTest.java) checks light, sealed water and walking on every piece.
- **Loops.** A station's tile graph holds at most one closed loop. [`StationLayout.loops`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationLayout.java) counts them and [`StationLayoutTest`](../../src/test/java/com/nullandkale/nullspace/worldgen/stations/StationLayoutTest.java) enforces it.

## Review galleries

All are operator commands, in [`dev/gallery`](../../src/main/java/com/nullandkale/nullspace/dev/gallery):

- `/nullspace shipyard random [seed]` ([`RandomYard`](../../src/main/java/com/nullandkale/nullspace/dev/gallery/RandomYard.java)) builds a walk-through gallery of random planned ships: one row per size, one column per role plus a wild card, each with a random maker and seed. Every ship stands on its own registered, powered, fuelled pad with a sign giving its role, maker, size and seed. Each run builds a new gallery at a new site and never touches earlier ones.
- `/nullspace shipyard rooms [station <maker>]` ([`StationRoomGallery`](../../src/main/java/com/nullandkale/nullspace/dev/gallery/StationRoomGallery.java)) builds one of every station room type, in the small and large variants, in each maker (or one), each behind a lobby with a pressure-plated door and a label, so rooms are judged side by side.
- `/nullspace shipyard stations` ([`StationGallery`](../../src/main/java/com/nullandkale/nullspace/dev/gallery/StationGallery.java)) builds every station tile piece, few windows on one row and many on the next, each with a walk-in opening and a sign. Generated stations are previewed with `/nullspace shipyard stations preview` ([`StationPreview`](../../src/main/java/com/nullandkale/nullspace/dev/gallery/StationPreview.java)).

## Harbors

**Built December 8:** the three manufacturer harbors are laid out by the station planner ([`StationMethods`](../../src/main/java/com/nullandkale/nullspace/worldgen/stations/StationMethods.java)) and are the designs a player's station is built to ([`StationPlans`](../../src/main/java/com/nullandkale/nullspace/gameplay/station/StationPlans.java), [stations](stations.md#build-your-own-station)): Rivet's cargo piers with 4 berths, Halcyon's docking ring with 8, Bastion's docking arms with 8. A plan with fewer berths than its design promises is passed over for the next attempt. Twelve berths, the large-station target below, do not fit in 128 blocks with 34-block approaches. Berth reservations, holding points and queues, below, are not built.

**Decided December 7:** harbors are not a new kind of station. Their piers, rings and docking arms become more pieces for the station generator and for player-built stations ([stations](stations.md#built-december-8)), so generated stations vary more. The design below is kept as the source of those pieces.

| Manufacturer | Station | Harbor layout | Routes |
| --- | --- | --- | --- |
| Rivet Works | Rivet Exchange: cargo and maintenance depot | Branching cargo piers on a service spine, with outward berths along separated fingers and larger ships at the ends | Short dock-to-storage routes, receiving areas, workshops and a parallel crew and service corridor |
| Halcyon Aerospace | Halcyon Observatory: exploration and survey station | An open docking ring around a central hub, joined by spokes, with berths facing outward | A continuous passenger promenade, observation lounges and cross-routes through the hub, with service rooms off the main route |
| Bastion Shipbuilding | Bastion Watchpost: patrol support station | Separated docking arms around a protected command section, with angular bulkheads dividing groups of berths | Reception and stores near the docks, an alternate maintenance route and independent compartment isolation |

Design targets: 4 ships docked at once for a small harbor, 8 for a standard station and 12 or more for a large one. Berths declare the ship sizes and orientations they accept, and a station states its capacity for each size mix (twelve small berths do not mean twelve large ships fit). Berth positions, docked-ship envelopes and approach corridors are laid out first and decoration comes after, with room for the full ship, its orientation changes, its engines and a separation margin. A door socket's size does not set ship spacing.

Docking stays automatic. Choosing a station as the destination would assign a free compatible berth, and a single berth stays selectable. The berth and its corridor would be reserved before the approach, conflicting maneuvers serialized, and ships queued at holding points when the harbor is full. Reservations release on cancel, disconnect or failure and never release an existing clamp. Departure would be validated with neighbouring berths full, and arrival into the last free berth, with mixed sizes, offset ports, blocked approaches, damage and save and reload in the checks.

The station runtime already supports what this needs: one identity across a 128 × 32 × 128 area, shared power, a continuous air grid and sixteen render sections, where section boundaries create no air, block no routes and clip no collision.

## Not yet

| Step | State |
| --- | --- |
| Patrol ships, armed designs | Not built: no design has a weapon yet |
| Exterior variety (tapered noses, swept wings, fins, landing gear) | Not built; hulls share one shell treatment per maker |
| Harbor berth reservations, holding points and queues | Not built |
| Seed entry and reroll in the beacon | Not built (curated designs only) |
