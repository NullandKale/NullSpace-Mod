# Local verification

All harnesses use development/test dependencies. None opens `run/saves/NullSpace-Dev` or `run-lab/saves/NullSpace-Lab`. The multiplayer and physical-crash scripts are not dependencies of build/check or CI; [`release-check.ps1`](../../scripts/test/release-check.ps1) runs all of them.

The full check is [`parallel-test.ps1`](../../scripts/test/parallel-test.ps1), described below. There is no sequential runner: one that stops at the first failed stage hides every later failure and invites one-fix-one-run loops. The multiplayer, physical-crash, build-crash and planet-restart scripts are separate and opt-in ([`multiplayer-test.ps1`](../../scripts/test/multiplayer-test.ps1), [`crash-test.ps1`](../../scripts/test/crash-test.ps1), [`shipyard-crash-test.ps1`](../../scripts/test/shipyard-crash-test.ps1), [`planet-restart-test.ps1`](../../scripts/test/planet-restart-test.ps1)); [`release-check.ps1`](../../scripts/test/release-check.ps1) runs them together with the parallel check (below), and each can still be run on its own. Collect every result before fixing.

The native tests run about ninety at a time in one world, so a few patterns make a test pass alone and fail now and then in the full run; [test hygiene](test-hygiene.md) lists them, and a unit test fails the build on each.

## The release check

`\scripts\test\release-check.ps1` is the whole local check a release needs, in one run: `parallel-test.ps1 -Graphics` plus the multiplayer, crash, build-crash and planet-restart scripts. It compiles once, then runs the optional scripts in two lanes beside the parallel workers (multiplayer, planet restart, then build-crash; and crash on its own), so a release no longer waits for them one after another. Every part finishes before anything is reported. The receipt, `build/release-check/<run>/result.json`, names the source fingerprint and commit it certified and each part's seconds, and [`Publish-Release.ps1`](../../scripts/release/Publish-Release.ps1) refuses to tag sources that differ from it. `-Sequential` runs the optional scripts after the parallel check instead of beside it (less contention, longer); `-CrashWorkers` sets how many JVM pairs each crash script runs at once. An optional part starts only with `-StartFreeGB` (8 GB) of memory free while the parallel check runs, and regardless once it has finished: starting the build-crash JVMs with 5 GB free took the machine to 0.5 GB, it paged, and a graphical test's server fell three minutes behind.

The two crash scripts run each stage as its own prepare/verify JVM pair in its own world. They take `-Workers N` to run slices of the stages side by side (`-SkipBuild` reuses the launch files an earlier step exported); that is most of the old serial time, which was 52 sequential JVM launches.

**Every stage runs, and every failure is reported together.** Only a build that does not compile stops `parallel-test.ps1`, since there is then nothing to test. The unit tests, the content-asset check and the formatter check (`spotlessCheck`, which the release CI's build job also runs) are run next with `--continue`, so a failure in one does not hide the others. The server and graphical workers then all run, and each one is checked on its own after they finish. The result lists the problems together in `problems` in `result.json` and in the final error, with the failing unit tests and the failing game tests and their messages; `checks.log` in the run folder holds the Gradle output of the checks. `release-check.ps1` likewise waits for every part before it reports.

**The local check runs what the release CI runs.** The checks stage is CI's build job command, `gradlew build verifyContentAssets -x runGameTest`. The game tests run through the same queue code locally and in CI ([`TestQueue`](../../src/gametest/java/com/nullandkale/nullspace/testing/TestQueue.java)): all of a worker's tests share one long-lived world and run side by side, with no batches. CI's four native jobs (`-PgametestShard=N/4`, split in [`build.gradle`](../../build.gradle)) each drain a quarter of the server classes; locally every worker pulls from the whole bag. Which tests share a world therefore differs from run to run and from CI, and that is intended: a test must pass in any grouping and any order, and one that does not is a bad test or a game bug ([test hygiene](test-hygiene.md)). The graphical, multiplayer and crash lanes are extra: CI has no GPU. `release-check.ps1` also samples the machine every five seconds (`cpu.csv` in its run folder) and prints the average and peak CPU and the least free memory at the end. Beside it, `memory.csv` has each test JVM's private bytes and working set, named by its work folder, and every other process together; `processes-at-start.txt` lists what held the memory before the run. Every test JVM writes a GC log in its work folder ([`Get-GcLogArgument`](../../scripts/lib/LocalVerification.psm1)), and [`Get-MemoryReport.ps1`](../../scripts/test/Get-MemoryReport.ps1) turns both into `memory-report.txt` at the end: each process at its largest, who held what when free memory was least, and each JVM's live heap (from its full or mixed collections), kept heap and full-collection stalls. To see what holds a server's heap, start [`Watch-HeapHistograms.ps1`](../../scripts/test/Watch-HeapHistograms.ps1) beside the run: it takes a class histogram of each server whenever its heap reaches a new high (each costs that server a full collection, a second or two) and names the classes that were running, and the report lists each server's largest.

**The workers pull from a bag.** `parallel-test.ps1` writes every server class and every graphical class into a bag of its kind (`queue/server/order.txt` and `queue/client/order.txt` in the run folder, longest first by the timings of recent passing runs) and starts three server JVMs and three clients by default. Each registers every class and takes the next class nobody has taken (an atomic file in `queue/<kind>/claims`) whenever it has room: a server worker admits another whole class while fewer than 12 tests are running; that class can take the running count above 12 ([`QueuedServerTests`](../../src/gametest/java/com/nullandkale/nullspace/testing/QueuedServerTests.java), `-Dnullspace.test.inFlight`), a client runs one class after another ([`QueuedClientTests`](../../src/gametest/java/com/nullandkale/nullspace/testing/QueuedClientTests.java)). A finished class is marked passed or failed in `queue/<kind>/done`. A failed graphical class is recorded and its client goes on to the next class; a client that a failure left unable to start the next test exits, and so does any JVM that crashes. Its worker then gets a new JVM (folder `<worker>-r1` and so on, five at most) while the bag still has classes nobody took. The result names every failed class, every class that was running when its JVM ended, every class that never ran, and every failed or missing server test case from Fabric's XML reports.

**A frozen client is restarted.** Clients that load together under load can freeze in the client test framework's start-up handshake (its test thread never runs; the render thread waits on it), and waiting does not end that. A client that has run more than five minutes without taking a class and whose log has been quiet for three is killed and started again. The server workers get 6 GB of heap, the clients and the multiplayer and crash lanes 4 GB. Each large hab of the gallery kept its air in memory (about a hundred megabytes for the largest), and every record journal and save copied the whole ship store. A hab with nobody near and its chunks unloaded now lets go of its air ([ShipSystems](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/ShipSystems.java)), and a journal copies only what an edit changes ([StoreRecords.before](../../src/main/java/com/nullandkale/nullspace/core/save/StoreRecords.java)). That took the gallery's server from 4.6 to 3.1 GB of live data, but the other servers still held up to 3.9 GB, and at 4 GB they stalled in 37 and 68 full collections (December 6). Their heaps were mostly chunks: 140,000 to 170,000 partly generated ones round 8,000 whole ones. Each server logs what keeps its chunks loaded when a class ends (`NULLSPACE_CHUNKS`, [ChunkCensus](../../src/gametest/java/com/nullandkale/nullspace/testing/ChunkCensus.java)): per level, its chunks, its whole ones, its players, each kind of ticket, and which vessels the holds stand on. It showed three causes. The vanilla test runner forces a test's structure chunks and lets them go only at the end of a batch, and our queue has no batches, so they piled up to 400 forced tickets; [QueuedServerTests](../../src/gametest/java/com/nullandkale/nullspace/testing/QueuedServerTests.java) now unforces a finished test's chunks that no running test still stands on ([TestWaits.releaseStructure](../../src/gametest/java/com/nullandkale/nullspace/testing/TestWaits.java)). Docked pairs held their chunks with nobody near; a berth with nobody near is now left alone. And vanilla's portal ticket, which held vessels' chunks, hardly counts down on a busy server; a hold of the mod's own replaced it ([ChunkHolds](../../src/main/java/com/nullandkale/nullspace/core/ChunkHolds.java)). The servers now peak at 2.0 to 2.7 GB of live data. What is left is the holds themselves: a loaded test server runs at about one tick a second, so a hold's 300 ticks are five minutes, and the chunks of every test of the last few minutes stay loaded together. The hab gallery's build forces about 9,000 chunks while it runs. A full check on this 39 GB machine once left 0.7 GB free.

For the ordinary unit/server/assets suites and graphical coverage, run `.\scripts\test\parallel-test.ps1 -Graphics`. It compiles and packages once, then launches three server workers alongside three graphical workers by default. `-GraphicsWorkers` and `-ServerWorkers` each take one through eight. Each JVM has its own world root, working directory, resource copy and logs under `build/parallel-verification/<run>/`.

`-Profile` records the first server worker with Java Flight Recorder (`server-1/server.jfr` in the run folder; the recording is written when the server exits). [`scripts/perf/server_profile.py`](../../scripts/perf/server_profile.py) reads it: `python scripts/perf/server_profile.py --jfr build/parallel-verification/<run>/server-1/server.jfr --jfr-tool <jdk>/bin/jfr.exe` lists the server thread's time per test class (each sample goes to the innermost test class on its stack), the methods that take it with and without their callees, the mod's own classes, and every thread's share. The server thread runs ticks back to back, so its time is what sets a server worker's length.

On Windows, graphical worker windows automatically tile into a grid on the monitor active when the command starts, using its working area so the taskbar stays clear. Six workers normally use 3 columns and 2 rows; eight use a layout chosen for the monitor's aspect ratio. Each window is labeled `NullSpace tests | graphics-N` and placed as soon as SDL creates it. Only that invocation's graphical worker PIDs are moved, without taking focus. Slots stay fixed when workers finish, and you can reposition a window manually afterward. Grid bounds and arrangement state are recorded in the run receipt.

Server workers are additional: the defaults mean six game JVMs. A server worker has a 6 GiB maximum Java heap and a graphical worker 4 GiB (30 GiB in all), and graphical workers share the GPU. Four of each (36 GiB of heap, plus what each JVM uses outside it) went past the development machine's 39 GB: Windows paged, free memory fell to half a gigabyte, and the servers took two to three seconds a tick. Two of each fit in memory but left each server world the leftovers of twice the classes (the tests share it): one server ran out of its 5 GiB heap and the other fell 24 minutes behind, so the parallel stage missed release-check's 45 minutes (December 2). Change the counts only with the memory and the per-world load in mind.

Test worlds are disposable by default. The parallel runner removes closed `world`/`saves` directories at startup and again after all owned workers exit, including failures and timeouts. Older failed runs are cleaned too. Logs, receipts, XML reports, screenshots, private resources and JAR snapshots remain. Cleanup records paths, byte counts and skipped active worlds in `result.json` and `world-cleanup.json`. `-MinimumFreeGiB 4` remains the default disk-space threshold after startup cleanup.

Use `-KeepWorlds` to preserve this parallel run for debugging; its receipt also excludes it from later automatic pruning. Alternatively, `-KeepSuccessfulWorldRuns 2 -KeepFailedWorldRuns 1` retains that many recent worlds of each outcome. Running receipts, live worker PIDs and locked sessions are skipped. Redirected paths are rejected. To clean ordinary completed parallel runs without launching tests, run [`.\scripts\test\Remove-TestWorlds.ps1 -Kind Parallel`](../../scripts/test/Remove-TestWorlds.ps1). Startup also runs it with `-Kind Local` for completed crash, multiplayer and focused graphical runs; this script requires a final receipt and checks Java argument-file paths before removing their worlds. Unidentified or unfinished historical runs are left alone.

On Windows, Gradle's `runGameTest` and `runClientGameTest` tasks have cleanup finalizers, including when the JVM fails. Native startup also prunes abandoned closed UUID sessions. Multiplayer and both physical crash runners clean worlds in `finally` after their processes exit; crash worlds remain intact between the prepare and recovery JVMs. Those runners accept `-KeepWorlds` for debugging. Their cleanup uses the shared [world cleanup helper](../../scripts/lib/TestWorldCleanup.psm1), which only accepts `world` and `saves` inside this workspace's `build` directory. Custom artifact locations outside `build` retain their worlds and print a warning. Player saves, backups and recovery files outside disposable test worlds are never cleanup targets. Non-Windows Gradle launches currently retain worlds.

The parallel runner records live case progress, per-case graphical timings, worker elapsed times and exit codes, unit XML, native XML, source fingerprints and a snapshot of the built JAR with its SHA-256. Graphical evidence is written atomically; readers allow atomic replacement while a worker runs. On Windows, a temporary access-denied rename retries for at most two seconds; persistent locks and other I/O errors still fail. The final receipt clears live progress fields after checking completion. Source/build inputs must remain unchanged. If a worker fails, only sibling test processes started by that invocation are stopped. Multiplayer and physical-crash coverage still use their dedicated runners.

`.\scripts\test\Test-LocalVerification.ps1` checks scheduling, inventory, fingerprint, disk and retention rules with disposable fixtures. `.\scripts\test\Test-ClientEvidence.ps1` compiles the actual Java evidence writer and tests publication with nothing holding the receipt, with a reader that shares delete holding it (the move goes through), and with a reader that does not (the move fails at once, naming the file). Prepare `build/local-server-launch.json` through a normal local runner first; the evidence checks use its existing compile classpath and the project JDK.

Run independent Gradle-based commands sequentially because Loom tasks share generated launch files. The parallel runner avoids that conflict by preparing launches first and giving each JVM a private launch configuration. Scripts prefer the project JDK 25 and Gradle cache. The graphical tests need a working desktop/GPU.

```powershell
.\scripts\build\build.ps1 --no-daemon --console=plain
.\scripts\build\Invoke-Gradle.ps1 runClientGameTest --no-daemon --console=plain
.\scripts\test\multiplayer-test.ps1
.\scripts\test\crash-test.ps1
.\scripts\test\shipyard-crash-test.ps1
# Optional single crash point:
.\scripts\test\crash-test.ps1 -Stages PREPARED
```

See the [December 3 case audit](../history/test-audit.md) for individual predicates, removals, merged fixtures, explicit review tools and verification limits. The former class-level blanket-keep CSV has been replaced with one row per declared case plus redirects/removal records.

## Unit and server tests

JUnit covers pad geometry and bounded discovery, grass/dirt mixtures, terminal cells/ANSI/scrollback, controller editing/actions, and generic stream input. Additional pure tests cover randomized energy conservation/brownouts, finite-air conservation through bulkheads and breaches (including compression above nominal pressure), and large-coordinate quaternion/ray transforms. Server GameTests cover hull geometry, framed doors, airlocks, breaches, suits/vacuum/tethers, generated-lab preservation, pad registration, transfer/edit/cargo/entity state, interrupted journals, and maximum ship dimensions.

The review adds stair elevation and headroom, shared sensor/cargo validation and leak tracing, all four pad states, no remote generation during listing, session ownership/range/replacement/dimension rejection, stable selection through rename and a home pad retained beyond the 128-entry catalog limit, preparation/arrival acknowledgment timeouts, and native underwater air loss carried into vacuum without a stale reserve refill. The three fresh-process crash/restart drivers use `manualOnly = true` and are excluded from ordinary native inventories. Their scripts select them explicitly; calling a driver without its mode fails instead of reporting a no-op pass.

## Two-client multiplayer

[`scripts/test/multiplayer-test.ps1`](../../scripts/test/multiplayer-test.ps1) exports Loom's client launch specification, then starts two independent graphical JVMs with separate game directories, identities, logs, and a fresh world under `build/local-multiplayer/<run>/`. It allocates a loopback port, sets offline authentication only on that loopback-only server, and disables query/RCON. Nothing listens on an external interface.

The pilot process hosts a real `DedicatedServer` through Fabric's test harness. The server runs on its own thread inside that JVM; this is two client processes, not three standalone processes. Both clients communicate through actual TCP networking, not integrated-server shortcuts or embedded mock connections.

The scenario checks:

- Both clients join and open independent authenticated ship terminals.
- A forged controller session is rejected; each client can inspect through the actual controller screen successfully.
- Both passengers launch and acknowledge destination readiness.
- A creeper retains its identity and health, and chest/dropped cargo travels.
- One client disconnects in space; the pilot lands while that passenger is offline.
- The second client reconnects aboard the returned ship with its own inventory.
- Both player inventories, chest cargo, dropped-item accounting, and authoritative mob identity survive.
- After reconnecting, both clients move to the powered sphere and open independent engineering sessions.
- One allocation edit succeeds; the other client's stale revision is rejected without changing the shared bus.
- A deliberately late engineering reading cannot replace the camera screen or reopen its closed terminal.
- Both clients view powered camera feeds, then an operator source 4,096 blocks away. Captured GPU pixels must contain source geometry, while the source stays outside the normal native client chunk cache. A primed TNT fuse and furnace inventory must remain frozen in those camera-only chunks. Scene tickets load FULL chunks without enabling block/entity ticking.
- Native player registration/tracking remains consistent after deferred arrival correction, movement, and disconnect. Both clients disconnect cleanly and finish their assertions.
- Both clients race delivery through the actual shipyard screen; exactly one wins. The pilot remains connected for 40 ticks after completion so the peer's disconnect also exercises live terminal refresh and cleanup.

The script has a six-minute default deadline and terminates only the child processes it created. Run directories, screenshots, and logs remain available. It requires both client exit codes to be zero and a completed scenario marker. It is never invoked by the GitHub Actions workflow.

## Real crash/restart

[`scripts/test/crash-test.ps1`](../../scripts/test/crash-test.ps1) creates a new save for each launch/landing stage under `build/local-crash/<run>/<direction>/<stage>/`. A preparation JVM builds a ship, player inventory, chest cargo, creeper, and dropped item. It saves baseline state, starts a transfer, and terminates with `Runtime.halt(86)` at the selected point. No shutdown hook or graceful server save follows the halt.

A second JVM opens that same save, runs automatic recovery, invokes recovery twice more, and checks exactly one authoritative ship, one copy of each cargo entity UUID, chest contents, battery energy, allocations, device IDs, finite room air, a large Unicode computer disk, a sleeping detached program counter, and the player's inventory/dimension/facing after loading native player data and resolving pending arrival.

Default crash points:

| Point | Expected recovery |
| --- | --- |
| PREPARED | Original ship on planet |
| DESTINATION_STAGED | Original ship restored; staged copy removed |
| SOURCE_CLEARED | Original ship restored; staged copy removed |
| PASSENGERS_MOVED | Original ship/passenger arrival restored |
| COMMITTED | Destination in space remains authoritative |
| CORRUPT_COMMITTED | Damage the newest store copy; replay committed records onto the surviving copy |
| TEMP_PREPARED | Baseline survives interrupted initial temporary-file write |
| TEMP_SOURCE_CLEARED | Last durable journal stage recovers an interrupted replacement write |

Temporary-file cases halt after bytes are actually written to the compressed temporary journal, before validation, force, and atomic promotion. Durable-stage cases explicitly flush the world before halting to exercise recovery of persisted world changes. Exit 86 proves the hook was reached; verify must exit zero and write its success marker. Each subprocess has a three-minute deadline.

This covers abrupt process death and torn/unpromoted temporary files. It does not emulate every storage-controller cache failure, power loss, filesystem corruption, or arbitrary instruction-level crash timing.

### Ship delivery crash/restart

[`scripts/test/shipyard-crash-test.ps1`](../../scripts/test/shipyard-crash-test.ps1) uses its own disposable saves under `build/shipyard-crash/`, with the same prepare-exit-86 / verify-exit-0 contract. `-Stages WORLD_SAVED` selects one checkpoint. The full default matrix is:

| Checkpoint | State at termination |
| --- | --- |
| PREPARED | Durable BUILD journal; construction has not started |
| PARTIAL_UNSAVED | Seven hull blocks placed without an explicit chunk save |
| PARTIAL_SAVED | Seven hull blocks explicitly saved |
| HULL_PLACED | Entire hull and test cargo saved before registering ship identity |
| SHIP_REGISTERED | Ship identity and systems registered; world flush still pending |
| WORLD_SAVED | Hull and metadata flushed; order still pending |
| ORDER_CLEARED | Final order removal saved |
| QUEUED | Completed build awaits its shared world-save barrier |
| COMMITTED | World and matching metadata saved; BUILD committed |
| CORRUPT_COMMITTED | Newest store copy damaged after commitment |

Startup rolls unfinished BUILD operations back, including already saved partial work. Committed builds retain exactly one complete ship, cargo and device identities; damaged-copy recovery replays their committed records. Verification checks the appropriate outcome, outside-block preservation and repeated-recovery idempotence. Legacy intent migration has separate native coverage. A frozen-source fingerprint and per-case success markers prevent stale or mixed-build results from being accepted. Normal `runGameTest` excludes the manual process driver from execution and counts; the physical matrix is selected explicitly by its script.

Both crash scripts collect failures across every independent selected checkpoint, then write a passed or failed receipt and report the complete list. A failed prepare blocks only its own dependent verify process. `Test-CrashRunners.ps1` checks this orchestration with small JVM probes, without Minecraft.

The two-client script also requires `shipyard-race-passed`: each actual client buys from its own shipyard screen on the same pad. Exactly one wins; both retain their currency items. That case runs after the existing travel, engineering and remote-camera scenarios. Both crash runners check a frozen input fingerprint and retain per-case logs and success markers.

## Save and journal performance test

Hab planning diagnostics are also opt-in: `.\scripts\build\Invoke-Gradle.ps1 benchmarkHabPlanning` prints planning times and example seeds by size and layout form without launching Minecraft. This replaces `HabTimingTest`, whose nonnegative-time assertion did not check planner correctness. `HabPlannerTest`, `HabRoomCountTest` and `HabWingsTest` retain the behavioral checks. Ordinary `test`, `check` and `build` do not run the benchmark.

[`scripts/test/performance-test.ps1`](../../scripts/test/performance-test.ps1) measures what saving and journaling cost on a generated world of real ships: one dedicated-server JVM per scenario, a one-minute warm-up, a stepped ramp, then flat out. It is opt-in and never part of `check`, `parallel-test.ps1` or CI. The design and the scenarios are in the [performance test](performance-test.md). [`scripts/test/compare-performance.py`](../../scripts/test/compare-performance.py) prints two runs side by side:

```powershell
.\scripts\test\performance-test.ps1 -Ships 40 -Scenarios idle,store-save,world-save,move -Label before
.\scripts\test\performance-test.ps1 -Ships 40 -Scenarios idle,store-save,world-save,move -Label after
python scripts\test\compare-performance.py build\performance\<run before> build\performance\<run after>
```

## Videos of graphical tests

A client test that takes a screenshot every few ticks can be joined into a video: `python scripts/test/make-video.py <screenshots folder> <output.mp4>` (needs `ffmpeg` on the path; see [`make-video.py`](../../scripts/test/make-video.py)). [`SpaceGridClientGameTest`](../../src/review/java/com/nullandkale/nullspace/perf/SpaceGridClientGameTest.java) records ships launching into a grid in space and landing again when explicitly enabled with `-Dnullspace.video.spaceGrid=true`. Use `-Dnullspace.video.seed=<n>` for a repeatable fleet. Hab construction timing is likewise opt-in with `-Dnullspace.perf.habGallery=true` on `HabGalleryTimingGameTest`. These tools live in `src/review/java` and are absent from default regression registrations. Select one with `Run-FocusedTests.ps1 -Review` (and `-Client` for graphical tools), passing its enabling properties with `-JvmProperties`. A direct Gradle diagnostic launch uses `-PreviewTools=true`; that property is rejected together with `gametestShard`. Review-tool receipts are marked `reviewOnly` and cannot count as default regression coverage.

## Running one native test class

`.\scripts\test\Run-FocusedTests.ps1 -Classes <full.Class.Name>` validates selection before launch and uses the server export unless `-Client` is set. Use `-SkipBuild` only after preparing that export for the current sources. It requires `rg` for the frozen input fingerprint. The queue shares a world: scope temporary hooks to one synchronous call, acquire launch slots through `TestWaits`, and release test-owned resources on completion. See the [case audit](../history/test-audit.md) and [test hygiene](test-hygiene.md).
