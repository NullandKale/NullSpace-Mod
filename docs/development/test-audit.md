# Test case audit — December 3–4, 2026

This replaces the former class-level blanket-keep review. The review read every declared unit, native, graphical and compatibility test source, including fixture helpers and the implementation paths behind the changed checks. Documentation was read in descending modification order. The frozen reading inventory is under `build/test-audit/read-original/`.

The six implementation findings and the subsequent terminal-capacity, Waystones and journey failures are fixed. The [implementation batch](#implementation-fix-batch) records the changes and latest applicable passing checks; earlier failures below remain as historical counterexamples.

The [case ledger](test-review.csv) records each current case's concrete oracle calls, test-helper paths, source/dependency digest, disposition and verification evidence. Historical names have redirect or removal rows. [Removal records](test-removals.json) identify the retained replacement, including transferred fixtures. A method count, assertion count, hash, screenshot or green launch is not proof of behavioral sensitivity. The indexed predicates are **source review**, not an assertion that every production mutation has been executed.

`python scripts/test/audit-tests.py --include-review --check-ledger docs/development/test-review.csv` rejects missing reviews and changed case/helper sources. `--obligations <output.json>` produces navigation evidence with the full fixture/action and exact checks; it always leaves the verdict pending. It does not grant new tests an automatic keep decision.

## Inventory and dispositions

The original inventory contained 1,204 actual declared cases, excluding the queued-client adapter. It initially missed one fully qualified JUnit annotation while mistakenly counting that adapter; those two inventory errors have been corrected.

| Lane | Current declared cases | Default execution |
| --- | ---: | --- |
| JUnit | 740 | Yes; parameterized/dynamic executions are counted separately in XML |
| Native | 389 | 386 ordinary cases; three explicit fresh-process drivers |
| Graphical | 33 | Yes |
| Compatibility | 12 | Separate runner with the selected mods actually loaded |
| Native review tools | 6 | Explicit only |
| Graphical review tools | 18 | Explicit only |

Sixteen redundant or nonbehavioral cases were deleted, ten native cases were consolidated into retained checks, and two pure native contracts moved to JUnit. Four cases were added or restored during the audit: an independent selection-ranking fixture, an independent visual entity-quota fixture, per-family ore placement, and the formerly hidden broken-terminal regression. The implementation fix batch adds sixteen regressions, giving 1,198 current cases across 296 classes and all profiles, including the 24 explicit tools. Renames correct claims that the old predicates did not establish.

Review tools live in `src/review/java`, with their catalog in `src/review/resources/review-tools.json`. They still compile, but default manifests and shards omit them. Use `Run-FocusedTests.ps1 -Review`, adding `-Client` for graphical tools and the tool's enabling properties through `-JvmProperties`. Direct Gradle diagnostic launches use `-PreviewTools=true`; combining it with a regression shard is rejected. A tool receipt is marked `reviewOnly`.

## Concrete false passes corrected

- A breach-time upper bound accepted the `-1` timeout sentinel. It now requires positive completion.
- Editor capacity checked only an upper bound, so an empty saved file passed. It now requires the exact full contents and rejected overflow.
- Console output could match the echoed input. The fixture now distinguishes typed text from executed output.
- Fairness and layout sweeps could iterate no jobs or lose candidates. They now require the expected counts/identities before checking the outcomes.
- Planet selection checked type and stability without independently checking ranking. Controlled fixtures pin distance, planet/moon, orbit and lexical ties; missing-type and Terra/ocean controls are explicit.
- A reload test inspected an unsaved local ship. It now saves a real record and reacquires the deserialized ship by ID.
- Healing accepted a dead patient. It now requires a living patient with increased health.
- The entity travel sweep silently skipped creation failures, removed entities and lack of room. Every eligible cabin-sized serializable type must now be created and travel.
- The autosave test explicitly saved the store. It now checks the requested save number and durable data through the ordinary world-save hook.
- A sapling disappearing counted as growth; a water channel disappearing counted as contained water; a committed transfer could pass without reaching its injected checkpoint. Each now has a positive outcome/checkpoint requirement.
- Aggregate signature ore counts hid missing families. Biome data must wire every expected family, and each registered family must place its own actual blocks in a controlled solid host. Natural terrain sampling retains its narrower vegetation/some-ore claim.
- Compatibility helpers had 11 compile errors from obsolete context-free APIs. They now carry the actual test context and wait for loading. Missing selected mods/candidates fail. Mutable ticket counts are snapshotted before travel, and known anomaly keys no longer suppress regressions.
- Three crash/restart methods reported default no-op passes. They are now `manualOnly`; an explicit invocation without its required mode fails.

## Removed work and retained coverage

The hab gallery previously placed 36 world habs across overlapping cases. One sliced 13-cell matrix now covers every supported size/form pair and all makers. Its actual world checks remain, with crew checks per cell. The first compact cell supplies real-light checks before and after every footprint chunk actually unloads; the large cell supplies air-update checks. No second fixture is built for those assertions. Live stack inspection also found that the route flood fill generated chunks outside the hab. It now stays inside that hab, so an unrelated terrain route cannot satisfy the internal-walkway check.

The two hab room matrices now share the union of their five purposes: 30 full builds replace 48. The beaded passage planning check no longer generates a block map. The systems graphical case builds its sphere annex without an unrelated 20-plot gallery. Screenshot-only showroom/sound tours, an unrelated compute-world photograph, and timing-only sample collection were removed from otherwise behavioral cases. Quad-storage reuse requires actual allocations in all three populated moving views, warms all eight camera poses and then replays the same poses. The player-animation check controls client game time within one callback: each new tick must draw exactly once, and four additional draws in that tick must reuse exactly four times. Its original timed upper bound failed under the combined run.

Native mock players are tracked by a test-only helper mixin and retired after success or failure. Owned ship-storage fixtures and embedded connections register completion cleanup; deliberately disconnecting a fixture early does not dispose its ship. Stored ships have no world hull to clear. Cleanup runs before another test reuses the lane. Stand-in scheduler servers are stopped after each JUnit case.

## Executed mutation evidence

Reversing `StartPlanets`' orbit comparator survived all six original selection tests. A witness confirmed the mutant was actually loaded and produced **545 wrong selections over 300 seeds**; seed 1's barren selection changed from `sol_luna` to `sol_4_a`. The strengthened `rankingUsesDistanceThenPlanetThenOrbitThenId` fails on that same mutant, reporting outer orbit 50 instead of inner orbit 20.

Run `scripts/test/Prove-StartPlanetOracle.ps1` to reproduce. It generates mutated classes outside production outputs, verifies their class-loader origin, requires that specific regression failure, and writes `build/test-audit/orbit-mutation/result.json`. A passing experiment means the mutant was killed; its nested Gradle test failure is expected. This experiment establishes sensitivity at this seam; it is not a mutation score for the whole repository.

## Original audit verification

The combined unit/content/format/native/graphical sweep completed under `build/parallel-verification/20261203-205851-2317d9/`. Every selected native case and graphical class ran; none were missing or skipped. All selected outcomes were collected before fixing fixtures. The resulting [verification summary](test-audit-verification.json) combines the unchanged passing results with focused reruns of the affected classes; it is not a new release certification of one final broad sweep.

| Check | Final applicable result |
| --- | --- |
| JUnit | 841 executions passed, zero skipped; all 732 declared methods mapped to XML, including dynamic names |
| Default native | 377 of 378 passed; the broken-terminal capacity regression fails |
| Graphical | All 33 passed after the two affected classes were repaired and rerun |
| Compatibility | 11 of 12 passed with all 12 cached mod jars loaded; Waystones identity fails |
| Explicit planet restart | Passed in two fresh JVMs: prepare exit 86, verify exit 0, marker checked |
| Source hygiene and tooling | 27 affected JUnit hygiene checks passed; PowerShell harness checks, content validation, native/compat compilation and final formatting passed |
| Profile separation | Actual Gradle review opt-in, review/shard rejection and default-manifest restoration passed |

The main run exposed three fixture mistakes alongside the valid terminal regression: a timed frame limit, an allocation check before all camera poses had warmed, and an assertion about a destination's derived availability. The reload fixture now removes the destination only in memory after saving, then requires every persisted field to return from disk. Unchanged repository records intentionally retain their object identity, so identity replacement is not an oracle.

Compatibility execution exposed additional fixture defects that compilation could not find: the first landing rotates/recenters the delivered ship; the cargo-cell graph could leave only the player's cell and remove the exit route; cage walls could leak around non-solid fixtures; and cage cleanup could remove an original ceiling. The empty ship now completes a real control trip before coordinates are chosen. Cargo packing must pass real preflight with cumulative solid cargo, and a framed cell must also pass empty. Two-high cells support their own walls/roof, hanging variants stay inside them, and cleanup restores only owned cells. The block sweep completed 1,906 state attempts and 14 doorway variants; the container sweep compared 609 filled inventory slots, and all 29 eligible mod entity types travelled. A state-attempt count alone does not establish a valid placement for every unsupported registry variant. The ticking case executed **723 stable tick comparisons and 773 survival comparisons**; either count being zero fails it. Its 113 unsupported states are explicitly outside that comparison.

| Timing observation | Earlier receipt | Reviewed fixture |
| --- | ---: | ---: |
| Slowest native worker, combined sweep | 1,541.775 s | 912.082 s |
| Hab gallery, combined sweep | 1,404.458 s | 805.160 s |
| Hab gallery after bounding traversal, focused run | Same earlier combined case: 1,404.458 s | 120.230 s |

These are observed runs on this machine, not equivalent-load benchmarks. The combined worker observation is about 41 percent shorter. The focused hab result has less contention; it also completes all thirteen hab checks, real-light/unload checks and large-vessel air checks. No second broad integration sweep was run after those focused fixes.

## Findings before the implementation fix batch

`ComputerServiceBoundaryGameTest.brokenTerminalsReleaseTheirComputerSlots` was explicitly unregistered to keep the suite green. It is restored to default execution and fails: `ComputerService.flush` saves machines without retiring loaded, removed terminals, so capacity is not reusable after 256 distinct terminals.

In the original run, `PositionKeyedModsCompatGameTest.aWaystoneStaysOneWaystone` checked the correct returned position. The database still had 66 entries and a waystone existed at the spot, but its identity changed. The historical known-issue entry labelled this **KNOWN UNFIXED** without suppressing the failure. That label has been removed after the implementation fix.

Several computer fixtures still call whole-service recovery resets, which can clear other fixtures' sessions and unsaved runtime state. Reload/recovery tests also replace shared records. The collected run passed the other cases, but that is not a proof that every queue order is free from interference.

The original audit did not select the complete physical transfer/delivery crash matrices or two-client multiplayer. The implementation batch below adds the full transfer matrix and multiplayer; the delivery matrix remains outside this batch. The 24 explicit review tools compile and are omitted from the default manifests; no screenshot or benchmark is recorded as a default regression pass. The executed comparator mutation establishes sensitivity at one selection seam; the per-case source review is not a full mutation score.

## Initial implementation findings

These were found outside the original test-fixture changes. The three isolated probes below intentionally failed before the original integration and are not part of its passing JUnit count. Their sources and XML are retained under `build/review-probes/`. The implementation batch below addresses these findings; its verification is recorded separately.

| Priority | Finding and observable consequence | Evidence |
| --- | --- | --- |
| P1 | [AirSystem.refresh](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/AirSystem.java:98) publishes the worker's old air array over live consumption. Air can be recreated or later changes lost while the rebuild is in flight. | Executed `ReviewAirProbeTest`: start at 1,000, spend down to 200, complete the old flood; actual returns to 1,000 instead of 200. |
| P1 | [Workers.stop](../../src/main/java/com/nullandkale/nullspace/core/systems/Workers.java:83) discards queued runnables on `shutdownNow()` without resolving their returned futures. Awaiters can remain pending forever. | Executed `ReviewWorkersProbeTest`: the queued future remains incomplete after cancellation. |
| P1 | [PadComputers.action](../../src/main/java/com/nullandkale/nullspace/gameplay/pads/PadComputers.java:99) retries `inspectAndRegister` after asynchronous loading, without repeating the initial reach/block/interaction checks. The request can register after those conditions cease to hold. | Call-path inspection through `Requests.whenReady`: only current player existence/aliveness is checked at retry. |
| P2 | [RepairBays.work](../../src/main/java/com/nullandkale/nullspace/gameplay/systems/RepairBays.java:38) associates paid progress with a slot rather than the paid tool. Replacing a damaged tool inherits its repair without paying again. | Executed `ReviewInventoryProbeTest`: a replacement with damage 1,500 becomes 1,495 with no fuel source. |
| P2 | [HullEntities.LEVELS](../../src/main/java/com/nullandkale/nullspace/gameplay/ship/structure/HullEntities.java:84) uses weak manager keys but strong level values; each level retains its manager. The value-to-key path prevents collection. | Ownership inspection; no executed GC claim. |
| P2 | [ComputerClient](../../src/client/java/com/nullandkale/nullspace/ui/screen/ComputerClient.java:46) splits queued input at UTF-16 index 256. A supplementary character crossing that boundary becomes two isolated surrogate fragments. | Source inspection; the current packet split does not use code-point boundaries. |

## Implementation fix batch

The six implementation findings and both failing regressions above are fixed. Air workers now prepare topology and displacement paths; publication applies them to live quantities, rejects changed seals or replaced buffers, and accounts for actual construction venting. Area-load callbacks hold weak level references and remove completed mappings. Repair inventory mutations revoke paid progress. Deferred pad requests retain their original level/position and repeat access checks. Terminal packets preserve surrogate pairs. Cancelling workers resolves running, queued and subsequent futures.

Removed loaded terminals now release runtime capacity and sessions; their saved disks stay, marked as without a terminal, are not loaded at start, and come back to a terminal placed at the same spot (owner, December 4: the audit first deleted them). A deleted ship's computers also leave the registry. Unloaded, stored and moving ship computers remain intact. Waystones registration waits until all transferred block entities have their exact journal data, using the same replay path for transfer and recovery. Both halves register the shared database entry at the lower block; identity-only checks had missed the upper half moving bound references one block upward.

The integration batch also exposed two real defects. The shell and Nano discarded non-ASCII input after transport; they now preserve code points, including cursor movement/deletion and limits that cannot admit half a surrogate pair. Older paused journeys could refuse their own occupied berth; selection now recognizes the authoritative reservation belonging to that ship, while retaining the one-time selection rule and later deliberate choices.

Sixteen added regressions cover these seams with exact outcomes: live air publication and stale plans, construction conservation, cancellation callbacks, UTF-8 packet round trips and the actual input codec/guest shell, paid tool replacement, five real deferred pad scenarios including a usable matching computer in the other dimension, stored-computer preservation, and Unicode editing/searching/limits. Existing capacity and Waystones tests require saved-record retirement/rehydration, exact identity/position in space, and a genuinely bound scroll before and after travel. The multiplayer flight-log check now performs an actual clipboard paste across the old packet cut and requires its exact supplementary text after travel and reconnect; it restores the prior clipboard in the same callback.

All selected outcomes were collected before each correction batch. The broad run found five native failures; their affected five classes then passed all 31 cases together. Fixture corrections retain their behavior checks: a deferred pad name must fit the registration limit; capacity decreases by the exact number of owned terminals while unrelated cold computers survive; a launch waits for the actual area loads it needs; crash-recovery disks belong to real physical terminals; and the bound-scroll fixture uses the registered item because the pinned mod's factory constructs an unbound warp scroll. The physical crash matrix retains its disk/program-counter, systems, cargo, UUID-uniqueness and real rejoin checks.

The [verification summary](test-audit-verification.json) and per-case ledger combine the frozen broad integration with affected reruns. No second broad sweep was run. The final Waystones-only position correction was checked with that mod loaded; the other native/client runs do not load its target class.

| Check | Latest applicable result |
| --- | --- |
| JUnit | 849 passing executions across 740 methods; the complete follow-up batch's sole cursor-fixture failure was corrected and its 36-case class passed; the new Nano case also has a passing XML |
| Default native | All 386 cases passed, with no missing or skipped cases |
| Graphical | All 33 classes passed; room telemetry and the actual docked station interior were also inspected |
| Compatibility | All 12 cases passed with the 12 pinned mod jars loaded; the final three position-keyed cases passed together |
| Physical transfer crash/restart | All 16 launch/landing cases passed in 32 fresh JVMs; prepare exit 86, verify exit 0 and markers checked |
| Two-client multiplayer | Passed, including real Unicode paste, saved files, travel, offline return, reconnect, shared controls and concurrent purchases |
| Build and source review | Packaged build, content validation and formatting passed; all 1,198 declared cases match their saved manual source reviews |

Primary receipts: `build/parallel-verification/20261204-100512-877758/result.json`, `build/focused-tests/20261204-103827-ComputerServiceBoundaryGameTest-bb6e/result.json`, `build/focused-tests/20261204-104927-PositionKeyedModsCompatGameTest-7ab8/result.json`, `build/local-crash/20261204-103954-ba1fa0/result.json`, and `build/local-multiplayer/20261204-104545-140b6c/result.json`.

The separate shipyard crash matrix and 24 explicit review tools were not executed in this batch; the tools compile and remain excluded from default regressions. The prior planet-restart receipt is retained as prior evidence. Weak ownership was checked through the reference graph and normal lifecycle/load paths; no timed garbage-collection claim is made. Shared service resets in some fixtures remain a follow-up isolation concern, despite the collected passing queue order.
