# Server lifecycle: systems

Everything the mod keeps or runs for one server is a **server system**. A system has a name and one state object per server. The state is made when the server starts and dropped when it stops. A system may tick in one phase, and it gets told when the server has started, is stopping and has stopped. Work that finishes is not a system; it is an [operation](operations.md), and the operations scheduler is itself a system.

Why: before this, each service hooked Fabric's start, tick and stop events on its own and kept its state under a private key. The result:

- Nothing listed what ran.
- The start and stop order was whatever order the initializers ran in.
- Five services ticked outside the phases altogether.
- Clearing state at stop was a hand-written line each service could forget.

## The parts

- **[`ServerSystem`](../../src/main/java/com/nullandkale/nullspace/core/systems/ServerSystem.java)**: one system. It has:
  - `create` to make its state from the saved records;
  - `started` once every system has its state;
  - `tick` in its phase;
  - `stopping` before the worlds save, to flush to the records and release what it holds;
  - `stopped` after they saved;
  - `describe`, one line for the systems command.

  A system that only keeps state (a cache, a lease table) has no phase. Small services use the attachments instead of a subclass: `ticking(phase, body)`, `onStarted`, `onStopping` and `onStopped`. A system with no state and only a tick is made with `ServerSystem.ticking(name, phase, body)`.
- **[`ServerSystems`](../../src/main/java/com/nullandkale/nullspace/core/systems/ServerSystems.java)**: the one owner of the server's life, and the only code that listens to Fabric's lifecycle and tick events. It:
  - makes every system's state when the server starts, in registration order, then calls `started`;
  - ticks systems phase by phase, in registration order within a phase;
  - stops them in reverse order, then drops the server's context;
  - tracks where each server is in its life (`STARTING`, `RUNNING`, `STOPPING`, `STOPPED`), and can pause a system on one server;
  - keeps each system's mean time per tick.

  The [`WorldStore`](../../src/main/java/com/nullandkale/nullspace/core/save/WorldStore.java) registers first, so it opens before every other system and closes after them.
- **[`SystemsCommand`](../../src/main/java/com/nullandkale/nullspace/core/systems/SystemsCommand.java)**: `/nullspace systems` lists the systems with their phase, whether they are paused, and their time per tick. `/nullspace systems pause <name>` and `resume <name>` stop and start one. `/nullspace operations` lists the work in progress and what each piece waits for.

## Worker threads

Work too slow for the server thread runs on the workers of the system it belongs to. Examples are re-flooding a large ship's air, sampling a planet's ground, planning a hab or an orbital station, and writing a hab's block list. Before this, each piece of work had a static thread pool of its own, or used the JVM's common pool. Those threads outlived the server that started them. Their results landed in static maps shared by every world, so a world opened after another could get the first world's answers.

- A system declares its workers with `workers(threads, priority, shutdown)`. `ServerSystems` makes the pool when that server starts and names its threads `nullspace-<system>-<n>`. It shuts the pool down in that system's `stopping`, in the same reverse order as everything else.
- `async(server, work)` runs work on the system's pool and returns its future. `onServer(server, future, then)` brings the result back to the server thread, and drops it if that server has stopped meanwhile. A failure is logged under the system's name. A long task looks at `cancelled(server)` to stop early.
- The shutdown policy is part of the declaration:
  - **finish** drains the queued work before the worlds save, for writes that must reach the disk;
  - **cancel** interrupts and drops the work, for computations rebuilt from the records at the next start.
- `/nullspace systems` shows each pool's threads and its queued, running, finished and failed work.
- The pools today:
  - `ship-systems`: one thread that re-floods a large ship's air;
  - `ground-maps`: one thread that samples planet ground;
  - `natural-habs` and `hab-gallery`: plan and build habs;
  - `population-plans`: plans orbital stations;
  - `hab-vessels`: one finishing thread that writes hab block lists.

  All but `hab-vessels` cancel.
- In [jitter mode](operations.md#the-rules) `onServer` hands a result to the server thread a few ticks late, as a busy worker would ([`Jitter`](../../src/main/java/com/nullandkale/nullspace/core/Jitter.java), itself a system that holds the late work and runs it when it is due).
- The framework has its own unit tests ([`FrameworkTest`](../../src/test/java/com/nullandkale/nullspace/core/systems/FrameworkTest.java)), which drive a server's life step by step on a stand-in server: start and stop order, ticks by phase, pausing, operations that await, sleep and say what they need, turns, and how each kind of pool stops. A mistake in the framework shows there in seconds, not in a game test run.

## The rules

1. A ticking system registers in the mod's initializer, before any server starts; `ServerSystems` refuses one that registers later. A state-only system may register when its class first loads.
2. Outside [`core/systems`](../../src/main/java/com/nullandkale/nullspace/core/systems/), nothing listens to `ServerLifecycleEvents` start or stop, nothing listens to `ServerTickEvents`, and nothing keeps state with `ServerContext` directly. [`LifecycleRuleTest`](../../src/test/java/com/nullandkale/nullspace/core/systems/LifecycleRuleTest.java) fails on any of them.
3. Outside `core/systems`, nothing makes a thread or a pool, or runs work on the common pool (`Executors`, `new Thread`, `ForkJoinPool`, `CompletableFuture.supplyAsync` and `runAsync`): work off the server thread runs on its system's workers. The same rule test fails on it.
4. A system's state never outlives its server: it is dropped after `stopped`, so a second world opened in the same game starts clean.
5. A failure while one system stops is logged, and the others still stop. A failure while ticking still stops the server, as before: a broken system is not hidden.
6. A system declares how often it runs. Nothing counts ticks by hand:
   - `every(ticks[, offset])` sets how often its tick runs;
   - `alsoEvery(ticks, body)` adds a part of its work that runs less often;
   - `due(server, ticks)` is for work done for each of its subjects less often than every tick (a player's air shown once a second).

   The systems command shows each cadence. The rule test fails on `getTickCount() % N` or `getGameTime() % N` outside the systems and the operations, where 28 systems used to keep their own.
7. A vessel's place in the scene is written only by [`ShipRepository.setPose`](../../src/main/java/com/nullandkale/nullspace/core/save/ShipRepository.java) and `setPosition`. Seven places wrote the fields one by one; the rule test fails on any other writer.
