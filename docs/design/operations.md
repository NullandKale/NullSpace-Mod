# Operations: work that takes more than one tick

Anything the game does over more than one tick is an **operation**: a station or hab build, a docking maneuver, a launch or landing, a boarding, a pad inspection, a signal site, a course. An operation says when it is done. Whatever depends on it runs at that moment: the next step of a test, a screen, another operation. Nothing waits a fixed number of ticks for work to finish.

Why: before this, long work kept its progress in saved records, and everything interested looked at those records each tick or waited a guessed number of ticks. That had two costs:

- **Tests.** The guessed numbers held on an idle machine and failed under load.
- **The game.** Its polling coupled unrelated players. One waiting station build held the only building turn, and every other build on the server stood still.

Everything that runs each tick but never finishes is a continuous [server system](lifecycle.md) instead. The operations scheduler is one of those systems.

## The parts

- **[`Operation`](../../src/main/java/com/nullandkale/nullspace/core/operations/Operation.java)**: one piece of work. It has:
  - its kind;
  - its subject: the id of the ship, station, pad, site or player it is about;
  - its state: waiting, running, done or failed;
  - a note saying what it waits for, what it is doing, or why it failed;
  - the named phases it has passed, such as `CLAMPED` for a dock or `COMMITTED` for a transfer.

  Listeners run when it reaches a phase or finishes. Two things keep it from being stepped at all, so nothing waiting looks at the world each tick:
  - **it awaits work it started** (`await`): a dock waits for the move that joins its hull and for the save that keeps the arm it built. It is stepped again once that work has finished, done or failed, and its next step reads how it ended from the records;
  - **it sleeps until an event** (`sleep`, `wake`): an area load sleeps until the level reports that it has taken up loaded entities ([`EntityLoadsMixin`](../../src/main/java/com/nullandkale/nullspace/core/mixin/EntityLoadsMixin.java)).
- **[`OperationKind`](../../src/main/java/com/nullandkale/nullspace/core/operations/OperationKind.java)**: one kind of work. It defines:
  - the step function, which returns progressed, waiting or finished;
  - the tick phase the kind runs in;
  - its budget: how many of its operations may make progress in one tick;
  - `restore`, which rebuilds the kind's unfinished operations from the saved records when a server starts. The records stay the truth; operations themselves are never saved.

  [`RecordKind`](../../src/main/java/com/nullandkale/nullspace/core/operations/RecordKind.java) is the shape for work kept in a ship's record (a course, a journey, a planet approach). It needs three things: when the record holds the work, one step of it, and how the record says it ended.
- **[`Operations`](../../src/main/java/com/nullandkale/nullspace/core/operations/Operations.java)**: the one scheduler, one server system per tick phase that has kinds. It steps each kind's operations in order, higher priority first.
  - An operation that is only waiting uses no turn, so one stalled piece of work never holds up the others.
  - `start` is idempotent: starting the same kind on the same subject returns the unfinished operation.
  - `current` finds an operation; `whenFinished` and `whenPhase` attach what runs next.
  - An operation whose step throws fails with the error.
  - **What a step needs, it waits for.** Code deep inside a step that finds an area not loaded says so with `Operations.needs(load)` ([`HullEntities.ready`](../../src/main/java/com/nullandkale/nullspace/gameplay/ship/structure/HullEntities.java) does), and the operation being stepped awaits that load. A transfer, a recall, a recovery or a delivery no longer asks every tick whether its area has loaded.
- **[`Requests`](../../src/main/java/com/nullandkale/nullspace/core/operations/Requests.java)**: a player's request that needs work still in progress waits for it. `Requests.whenReady` runs the request; if it throws [`NotReady`](../../src/main/java/com/nullandkale/nullspace/core/operations/NotReady.java) after saying what it needs, the player is told what it waits for and the request runs again the moment that work is done. A pad inspected before its area has loaded is inspected then, and a ship called to a loading delivery area is delivered then.
- **`/nullspace operations`** lists what is running and what each operation waits for.

## The kinds

| Kind | Where | Subject | Phases | Ends |
| --- | --- | --- | --- | --- |
| `station-build` | [`StationBuilds`](../../src/main/java/com/nullandkale/nullspace/gameplay/station/StationBuilds.java) | station id | | built |
| `station-plan` | [`StationPlans`](../../src/main/java/com/nullandkale/nullspace/gameplay/station/StationPlans.java) | station id | | planned, the station's area grown to fit; a failure clears the design and says why |
| `build-batch` | [`BuildJournal`](../../src/main/java/com/nullandkale/nullspace/gameplay/travel/BuildJournal.java) | journal file | | saved by the shared world save |
| `docking`, `undocking` | [`DockingManeuver`](../../src/main/java/com/nullandkale/nullspace/gameplay/docking/DockingManeuver.java) | ship id | `CLAMPED` | berth set up: clamped, the hull joined (a `transfer` it awaits), the arm built and saved (a `build-batch` it awaits); departed |
| `boarding` | [`Boarding`](../../src/main/java/com/nullandkale/nullspace/gameplay/docking/Boarding.java) | boarding token | `COMMITTED` | boarded; asked for while either vessel is still docking, it awaits that docking first |
| `transfer` | [`TravelService`](../../src/main/java/com/nullandkale/nullspace/gameplay/travel/TravelService.java) | ship id | `COMMITTED` | the crew arrived |
| `jump` | [`NavigationService`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/NavigationService.java) | ship id | `COMMITTED` | the region changed |
| `journey` | [`JourneyService`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/JourneyService.java) | ship id | | arrived |
| `course` | [`CourseService`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/CourseService.java) | ship id | | arrived; paused or stopped fails |
| `planet-approach` | [`PlanetApproach`](../../src/main/java/com/nullandkale/nullspace/gameplay/navigation/PlanetApproach.java) | ship id | | handed to the landing transfer |
| `pad-inspection` | [`PadStatus`](../../src/main/java/com/nullandkale/nullspace/gameplay/pads/PadStatus.java) | pad id | | the pad's state |
| `signal-site` | [`EncounterSites`](../../src/main/java/com/nullandkale/nullspace/worldgen/encounters/EncounterSites.java) | site address | | placed and built |
| `population` | [`SpacePopulation`](../../src/main/java/com/nullandkale/nullspace/worldgen/encounters/SpacePopulation.java) | region address | | every place built |
| `hab-build` | [`NaturalHabs`](../../src/main/java/com/nullandkale/nullspace/gameplay/habs/NaturalHabs.java) | hab key | | built |
| `hab-gallery` | [`HabGallery`](../../src/main/java/com/nullandkale/nullspace/gameplay/shipyard/HabGallery.java) | "gallery" | | every hab stands |
| `recall` | [`ShipStorage`](../../src/main/java/com/nullandkale/nullspace/gameplay/ownership/ShipStorage.java) | ship id | | at the pad or in storage |
| `delivery-recovery` | [`ShipYardService`](../../src/main/java/com/nullandkale/nullspace/gameplay/shipyard/ShipYardService.java) | "orders" | | no old order left |
| `recovery` | [`TransferRecovery`](../../src/main/java/com/nullandkale/nullspace/gameplay/travel/TransferRecovery.java) | journal id | | recovered; set aside fails. It awaits the loads of its areas, with no limit in ticks |
| `rescue` | [`PlayerRescue`](../../src/main/java/com/nullandkale/nullspace/gameplay/crew/PlayerRescue.java) | player id | | at Terra Harbor |
| `area-load` | [`HullEntities`](../../src/main/java/com/nullandkale/nullspace/gameplay/ship/structure/HullEntities.java) | level and bounds | | chunks and entities loaded. It holds its chunks with a ticket that does not expire, shared with other loads, and sleeps until the level takes up loaded entities |

Work that holds a vessel's or an area's chunks only while it works (a dock, a station's build, a ship being moved or delivered) renews a short hold each tick it works, [`ChunkHolds`](../../src/main/java/com/nullandkale/nullspace/core/ChunkHolds.java): a ticket that makes the chunks whole with a ring of two round them and lapses 300 ticks after it was last renewed. It is the mod's own ticket, not vanilla's portal ticket, which counts down only on ticks when its chunk has no generation or save waiting: on a busy server that is hardly ever, and portal tickets kept tens of thousands of chunks loaded for minutes. The hold is not saved with the world; what works on the chunks after a restart holds them again.

Each record-backed kind has a `begin` that starts its operation from the record, and returns the running one or none. Where a record can be written by more than one path, the owning system's tick calls `begin` for each record that holds the work, so no writer can bypass the operation: docks, signal sites, population, habs.

## The rules

1. Work that spans ticks is an operation. Everything else that runs each tick is a continuous server system (sounds, gravity, life support, scenes, combat, ship systems, the berth checks of a clamped dock).
2. A test waits for an operation or a load, never for a number of ticks (see [test hygiene](../development/test-hygiene.md)):
   - `TestWaits.on`, `onDone` and `onPhase` wait for an operation, and `after` waits for several in turn;
   - `TestWaits.loaded` waits for a load;
   - a graphical test uses `ClientWaits.operation`, `ClientWaits.waitFor` and `ClientWaits.rendered`.

   The only fixed waits left are about time itself, written `TestWaits.afterTicks` or `ClientWaits.forTime` with the reason. [`GameTestHygieneTest`](../../src/test/java/com/nullandkale/nullspace/testing/GameTestHygieneTest.java) fails on any other.
3. A test that never sees its operation finish fails at its tick limit, and the failure names the operation's state and note ("waiting: the area's creatures and items loading"), so it says what never happened.
4. **No request depends on when it is made.** A player's action is never refused for coming too soon, and never told to "try again shortly". There are no rate limits: the two- and ten-tick limits on pad computers, ship controllers, terminals, ship control and machine screens were removed. Each had stopped only a test's back-to-back clicks; a human double click is slower than the shortest of them, and the longest repeated checks the game already makes from state (a launching ship is transfer-locked, weapons recharge). A repeated request is decided by state. A request that needs work in progress waits for it (see `Requests` above): boarding while a dock is still being made fast, a visit to a signal that is still resolving (the ship goes as soon as it has), a delivery or pad inspection whose area is loading, a launch whose passengers are loading (the transfer waits for them).
5. **Jitter mode shakes out timing.** Started with `-Dnullspace.jitter=<chance>` ([`Jitter`](../../src/main/java/com/nullandkale/nullspace/core/Jitter.java); `Run-FocusedTests.ps1 -Jitter 0.3`), the scheduler holds operations back a tick at random, worker results reach the server thread a few ticks late, and players' terminal and controller requests arrive late in the order they were sent. Code that depends on work finishing within a number of ticks fails in a focused run, not only under the load of the full sweep.
