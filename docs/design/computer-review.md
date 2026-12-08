# Review: the Computer Terminal (November 26)

Asked for after the playtest of November 25 ("we should have just another look at this feature"). This page sets out what the feature is, what it is for, and Claude's proposals; each stands unless the owner changes it. The design it reviews is in [planet surfaces, computers, cameras and air](planet-computers-and-rendering.md#computers).

## What exists

- **A console.** An 80 by 25 terminal on the Computer Terminal block, running NullOS ([`VirtualComputer`](../../src/main/java/com/nullandkale/nullspace/model/computer/VirtualComputer.java)), with history, Ctrl-C to stop a job and Shift-Esc to close.
- **Files.** A small virtual disk per computer ([`VirtualFiles`](../../src/main/java/com/nullandkale/nullspace/model/computer/VirtualFiles.java)): 64 files of up to 16,384 characters, 128 KB in all, writable only under `/home` and `/etc`. Files and detached jobs travel with the ship.
- **Shell commands:** `help pwd ls cd cat echo mkdir cp mv rm clear`, pipes through `grep head wc`, redirection, `sh bash python run ps kill`.
- **Two editors:** `edit` (line by line, the original) and `nano` (full screen, added November 26 at the owner's request; [`NanoEditor`](../../src/main/java/com/nullandkale/nullspace/model/computer/NanoEditor.java)).
- **Two script syntaxes, one compiler.** Bash-style and Python-style subsets compile to the same resumable program ([`ScriptLanguage`](../../src/main/java/com/nullandkale/nullspace/model/computer/ScriptLanguage.java)), with instruction, call and memory budgets and fair scheduling. No host shell, no real Python.
- **The ship API.** Status, rooms, oxygen, pressure, leaks, power levels, doors, scanning and contacts, cameras, weapons, bounded manual flight (forward, reverse, the turns and rolls, brake, stop), and travel (jump, launch, land), all under the same rules as a player at the controls ([`ComputerService`](../../src/main/java/com/nullandkale/nullspace/gameplay/computer/ComputerService.java)).
- **In the manual:** two short guide chapters ("NullOS terminal", "Shell commands") and the `help` screen. Two example files ship on every computer: `air.py` and `seal.sh`.

About 2,850 lines of code, with unit tests for syntax, isolation, budgets, fairness and persistence.

## What it is for

No player story needs a computer: the Ship Controller, the machine screens and the engineering terminal cover everything a ship does. The computer is optional depth for a player who wants to automate what they would do at the controls, such as sealing doors when air drops, cycling power for a scan or flying a docking routine. That fits "minimal, plays well with other mods" only as long as it stays optional and does not grow.

## Proposals

1. **Keep it as an optional, advanced block.** It is built, isolated and tested. Cutting it saves little and loses the one place a player can automate their ship. It stays out of the first hour and out of the start message.
2. **Freeze its scope.** No new commands, languages, devices or items beyond `nano`, unless a player story needs one. In particular, no disk item for carrying scripts between ships: files already travel with the ship, and a script can be retyped.
3. **Keep both syntaxes.** They share one compiler and one API, so the second costs little. Bash-style suits one-line `ship ...` sequences, Python-style suits loops.
4. **Make `help ship` list every ship call,** one line each, generated from the same table that dispatches the calls, so the list never drifts from the API. Today `help` names only a few calls.
5. **Bring the power wording in line with the machine power model.** Settled in 0.10.1 another way: the helm's limits are gone, `power`, `order` and `profile` with them, and `level <id> <0-8>` sets one machine's own level ([ship systems](ship-systems-and-viewports.md#4-doors-and-engineering-commands)). `help` and the examples say so.
6. **One more example script, `watch.py`,** that shows why a player would script: it watches the rooms and closes the doors when a room drops below 50% air, then reports. Three examples (read air, seal, watch) teach the three things the API is for: reading, acting, and reacting.
7. **Done with this review:** the `help` screen's first line read "helphelp pwd ls ..." and ran past 80 columns. It now reads "Files: ...", with the two editors and the scripts on their own lines, and the guide's shell chapter gained a page on `nano`.

Proposals 4 to 6 are small and need no Minecraft launch beyond the unit tests; they wait for the owner's sign-off.
