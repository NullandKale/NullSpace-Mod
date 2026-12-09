# Station construction and docking reference

The [station guide](stations.md) covers everyday play and the [station pieces document](station-modules-and-systems.md) covers the design. This reference lists the rules, limits and failure behavior of the current implementation, for builders, server operators and anyone changing the code. It covers [`gameplay/station`](../../src/main/java/com/nullandkale/nullspace/gameplay/station) and the parts of [`gameplay/docking`](../../src/main/java/com/nullandkale/nullspace/gameplay/docking) that stations rely on.

## Access

Access is decided in [`StationAccess`](../../src/main/java/com/nullandkale/nullspace/gameplay/station/StationAccess.java). These roles are what is built; on December 7 the owner decided that crews and claims replace them ([crews and claims](crews-and-claims.md)). Three roles apply to a station:

| Role | Who | May |
| --- | --- | --- |
| **Owner** | The player who started it, or any server operator | Everything, plus rename, invite and remove builders, change public or private |
| **Builder** | Invited by the owner (the invited player must be online at the time) | Build, edit blocks, use storage and the core |
| **Visitor** | Anyone, if the station is public. Everyone, if nobody owns it | Operate internal doors, use dock controls, the Station Core, a crafting table and a stonecutter. Cannot edit blocks, open protected storage or change berths |

A **returning visitor** (a player aboard whose record says which ship they came from) keeps the door access needed to get back, even if public access is switched off. A station under construction cannot be edited or used except through the build itself.

**A station nobody owns is not protected.** Derelicts from [encounters](ftl-journeys.md) and the stations the world generates, such as those orbiting planets, have no owner, so any visitor may open their storage, use their machines and change their blocks ([`StationAccess.unowned`](../../src/main/java/com/nullandkale/nullspace/gameplay/station/StationAccess.java)). Up to 0.9.0, generated stations were protected like a player's, and a visitor found every chest, machine and block refused without a word. A derelict becomes protected property when a player claims it (see [ship ownership](ship-recall.md)). The rename, builder and access controls stay with an owner, so nobody holds them on an unowned station.

Doors operated by docking cannot be toggled by hand. A door under a redstone signal cannot be overridden remotely, and the player is told so.

While a vessel jumps, moves or docks, its area refuses block changes. A pressure plate or button that tries to come up in that time tries again every half second until the lock ends ([`TransferLocks.retryRelease`](../../src/main/java/com/nullandkale/nullspace/gameplay/travel/TransferLocks.java)). Up to 0.9.0, a plate stepped off during a jump stayed down for good and held its door open.

## Visiting a station

1. At the controller open **Destination > Ports**. Select a port as the destination. The list updates as stations finish loading and berths become free.
2. Return to the controller and press **Dock**. Autopilot navigates, aligns, approaches and clamps. Closing the terminal does not cancel it.
3. Open the dock door and walk through. A short transition boards the station with your inventory.
4. Return through the same port. When all crew are back, **Undock automatically** at the ship's controller or port closes and checks the doors, backs away and releases the berth.

**Cancel** stops an approach before capture. A port belonging to another player's ship needs that ship to accept the request at its controller or port. The controller then shows **Accept** and **Decline**. Stations accept according to their access setting. Power loss or an obstructed route stops a maneuver safely. A ship cannot thrust, jump or land while it is connected.

**Emergency departure** is available from the visiting ship when an airlock is damaged. Return the crew first. It tries to close the surviving doors and then backs away. It waits if propulsion has no power or the corridor is obstructed, and a damaged seal keeps its real vacuum consequences.

### The tunnel and the joint

After a compact dock captures, the visitor's hull moves beside the berth and a lit docking arm with a floor and glass walls runs from door to door, walked through with no transfer (see [docking](space-encounters-and-docking.md#two-hulls-one-walk)); a dock whose hulls stand apart has a short collar on each hull instead. Its collars have a saved recovery plan and retract before departure, preserving the hulls' own blocks. They are excluded from ship inspection and from cargo capture. A passenger standing in a collar prevents retraction.

Boarding and returning across an established joint need power from neither vessel: the arm carries its own air for the crossing (and a door transfer holds passengers on an interior floor), and low cabin oxygen never locks the route. Oxygen simulation, and the power needed to move a ship, are unchanged. Docking does not merge the vessels' air or power.

An exterior door that is not part of a mated joint opens into vacuum, so wear a suit when using it outside a sealed connection.

## Ports on ships

The **Docking Base directly below any standard door**, facing outward, makes a port. The door needs its full frame, normal walking room inside and a clear exterior approach. The Docking Base decides which side faces space, the door itself may face either way along that axis, and a base turned sideways relative to the doorway is invalid. The base connects through the hull to the controller and the power bus.

Older two-door airlocks with top controllers and connectors remain supported and keep their saved construction. Updating never rebuilds a player's ship.

## How construction runs

Station building is a saved, replayable block plan, never a live paste:

1. **Reserve and pay.** The build reserves a clear region, then takes the kit from the player's inventory with a *receipt*: a token stored together with the saved inventory. A redeemed kit cannot create a second station, and if the server stops between taking the kit and the save, startup settles the receipt (a build that was not paid for is removed or rolled back).
2. **Queue.** The plan is saved on the station as `stationBuild`. The station is unavailable to docking and editing while it exists.
3. **Place.** [`StationBuilds.tickBuilds`](../../src/main/java/com/nullandkale/nullspace/gameplay/station/StationBuilds.java) places up to 384 blocks per tick for the first station with work, and player work goes first, ahead of world-generated places. It keeps the plan's chunks loaded, and restarting an interrupted job replays the same plan.
4. **Commission.** When placement is complete, fuel is provisioned in each generator, battery charge is set once, supplies are stocked once, air and power requests are set, and the world is saved *before* the station is published as ready, so a crash cannot expose a half-built station.

Existing blocks, containers and occupants stop a placement. A piece never overwrites a player's construction: the message names the obstructing block and coordinates, and the player is asked to move any occupant first.

### Kits and limits

- Deploying a station takes a Station Core and a lit Warp Core in Survival; a creative player needs neither kit nor core ([stations](stations.md#build-your-own-station)).
- A planned room costs one **Station Module Kit**, or two for a room or corridor 150 blocks or more in area ([`StationPlans`](../../src/main/java/com/nullandkale/nullspace/gameplay/station/StationPlans.java)). Creative mode consumes none.
- A room must join a room already built. The arrival hall comes first.
- Each owner may have **32 stations**. Generated places do not count.
- Each Station Core item starts exactly one station: its receipt is its station id, so redeeming the same core twice is refused.

### The station's area

Choosing a design needs the station ready and not travelling, no other registered vessel overlapping the full 128 × 128 it may grow into, all of that area free of blocks, and no entities in the new part. When the plan is ready, the area grows to the plan's size (all its blocks, at most 128 × 128), so every berth stands on its edge. Growing uses no kits and changes no existing block. It conserves existing gas and fuel. New rooms fill from their own pumps. The station tether measures distance outside the build area, so distant interior rooms do not trigger a return to the core.

## Station systems

- Stations use the shared power bus, finite atmosphere, equipment diagnostics, computers and camera feeds. They need no engines, ship controller, surface pad or launch inspection.
- Closing a bulkhead blocks gas without disconnecting the surrounding power bus. Real blocks and room pressure determine safety, and the doorway graph only provides routes.
- Rendering supports up to **twelve vessels within 4096 blocks** within a total budget of **sixty-four 32-block sections**, so one full station and eight visiting ships fit. Section boundaries never clip collision, boarding or gas flow.
- The claim's crew can rename the station and switch docking access on its Station tab ([stations](stations.md#the-station-core)). Public docking grants no building or storage rights.
- A station keeps its identity, hull and contents if its core breaks. An authorized builder can place and use a replacement core.
- The first powered port turns the temporary construction connection into an ordinary dock. Until then, **Return to construction ship** is available at the core.

Legacy station commands remain for development fixtures. Normal navigation only discovers existing stations.

## Explicit regeneration

Normal visits never rebuild a station. A regeneration is requested by writing a world-local file, `nullspace/station-regeneration-request.json`, with these fields:

- a version (currently 1) and a request id;
- the ids of 1 to 32 stations;
- the metadata hash of each station as it was when the request was made, so a station that changed since is refused;
- a verified backup.

On the next server start ([`StationRegeneration.applyPending`](../../src/main/java/com/nullandkale/nullspace/gameplay/station/StationRegeneration.java)), the request is validated and turned into ordinary saved construction jobs, and the request is archived. Replaying a completed request does not rebuild anything again. If the request is invalid, the server logs it and keeps both the request and the backup.

Regeneration replaces the selected stations' blocks, containers and equipment with the *current* template. It keeps the station's identity, name, access, ownership, region and position, and keeps every other ship record. Crew and visiting ships must be returned before it is queued. A player who enters the rebuild area pauses the clearing until they leave, and an interrupted rebuild resumes through the same build journal.

Compact Waypoints regenerate with two current Docking Bases under ordinary doors. Expanded ring stations keep their larger envelope and regenerate with eight berths.

## Where this is tested

[`StationGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/station/StationGameTest.java), [`StationExpansionGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/station/StationExpansionGameTest.java), [`StationRegenerationGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/station/StationRegenerationGameTest.java) and [`DockingRecoveryGameTest`](../../src/gametest/java/com/nullandkale/nullspace/gameplay/docking/DockingRecoveryGameTest.java) cover building, receipts, expansion, regeneration and complete docking round trips (both on a live server and in the graphical suite, which captures the station interior and dock controls during a full boarding round trip). [`StationExpansionTest`](../../src/test/java/com/nullandkale/nullspace/worldgen/stations/StationExpansionTest.java) checks the envelope arithmetic.
