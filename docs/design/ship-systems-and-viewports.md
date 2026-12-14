# Ship systems, power and remote viewports

This is the architecture document for how a ship works as a system and how it is seen. It covers the hardware and the principles of its controls, ship identity and devices, the shared power bus, life support, doors, how cameras and monitors show other places, how other ships and celestial bodies are drawn, and how ship-to-ship damage works. Each section says what is built and why, and what is still open. The narrower documents are [fuel and power](ship-fuel-and-power-design.md) (the numbers), [the block UI reference](ship-block-ui-design.md) (each screen), [ship navigation](ship-navigation.md) (flight) and the [compute renderer plan](space-compute-renderer-plan.md) (how space is drawn). The code is [`gameplay/systems`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems), [`gameplay/scene`](../../src/main/java/com/nullandkale/nullspace/gameplay/scene), [`gameplay/combat`](../../src/main/java/com/nullandkale/nullspace/gameplay/combat) and [`model/power`](../../src/main/java/com/nullandkale/nullspace/model/power), [`model/air`](../../src/main/java/com/nullandkale/nullspace/model/air), [`model/space`](../../src/main/java/com/nullandkale/nullspace/model/space).

## Hardware and controls

A ship is machinery the player builds and operates. The guiding idea: **build the ship, add fuel, install the upgrades you want, and fly it from one controller.** A first-time player should not need to understand buses, allocation or command syntax. Everything needed is on the everyday screen, and everything else is one step away under **Advanced**.

| Equipment | Function |
| --- | --- |
| Ship Controller | One block holding flight, navigation, docking and engineering |
| Scanner | One block with System Upgrade slots. Upgrades add range and distant destinations |
| Camera | A small mounted camera, not a full cube |
| Monitor | A thin wall-mounted screen. Adjacent tiles join into one larger picture showing one selected feed |
| Docking Base | One base directly below any standard door. Bases mate automatically, then the player opens the door and walks through |
| Computer Terminal | A programmable computer, kept distinct from the controller (see [computers](planet-computers-and-rendering.md#computers)) |
| Engine and generator | Burn real furnace fuel from shared slots in the generator. Both take System Upgrades |
| Battery | Stores electricity and takes the same upgrade item |
| Air Supply | Supplies room air |

Earlier versions had many more blocks: separate flight, docking and engineering consoles, an airlock with top controllers, connectors and a chamber pump, tier-specific machines and a fuel tank. They were consolidated because each one added a thing to learn without adding a decision. What a player chooses is *where to put things, how much to power, and where to go*, so the hardware is as small as that set of decisions allows. Cameras and monitors are mounted on backing walls, and a newly placed unit needs a solid block behind it.

### Principles for the controls

1. **One screen for the everyday task.** The Ship Controller has one Destination selection, one primary **Engage** (with **Stop**) that runs a whole trip, the individual Launch, Jump, Land, Dock and Undock buttons under **Manual steps**, and Pilot and Ship camera, with ship status inline. Regions, landing pads and docking ports are all destinations, and the selection persists through a journey. See [ship navigation](ship-navigation.md).
2. **Show actions when they apply.** Tuning, allocation numbers and command syntax live under **Advanced**. Core actions stay discoverable, and a disabled control says what is blocking it when selected.
3. **Lists choose targets; they do not hide menus.** Choosing a contact, a pad or a room is a selection, followed by a verb.
4. **Say what is wrong and how to fix it.** A problem names the affected equipment or player and gives a concrete repair action. Expected failures return a result and not an exception.
5. **Graphical where it helps.** Engines and generators show fuel, work and output visually, with the terminal under Advanced. Scanners show upgrade slots and results. Monitors choose one feed for the whole screen.

The audit that drove this compared each old screen against the task a player was doing:

| Old screen | Problem | Now |
| --- | --- | --- |
| Ship controller, 11 actions | Vague categories hid the actual travel actions | One destination selection, direct buttons, inline status |
| Engineering, 10 actions | Repeated allocation clicks and command syntax | Power, air and fuel summaries, with tuning under Advanced |
| Docking, 10 actions | Cycling through contacts, with unrelated construction and emergency controls | Select a contact, then Dock or Undock |
| Airlock, 8 actions | Normal boarding mixed with exterior-door and emergency operations | Open the normal door and walk through, with maintenance under Advanced |
| Station core, 9 actions | One text field served as room coordinates, a name and a player | A room grid, named fields and access controls on one screen |

### Compact docking

```text
[ door upper half ]
[ door lower half ]
[   Docking Base  ]
```

One ordinary door and one base make a port. Wooden, iron and other standard doors work. No extra button block, top controller, chamber, airlock pump or inner connector is needed, and the base handles mating and door control. Leave normal walking room behind the door.

Autopilot aligns the bases and makes an airtight joint, and walking through the open doorway boards the other vessel. Cabin air stays finite: mating never refills it or exposes a connected cabin to vacuum. Undocking closes the doors before releasing the joint. The mechanics are in [space encounters and docking](space-encounters-and-docking.md), and the construction rules in [the station guide](stations.md#add-a-port-to-your-ship).

### Upgrades, fuel and what is open

Upgrade items (System, Advanced and Exotic grades) go in the engine, generator, battery or scanner, three slots each; see [ship fuel, power and upgrades](ship-fuel-and-power-design.md#upgrades) for the numbers and the removal rules. Fuel is furnace fuel in the generator, and nothing else. Engines and the generator draw from it, electricity flows through one hull-connected bus (section 2), surplus charges batteries and batteries cover shortfalls. A generator with nothing to do stops burning. Loading fuel must be enough to start generation from an empty battery.

Fuel endurance, output, storage and travel costs are working playtest values and need balancing against real play. Extra fuel grades, residues, maintenance and solar panels were proposed and are not built (see [the fuel document](ship-fuel-and-power-design.md#not-built)). The Air Supply has no redesign.

## 1. Ship identity and devices

A ship has one stable id, a bounded build, equipment, rooms and its own simulation state. The Ship Controller is an interface to those systems, not their owner: destroying or depowering it never erases stored energy, resets cabin air or stops life support that is otherwise working.

- **Membership comes from structure.** Equipment joins the ship's bus by being part of its connected structure. There are no cables, voltage tiers or conductive hull materials. A disconnected device loses bus service, and keeps its own stored energy or fuel according to ordinary block and item rules. Detaching and replacing a device must never produce resources.
- **Discovery is separate from travel validation.** A ship with an open door, a damaged cabin or a missing engine still needs working controls and diagnostics, so systems are discovered independently of the stricter launch inspection.
- **Identity is established before first launch** and reused through launch, landing, controller replacement and recovery. A pad id is a destination identity and not a ship identity. Replacing the controller inside the same build never creates a fresh battery or fresh atmosphere.
- **Ambiguity is explicit.** If damage splits a ship, or two controllers compete, the result is a repair or claim step and never a silent merge of inventories or energy. A surviving controller anchors its bus. With no controller, the largest component containing supply and control hardware is serviced, and equal-size ambiguous components stay offline.
- **Every device has an identity**: a stable id, type, ship-local position, enabled state and condition. A copy placed as a new block gets a new id. Ids are reconciled against real blocks after edits and loads, so a cached membership is never permission to power a missing block.

After a controller is destroyed, validated surviving equipment inside that ship's bounded area keeps working, and detached equipment stays offline until membership is resolved. The search never follows hull connections into another ship or into terrain.

## 2. Power

[`PowerBus`](../../src/main/java/com/nullandkale/nullspace/model/power/PowerBus.java) is the integer allocator, and the server owns it. Its terms:

| Term | Meaning |
| --- | --- |
| Generation | Sustained output of enabled, working generators |
| Battery | Stored energy, with capacity and charge and discharge limits |
| Allowance | The most a kind of machine may use: the sum of its working machines' levels ([`MachinePower`](../../src/main/java/com/nullandkale/nullspace/model/power/MachinePower.java)) |
| Demand | What that kind draws this tick: each machine's idle draw, or its level while in use |
| Grant | What the kind may use this tick, after supply and the shortage order. Never more than its allowance |
| Actual draw | Energy used by the work done this tick. Never more than granted |

One power unit supplies one energy unit per tick (20 per second). Each tick: membership and device conditions are reconciled; generation and usable discharge are pooled; air, then the helm, then doors are served in that order, and every other kind shares what is left in proportion to its draw (0.10.1, the playtest of December 6: "the power should work more like air"); consumers tick against their budgets; storage discharges only for demand beyond generation, and charges from what generation is left; and one state revision is published with allowances, grants, draw, storage and the reasons for any unavailable service. The balance is always `generated + discharged = consumed + charged + curtailed`, and a battery never charges and discharges in the same tick.

**Brownouts shed deterministically and keep the player's settings.** A machine held short shows "Power: short" on its screen and on the Ship Systems page, and delivery recovers when supply does, with each machine's level left as it was. The order is fixed: air, the helm, doors, then the rest sharing. The helm's limits per kind, its priority order and its profiles were removed in 0.10.1, so there is nothing to configure at the helm and nothing to get wrong.

**A blackout is recoverable without the powered computer.** Diagnostics stay readable (a passive local display), but powered commands need power. Generators and batteries have local **Manual restart** controls that re-enable supply and restore a control-power reservation, because needing the computer to restart the power that runs the computer would be a trap. A restart creates no energy. This is tested from an empty battery and from a supply switched off with the batteries empty.

Numbers (generator output, battery capacity, fuel costs) are in [fuel and power](ship-fuel-and-power-design.md).

## 3. Equipment

Each device has a small handler that reports identity, condition, supported commands, request, draw and output. There is deliberately no general plugin or automation framework. The computer calls the same command boundary that the terminal does, so it cannot bypass validation.

| Subsystem | Equipment | Loss of power |
| --- | --- | --- |
| Supply | Generator, battery | Generation stops. Storage keeps its energy |
| Controls | Ship Controller | Local diagnostics stay readable. Commands report no power. Other equipment continues |
| Life support | Air Supply | Refill stops. Air already in the room remains and is used or lost normally |
| Propulsion | Engines | Thrust and launch stop. A stale command produces nothing |
| Doors | Controller and framed doors or hatches | Remote movement stops. Doors keep their state and local operation |
| Cameras | Camera and monitor | Show no-power or stale. Never show the last image as live |
| Sensors | Scanner | Enhanced contact data stops. A hull you can see does not vanish |
| Drones | Drone Bay | Drones stay in the bay. Drones out finish their trips. What the cannon breaks is lost ([asteroid mining](planet-farms.md#asteroid-mining)) |

Camera and monitor power follows enabled hardware and server ticks. It does not depend on client frame rate, screenshot size or the number of viewers. Sharing a feed does not duplicate a camera's draw, and disconnecting every viewer does not refund an enabled camera. An explicit disable reduces consumption.

An engine's local thrust direction is opposite its exhaust, and opposed engines produce no fictitious net acceleration. Per-engine on and off is a device control.

### Air

Rooms hold air quantity and volume (see [the air model](planet-computers-and-rendering.md#air)). The key rules:

- Life support output is a consumer of delivered power, and air use, leaks and door exchange are independent of power. A blackout stops *replenishment*, and never deletes a room's air.
- Splitting or merging rooms conserves air. Opening a door exchanges it, a breach drains it over time, a repaired seal stops the loss and does not refill the room, and filling an entire compartment with no recipient records the gas loss rather than hiding it.
- Breathability has a threshold (25%). Tether oxygen draws from a real supplied room, so the tether obeys finite life support.
- The pump refills at its rated output, and open planetary rooms refill from the planet's air.
- Unattended ships pause. No offline air, fuel or generation. Loading chunks for a camera does not by itself turn simulation on.
- Systems are **opt-in** per ship through *Set up systems*, which needs a connected generator and Air Supply. A ship that has not been set up has no air and cannot take off, and a crew needs suits until it is. Nothing is silently inserted into a ship.

#### Seeing the air

Asked for after the playtest of November 25. A key (J by default, under NullSpace in the controls) toggles the **air view**. While it is on, the server sends the air of the vessel the player stands in, a ship, station or hab, twice a second: one level from 0 (none) to 15 (full) per cell, in a window 24 blocks across each way and 16 up and down around the player ([`AirView`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/AirView.java)). The client draws it as grey fog ([`AirViewRenderer`](../../src/client/java/com/nullandkale/nullspace/render/effects/AirViewRenderer.java)): each level is a shade from dark grey (thin) to white (full), mostly see-through, drawn as the faces where the level changes or meets a wall. A full room is an even haze, an emptier one a darker, fainter haze, and vacuum is clear. A room's air is the same throughout (the simulation spreads it at once), so the fog cannot show where air goes: since the live session of November 27 ("all I ever hear is the hiss") the server also sends the faces air leaks through, the worst 64 in the window, and each is drawn as a red square on the side of the cell it leaks through. The hiss plays at the worst of them, on the same face. The faces are world gizmos, depth-tested like the build previews, so walls hide the fog behind them. It is a copy for the eye only: the simulation never reads it back. Outside every vessel the field is empty. Half a second between updates is slow for fast changes, and is accepted for now.

**Gravity in space.** Asked for in the live session of November 27 ("items don't float when the player floats"). One rule for everything gravity pulls ([`Weightless`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/Weightless.java)): in the space dimension and out of breathable air (outside every hull, in a room that has lost its air, aboard a vessel whose systems are not set up) nothing has gravity, and in a vessel's air or a docking arm's its gravity holds. It is the same air that decides when a suit flies, so what a floating player drops floats beside them. **What a player drops on dying out there stays where they died** (owner, December 10): their drops drift no farther than a block or two and never despawn, so a player who dies on a spacewalk can fly back out and pick everything up. It covers players, mobs, dropped items, arrows, falling blocks and experience orbs: each is switched to no gravity, marked so only that is undone back in air, and its fall is forgotten. Suited and creative players fly instead and keep their footing where they land; an unsuited player drifts like anything else. Something new in space is weightless from its first step, so a dropped item does not sink a block before it floats. Planets keep their gravity, air or not. Things keep vanilla's air drag, so a thrown item slows to a stop rather than drifting away for ever. Our suited crews still steer after a player through vacuum ([`VacuumPursuit`](../../src/main/java/com/nullandkale/nullspace/content/entity/VacuumPursuit.java)); their gravity is this rule's.

## 4. Doors and engineering commands

The Ship Controller manages the ship's framed doors and trapdoor hatches (a door is one device identified by its lower half). It supports individual doors, named groups, **Close all doors** and **Open all doors**. These are server commands with a result for each door, not a client loop. Doors are queued one per tick under the delivered door budget, and a command completes only after the real world state is read back.

Results are `CLOSED`, `ALREADY CLOSED`, `NO POWER`, `REDSTONE OVERRIDE`, `MISSING/INVALID` or `CANCELLED`, with counts and failed locations for a batch. The game never reports the ship sealed because commands were sent. A door held open by redstone reports an override, and the game does not fight the signal. Close-all is a one-shot and not an interlock: it may close doors around crew, and open-all can expose an occupied room. Power loss, transfer, or losing the controller or session cancels unfinished work visibly, and it never resumes by itself. Compartment connectivity is recomputed after real door changes, including manual and redstone ones. Group membership belongs to stable door ids, so a replaced door does not inherit its predecessor's groups.

**The Ship Systems page.** Since 0.10.1 the helm's systems page is built from what a player asks (the playtest of December 6 called the old one "programmer art"; [`ShipSystemsTerminal`](../../src/main/java/com/nullandkale/nullspace/ui/apps/ShipSystemsTerminal.java), rows from [`SystemsView`](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/SystemsView.java)):

| Tab | Player story | What it shows |
| --- | --- | --- |
| Problems | "What is wrong with my ship?" | Each problem in words, with Locate to mark it in the world: supply off, no fuel, a leaking room (Locate marks the leaks), a room under half its air, a kind short of power, a machine off or at level 0, blocked engine exhaust, a Drone Bay with no way out to space |
| How long can I last | "How long until I run out?" | The time the fuel lasts at this draw, what the generators give against what the machines draw, and each room's air and leaks |
| Machines and power | "What is using my power, and can I turn it down?" | Machines by kind with each kind's total draw; each machine's draw, state (working, idle, short, off), level with - and +, and Turn on/off |

Below the tabs: "Seal up: close all doors" and "Open all doors", then Back to helm and Refresh. It opens on Problems while there are any, else on How long can I last. A ship whose systems are not set up shows only why, and Set up systems once the check passes. The page has no command line.

Computers and scripts keep the typed commands ([NullOS](../development/nullos.md)), through the same command boundary:

```text
level <8-char-id> <0-8>  supply on|off        devices [page]
device <8-char-id> off   doors list           group lock add <door-id>
doors lock close         doors <door-id> open doors all close
rooms [page]             room here            air audit
```

`level` sets one machine's own level, as its screen does; doors have no level. The read commands (`rooms`, `room here`, `air audit`, `devices`, `doors list`, `groups`, `help`) never change anything or spend energy.

Every command carries a session and revision and a typed action. The server checks the player, ship membership, device, dimension, range, transfer state and power, and rejects stale configuration edits. Two crew get the same authoritative result, and packet ordering cannot double-spend energy or run a door command twice. Equipment menus cannot issue controller or general engineering commands.

## 5. Persistence and transfer

Ship id, device ids and their levels, enabled states, stored energy and fuel, atmosphere and simulated pose are saved. Block-local resources stay in the block, ship-wide state in ship metadata, and neither is duplicated, so every system has exactly one authoritative copy through journal recovery. Systems pause under the travel lock, and a committed boarding or travel assigns a passenger to one ship and removes stale crew entries elsewhere in the same journaled update. Transfer and recovery can never generate power, refill air, replay a command or move resources between duplicate copies, and camera leases and queued commands are invalidated when a source moves. The save format is versioned.

## 6. One dimension, four coordinate spaces

All ships share the `nullspace:space` dimension, and each has a reserved region of ordinary axis-aligned blocks plus a separate simulated pose.

| Space | Controls |
| --- | --- |
| Storage coordinates | Real blocks, collision, entities, chunks, saves and transfer destinations |
| Ship-local coordinates | Equipment, rooms, crew offsets and stable references |
| Simulated coordinates | Where ships appear relative to one another, and how they move |
| Camera coordinates | One observer's position, orientation, projection and image |

**Chunks are never moved or rotated to make a ship turn.** The surroundings are drawn from the observer ship's simulated frame, so crew on different ships see different arrangements of the same physical dimension. Storage slots are 4,096 blocks apart at Y=96, with bounded reservations checked against occupied ships. A docked visitor's blocks stand beside its berth instead, and the vessels joined to the observer's are drawn from their real blocks too ([docking](space-encounters-and-docking.md#two-hulls-one-walk)). Unrelated sections and entities are filtered out of the main view. The reserved region covers the build and the permitted EVA envelope, so tether and building limits still follow physical ownership, and drawing a ship nearby does not make its blocks nearby: it has no local collision or hit targets at its apparent position.

Celestial bodies share simulated coordinates with ships. A planet can have a pose and a visible extent without occupying blocks, and its optional link to a landing world is separate from how it looks in space. Looking through a window never loads planetary terrain.

## 7. Viewports: seeing another place

A viewport renders a bounded scene from an independently specified camera pose, without a player entity and without disturbing the player's own view. The sources are a region of the same dimension, an isolated ship, a space object, or a composed scene.

```text
Request:  source id + revision + bounds, scene context (frame, time, allowed contributors),
          camera pose, projection, output size, refresh and priority
Frame:    GPU color + coverage, GPU depth + exact projection convention,
          source revision + capture pose + time, state (ready / loading / stale / denied / no power)
```

Both the camera pose and the *source extent* are explicit: a camera far outside a ship must load a region around the subject, not around itself. The output is a GPU texture. A screenshot is a deliberate, asynchronous readback, and live frames never go through the CPU.

### Getting distant data

The player's own chunk cache only holds a region around the player and cannot be used for a remote feed. A viewport acquires a **server-authorized lease** on a bounded remote-scene cache keyed by source and section, separate from the normal chunk cache, and consumers that match share one subscription. For a physical camera the server validates the real block, its power and the viewer's session. A client-supplied coordinate never authorizes streaming, and an operator-only `/nullspace viewport <x> <y> <z>` exists for development.

- Server snapshots hold block states and light, with no inventories. Data is palette and nibble encoded, and every frame is self-contained. Server source caches and client decoded-volume caches hold 64 entries.
- A late packet from an old revision, lease, transfer or world cannot update a viewport that reused its slot, and missing sections show loading and never an empty scene.
- Source chunks are loaded with expiring non-ticking tickets and never change the player's chunk center or request gameplay simulation. A camera does not create a fake player, move a real one or restart paused machinery.
- Leases, data and GPU resources are released on closure, loss of access or power, dimension change, disconnect, reload, or source removal.
- Each delivered camera unit services one enabled camera in stable order, and unfunded channels report no power.

Feeds refresh each second (20 ticks) with at most four subjects. A fullscreen feed is 640 × 360 and up to two nearby placed monitors render at 320 × 180. Monitors inside a captured scene stay ordinary block surfaces so two cameras facing each other's screens cannot recurse. Cameras also render players (up to 32 per source) through an independent native submission, using skins and worn gear, without creating fake entities. Non-player animated entities and special block-entity visuals (sign text, chest models) are not yet captured.

### Other ships and bodies

A ship is drawn from its cached geometry at its simulated position and orientation. With storage origin `O`, simulated position `P` and orientation `Q`, an observer camera at `C_A` aboard A with local orientation `R_A` has virtual position `V = P_A + Q_A·(C_A − O_A)` and orientation `R = Q_A·R_A`, and the camera for target B is `C_B = O_B + Q_B⁻¹·(V − P_B)` with orientation `Q_B⁻¹·R`. The blocks stay axis-aligned in storage and the simulated orientation gives them their apparent rotation. Depth must be converted between projections before it is compared, since near and far planes differ, and glass must never become an opaque rectangle. Calculations are camera-relative, subtracting the observer before GPU conversion.

Stars, planets, moons and the sun are separate scene objects with stable ids, poses, extents and revisions, owned by the server. They keep finite-body perspective, angular size, parallax and occlusion: a moon can cross a planet and a ship can pass behind one, and only the far star field is a direction-based approximation. Surfaces share a light direction and scene time, so phases agree between observers and monitors. A body has no block collision. Finite bodies have server collision proxies so a weapon cannot shoot through a visible planet.

## 8. Combat and hull damage

Blocks are the damage model: an impact destroys real hull or equipment, and the resulting geometry drives air and system membership. There is no single ship health bar, because that would hide breaches, broken doors, destroyed machines and isolated rooms. Local TNT and creeper blasts damage a ship like any structure, and a breach to vacuum drains the connected room over time. Equipment and compartments are reconciled after the blast's block changes.

The cannon is a powered ray resolved on the server, with a 40-tick cooldown. A hit is resolved in simulated coordinates with a broad phase over ship poses, then transformed into the target's local frame and tested against the real collision shapes. A hit at `H` maps to storage position `O_B + Q_B⁻¹·(H − P_B)`, and damage is applied through the normal block and entity path with attribution. An area blast fans out once to each simulated-nearby ship and is never forwarded recursively, and its block damage is confined to that ship's bounds. Each shot is limited to 128 geometry queries, and the arrival queue to 128 impacts. A full queue rejects fire before it happens, and an excessive blast fan-out reports rejection and never crashes the server. An impact on a ship under transfer quarantine is held against the ship's stable id and applied afterward, so it cannot damage whichever ship later uses that slot.

Open: accepted impacts are not yet crash-atomic across a process halt (do not claim exactly-once), burst overload needs dedicated coverage, and native bows and projectiles are not cross-frame weapons.

## 9. Rendering constraints

The secondary renderer uses Blaze3D render targets and the 26.3 pipeline, separating extraction from drawing. Minecraft's `GameRenderer` owns the main camera and state, so calling its render method again with a moved camera is not an isolated renderer. Each active view therefore has its own extraction state, culling, render target, projection and resource lifetime. Work is scheduled inside a GPU time and memory budget and refreshes only for visible or requested consumers. Rendering the whole dimension once per monitor is not acceptable, and neither is one offscreen render per star or body.

## 10. Status

| Area | State |
| --- | --- |
| Identity, shared bus, allocation, manual restart, door commands | Built and tested |
| Finite air, tether consumption, pumps, vacuum leaks | Built |
| Remote cameras, monitors, leases, ships and bodies in space | Built, with the capture gaps above |
| Cannon, mapped explosions, hull damage | Built, with the crash-atomicity gap above |
| Native transparency interleaving through several remote layers, adaptive detail | Needs acceptance coverage |
| Orbital movement, clouds on bodies, rings, terrain mapping | Not built (bodies have fixed poses) |
| Wiring, heat, reactors, powered gravity, portable oxygen tanks, hull collisions, stations spanning several simulation sections, cross-dimension terrain cameras | Separate designs |

Framed trapdoor hatches take part in pressure, discovery, groups and the open-all and close-all operations (see [pads and hatches](pad-previews-and-hatches.md)).

## Where this is tested

JUnit tests cover the power bus, allocation, room air transitions, frame transforms, projection and depth math, revision handling and protocol bounds. Server GameTests cover real devices, door operations, membership, leases and transfer persistence. Graphical tests cover offscreen content, monitor recursion, preservation of the player's own camera, alpha and depth composition, and image export. The development fixtures (`/nullspace lab systems`, `/nullspace lab plot 24`) provide two powered ships a fixed distance apart whose cannons face each other, and the physical crash and restart matrix runs against persisted system state ([local verification](../development/local-verification.md), [test gallery](../development/test-gallery.md)).
