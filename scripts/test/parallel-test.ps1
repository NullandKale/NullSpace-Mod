param(
    [switch] $Graphics,
    [switch] $ClientsOnly,
    [switch] $Coverage,
    # Three of each by default. Four servers (5 GB heaps) and four clients (4 GB) went past the machine's 39 GB and paged, and the servers ran a tick in two
    # or three seconds; two of each left every server world twice the tests' leftovers, and one ran out of heap while the other fell 24 minutes behind.
    [ValidateRange(1, 8)] [int] $GraphicsWorkers = 3,
    [ValidateRange(1, 8)] [int] $ServerWorkers = 3,
    [ValidateRange(0, 100)] [int] $KeepSuccessfulWorldRuns = 0,
    [ValidateRange(0, 100)] [int] $KeepFailedWorldRuns = 0,
    [switch] $KeepWorlds,
    [ValidateRange(1, 128)] [int] $MinimumFreeGiB = 4,
    [ValidateRange(60, 3600)] [int] $TimeoutSeconds = 1800,
    # Written once everything is compiled and the workers are about to start, so other runners may use the build outputs.
    [string] $ReadyFile = '',
    # Only these test classes go in the bags (server and graphical classes alike), to rerun what failed through the same queue. Empty: every class.
    [string[]] $Classes = @(),
    # Records server-1 (and any server-1 that replaces it) with Java Flight Recorder, to see what fills the server's ticks: <run>/server-1/server.jfr,
    # read with scripts/perf/server_profile.py.
    [switch] $Profile
)
$RepoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$ErrorActionPreference = 'Stop'
if ($ClientsOnly) { $Graphics = $true }
Import-Module (Join-Path $RepoRoot 'scripts/lib/LocalVerification.psm1') -Force -DisableNameChecking
Import-Module (Join-Path $RepoRoot 'scripts/lib/GraphicalWindows.psm1') -Force -DisableNameChecking
$graphicsArea = if ($Graphics) { Get-GraphicalTestWorkArea } else { $null }
$root = $RepoRoot
$prunedWorlds = @(& "$root/scripts/test/Remove-TestWorlds.ps1" -Kind Parallel -Workspace $root -Keep $KeepSuccessfulWorldRuns -KeepFailed $KeepFailedWorldRuns)
$prunedWorlds += @(& "$root/scripts/test/Remove-TestWorlds.ps1" -Kind Local -Workspace $root)
$availableBytes = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($root)).AvailableFreeSpace
Assert-VerificationDiskSpace $availableBytes ([long]$MinimumFreeGiB * 1GB)
$runRoot = Join-Path $root ('build/parallel-verification/' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [guid]::NewGuid().ToString('N').Substring(0,6))
$null = New-Item -ItemType Directory -Path $runRoot
$manifest = [ordered]@{status='running'; startedUtc=[DateTime]::UtcNow.ToString('o'); jobs=@(); unit=$null}
$manifest.clientsOnly = [bool]$ClientsOnly
$manifest.diskAtStart = @{freeBytes=$availableBytes; requiredBytes=[long]$MinimumFreeGiB*1GB}
$manifest.prunedWorlds = $prunedWorlds
$manifest.preserveWorlds = [bool]$KeepWorlds
$parts = [System.Collections.Generic.List[object]]::new()
function Save-Manifest { Write-VerificationJson (Join-Path $runRoot 'result.json') $manifest }
# Everything that fails is listed together at the end: a failed check or worker never stops the others from running or from being reported.
$problems = [System.Collections.Generic.List[string]]::new()
try {
    Save-Manifest
    Assert-VerificationNativeRegistration $root
    # Gradle owns compilation once. Only the resulting isolated JVMs run concurrently.
    # Only a build that does not compile stops the run, since there is then nothing to test. The unit, content and format checks are run next, all
    # of them, and a failure in one is recorded and reported with the rest.
    $tasks = @('assemble')
    if (-not $ClientsOnly) { $tasks += 'exportLocalServerLaunch' }
    if ($Coverage) { $tasks += @('exportCoverageAgent','-Pcoverage=true') }
    if ($Graphics) { $tasks += 'exportLocalClientLaunch' }
    & "$root/scripts/build/Invoke-Gradle.ps1" @tasks *> (Join-Path $runRoot 'prepare.log')
    if ($LASTEXITCODE -ne 0) { throw "Compilation failed. See $runRoot/prepare.log" }
    # WHY THIS SCRIPT NEVER FAILS FAST: its whole point is to find EVERY failure in ONE run, so that the complete list can be fixed as one batch.
    # A runner that stops at the first failed stage hides every stage after it, and then the failures come out one per run: the old verify.ps1 did that
    # (nine sweeps, one failure each, and it was deleted for it on 2026-11-15), and on 2026-11-18 two release attempts ended at the unit and content
    # checks before a single server or graphical test had run, so everything behind them stayed unknown for another 25 minutes each. The agreed rule
    # (AGENTS.md: "Collect outcomes for every selected check before fixing failures") is: run everything, report everything, fix everything, rerun
    # only what changed. Do not add a `throw`, `exit` or "stop on first failure" anywhere between the compile above and the final report below.
    # Here: the unit tests, the content-asset check and the formatter check all run (`--continue`), and a failure in any of them is only added to
    # $problems. The server and graphical tests below still start, whatever these say.
    # The same command the release CI's build job runs (.github/workflows/release.yml), so that what passes here is what CI will run.
    $checks = @('build','verifyContentAssets','-x','runGameTest','--continue')
    if ($Coverage) { $checks += '-Pcoverage=true' }
    & "$root/scripts/build/Invoke-Gradle.ps1" @checks *> (Join-Path $runRoot 'checks.log')
    if ($LASTEXITCODE -ne 0) { $problems.Add("The unit, content or format checks failed. See $runRoot/checks.log") }
    $fingerprint = Get-VerificationFingerprint $root
    $manifest.inputsSha256 = $fingerprint
    $properties=[IO.File]::ReadAllText((Join-Path $root 'gradle.properties'))
    $archive=[regex]::Match($properties,'(?m)^archives_base_name=(.+)$').Groups[1].Value.Trim()
    $version=[regex]::Match($properties,'(?m)^mod_version=(.+)$').Groups[1].Value.Trim()
    if(-not $archive -or -not $version){throw 'Missing packaged artifact coordinates'}
    $jar=Join-Path $root "build/libs/$archive-$version.jar"
    Copy-Item -LiteralPath $jar -Destination $runRoot
    $manifest.artifact=@{file=(Split-Path -Leaf $jar);sha256=(Get-FileHash -LiteralPath $jar -Algorithm SHA256).Hash.ToLowerInvariant()}
    $unit = [ordered]@{tests=0;failures=0;errors=0;skipped=0}
    $reports = @(Get-ChildItem -LiteralPath "$root/build/test-results/test" -Filter 'TEST-*.xml')
    if ($reports.Count -eq 0) { $problems.Add('Missing unit test reports') }
    $failedUnits = @()
    foreach ($file in $reports) {
        [xml]$report = Get-Content -LiteralPath $file.FullName -Raw
        foreach ($field in @('tests','failures','errors','skipped')) { $unit[$field] += [int]$report.testsuite.$field }
        foreach ($case in @($report.SelectNodes('//testcase[failure or error]'))) { $failedUnits += ($case.classname + '.' + $case.name) }
    }
    if ($unit.failures -or $unit.errors) { $problems.Add("Unit tests failed ($($unit.failures) failures, $($unit.errors) errors):`n    " + ((@($failedUnits) | Select-Object -First 25) -join "`n    ")) }
    $manifest.unit = $unit
    if ($reports.Count) { Copy-Item -LiteralPath "$root/build/test-results/test" -Destination (Join-Path $runRoot 'unit') -Recurse }
    $mod = Get-Content -LiteralPath "$root/src/gametest/resources/fabric.mod.json" -Raw | ConvertFrom-Json

    # THE QUEUE: every test class of a kind goes into one bag ($runRoot/queue/<kind>/order.txt, costliest first), and every worker of that kind
    # registers every class and pulls the next class nobody has taken whenever it has room (testing/TestQueue, QueuedServerTests, QueuedClientTests).
    # A server worker runs the classes it pulled side by side in its one long-lived world; a client runs them one after another in one long-lived
    # client. No worker has a fixed list, so which tests share a world and in what order is different every run: a test that passes only in one
    # grouping is a bad test or a game bug, never a reason for a separate batch (docs/development/test-hygiene.md). The release CI runs the same queue
    # code over a quarter of the server classes in each of its four jobs.
    $queueRoot = Join-Path $runRoot 'queue'
    $kinds = [ordered]@{}
    if (-not $ClientsOnly) {
        $kindClasses = @($mod.entrypoints.'fabric-gametest' | Where-Object { @(Get-VerificationNativeInventory $root @($_)).Count -gt 0 })
        $costs = Get-VerificationNativeDurations (Join-Path $root 'build/parallel-verification') $root $kindClasses
        $manifest.nativeTimingEstimates = $costs
        $kinds.server = [pscustomobject]@{kind='server'; classes=$kindClasses; costs=$costs; workers=$ServerWorkers; prefix='server'}
    }
    if ($Graphics) {
        $kindClasses = @($mod.entrypoints.'fabric-client-gametest')
        $costs = Get-VerificationDurations (Join-Path $root 'build/parallel-verification')
        $manifest.graphicsTimingEstimates = $costs
        $kinds.client = [pscustomobject]@{kind='client'; classes=$kindClasses; costs=$costs; workers=$GraphicsWorkers; prefix='graphics'}
    }
    if ($Classes.Count) {
        $known = @($kinds.Values | ForEach-Object { $_.classes })
        $unknown = @($Classes | Where-Object { $known -notcontains $_ })
        if ($unknown.Count) { throw ("Not registered test classes: " + ($unknown -join ', ')) }
        foreach ($name in @($kinds.Keys)) {
            $kinds[$name].classes = @($kinds[$name].classes | Where-Object { $Classes -contains $_ })
            if (-not $kinds[$name].classes.Count) { $kinds.Remove($name) }
        }
        $manifest.selectedClasses = $Classes
    }
    foreach ($entry in $kinds.Values) {
        Assert-VerificationInventory $entry.classes $entry.classes
        # Costliest first, so the long classes start early and the workers finish close together; a class with no history costs the median.
        $known = @($entry.costs.Values | ForEach-Object { [double]$_ } | Sort-Object)
        $fallback = if ($known.Count) { $known[[int][Math]::Floor(($known.Count - 1) / 2)] } else { 1.0 }
        $ordered = @($entry.classes | Sort-Object @{Expression={ if ($entry.costs.ContainsKey($_)) { [double]$entry.costs[$_] } else { $fallback } }; Descending=$true}, @{Expression={$_}; Descending=$false})
        $directory = Join-Path $queueRoot $entry.kind
        $null = New-Item -ItemType Directory -Path (Join-Path $directory 'claims') -Force
        $null = New-Item -ItemType Directory -Path (Join-Path $directory 'done') -Force
        [IO.File]::WriteAllLines((Join-Path $directory 'order.txt'), [string[]]$ordered)
        $entry | Add-Member -NotePropertyName directory -NotePropertyValue $directory
        $entry | Add-Member -NotePropertyName order -NotePropertyValue $ordered
    }
    $manifest.queue = $queueRoot

    # One slot per worker; a slot whose JVM ended while its bag still has classes nobody took gets a new JVM (a part).
    $slots = [System.Collections.Generic.List[object]]::new()
    foreach ($entry in $kinds.Values) {
        for ($i = 1; $i -le $entry.workers; $i++) { $slots.Add([pscustomobject]@{name="$($entry.prefix)-$i"; kind=$entry.kind; queue=$entry; restarts=0; part=$null; windowBounds=$null; finished=$false}) }
    }
    $clientSlots = @($slots | Where-Object kind -eq 'client')
    if ($clientSlots.Count) {
        $layout = Get-GraphicalWindowLayout -Count $clientSlots.Count -X $graphicsArea.x -Y $graphicsArea.y -Width $graphicsArea.width -Height $graphicsArea.height
        for ($index = 0; $index -lt $clientSlots.Count; $index++) { $clientSlots[$index].windowBounds = $layout.windows[$index] }
        $manifest.windowGrid = @{area=$graphicsArea;columns=$layout.columns;rows=$layout.rows}
        Write-Host ("Graphical windows: {0} columns x {1} rows on the active monitor" -f $layout.columns,$layout.rows)
    }
    if ($ReadyFile) { [IO.File]::WriteAllText($ReadyFile, $runRoot) }

    function Get-QueueState($entry) {
        $claimed = @(Get-ChildItem -LiteralPath (Join-Path $entry.directory 'claims') -File | ForEach-Object Name)
        $done = @{}
        foreach ($file in Get-ChildItem -LiteralPath (Join-Path $entry.directory 'done') -File) {
            try { $lines = @((Read-SharedText $file.FullName) -split "\r?\n"); $done[$file.Name] = [pscustomobject]@{result=$lines[0]; worker=$(if ($lines.Count -gt 1) { $lines[1] } else { '' })} } catch { }
        }
        return [pscustomobject]@{claimed=$claimed; done=$done; unclaimed=@($entry.order | Where-Object { $claimed -notcontains $_ })}
    }
    # WHY PARALLEL: every worker is started now, side by side, and none waits for another or is stopped when another fails. Each worker is its own JVM
    # with its own world, so they cannot disturb one another. Clients are started 15 seconds apart because clients that load in the same seconds can freeze.
    $lastClientStart = $null
    function Start-Part($slot) {
        $partName = if ($slot.restarts) { "$($slot.name)-r$($slot.restarts)" } else { $slot.name }
        $work = Join-Path $runRoot $partName
        $null = New-Item -ItemType Directory -Path $work
        [IO.File]::WriteAllText((Join-Path $work 'eula.txt'),"eula=true`n")
        $spec = Get-Content -LiteralPath "$root/build/local-$($slot.kind)-launch.json" -Raw | ConvertFrom-Json
        $classpath = $spec.classpath
        $config = [IO.File]::ReadAllText((Join-Path $root '.gradle/loom-cache/launch.cfg'))
        $resources = Join-Path $root 'build/resources/gametest'
        $copy = Join-Path $work 'resources'
        # A copy per JVM, so that nothing a JVM reads changes under it; every worker registers every class.
        Copy-Item -LiteralPath $resources -Destination $copy -Recurse
        $config = $config.Replace($resources,$copy)
        $classpath = $classpath.Replace($resources.Replace('\','\\'),$copy.Replace('\','\\')).Replace($resources,$copy)
        $launchConfig = Join-Path $work 'launch.cfg'
        [IO.File]::WriteAllText($launchConfig,$config,[Text.UTF8Encoding]::new($false))
        $arguments = @($spec.jvmArgs | Where-Object { -not $_.StartsWith('@') -and -not $_.StartsWith('-Dfabric.dli.config=') })
        # The world is thrown away afterwards, so a server that is done stops without saving it (GameTestServerStopMixin).
        # Servers 6 GB, clients 4 GB. With the gallery's habs letting go of their air the servers still hold up to 3.9 GB of live data and stalled dozens of
        # times at 4 GB (December 6; docs/development/local-verification.md).
        $heap = if ($slot.kind -eq 'server') { '-Xmx6G' } else { '-Xmx4G' }
        $arguments += @($heap,(Get-GcLogArgument $work),"-Dfabric.dli.config=$launchConfig","-Dnullspace.test.queue=$queueRoot","-Dnullspace.test.worker=$partName",'-Dnullspace.test.discardWorld=true')
        if ($Coverage) {
            $agent = Join-Path $root 'build/coverage-agent/jacocoagent.jar'
            if (-not (Test-Path -LiteralPath $agent)) { throw 'Missing exported coverage agent' }
            $arguments += "-javaagent:${agent}=destfile=$work/coverage.exec,append=false,includes=com.nullandkale.nullspace.*"
        }
        if ($slot.kind -eq 'server') { $arguments += "-Dfabric-api.gametest.report-file=$work/native-tests.xml" }
        # The server ends with System.exit once its tests are done, which writes the recording.
        if ($Profile -and $slot.kind -eq 'server' -and $slot.name -eq 'server-1') { $arguments += "-XX:StartFlightRecording=filename=$work/server.jfr,settings=profile,dumponexit=true" }
        $arguments += @('-cp',$classpath,$spec.mainClass)
        $arguments += @($spec.args)
        if ($slot.kind -eq 'client') { $arguments += @('--gameDir',$work,'--width','1280','--height','720') }
        else { $arguments += @('--universe',$work) }
        $argFile = Join-Path $work 'launch.args'
        Write-JavaArguments $argFile $arguments
        if ($slot.kind -eq 'client' -and $null -ne $script:lastClientStart) {
            $remaining = 15000 - ([DateTime]::UtcNow - $script:lastClientStart).TotalMilliseconds
            if ($remaining -gt 0) { Start-Sleep -Milliseconds ([int][Math]::Ceiling($remaining)) }
        }
        $process = Start-Process -FilePath $spec.executable -ArgumentList ('@"'+$argFile+'"') -WorkingDirectory $work -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $work 'test.log') -RedirectStandardError (Join-Path $work 'test.err.log')
        if ($slot.kind -eq 'client') { $script:lastClientStart = [DateTime]::UtcNow }
        $null = $process.Handle
        $part = [pscustomobject]@{name=$partName; slot=$slot; kind=$slot.kind; process=$process; work=$work; startedAt=[DateTime]::UtcNow; windowHandle=0L; state=$null}
        $part.state = [ordered]@{name=$slot.name; workDirectory=$partName; kind=$slot.kind; pid=$process.Id; startedUtc=[DateTime]::UtcNow.ToString('o'); status='running'}
        if ($slot.windowBounds) { $part.state.windowBounds = $slot.windowBounds }
        $manifest.jobs += $part.state
        $slot.part = $part
        $parts.Add($part)
        Write-Host ("Started {0} (PID {1})" -f $partName, $process.Id)
        Save-Manifest
    }
    function Complete-Part($part) {
        $part.process.WaitForExit()
        $part.state.finishedUtc = [DateTime]::UtcNow.ToString('o')
        $part.state.elapsedSeconds = ([DateTimeOffset]::UtcNow - [DateTimeOffset]::Parse($part.state.startedUtc)).TotalSeconds
        $part.state.exitCode = $part.process.ExitCode
        $part.state.status = if ($part.process.ExitCode) { 'failed' } else { 'process-completed' }
        Write-Host ("Finished {0}: exit {1}, {2:N1}s" -f $part.name, $part.process.ExitCode, $part.state.elapsedSeconds)
    }
    # A client is stalled when it has run for minutes without taking a class and its log has gone quiet: that is a freeze in the client test
    # framework's start-up handshake (the test thread never runs), not a failing test, and waiting does not end it.
    function Test-PartStalled($part, [DateTime] $now) {
        if ($part.kind -ne 'client' -or $part.process.HasExited) { return $false }
        if (($now - $part.startedAt).TotalMinutes -lt 5) { return $false }
        if ([regex]::IsMatch((Get-Content -LiteralPath (Join-Path $part.work 'test.log') -Raw -ErrorAction SilentlyContinue) + '', 'NULLSPACE_CLASS_STARTED')) { return $false }
        $log = Join-Path $part.work 'logs/latest.log'
        $last = if (Test-Path -LiteralPath $log) { (Get-Item -LiteralPath $log).LastWriteTimeUtc } else { $part.startedAt }
        return (($now - $last).TotalMinutes -ge 3)
    }
    $maxRestarts = 5
    # ABORT: a worker that has been started again five times and still dies is not losing one class to a crash: something kills every JVM (a server that
    # cannot load its data, a client that cannot start), and the other workers are crash-looping the same way. Stop the whole run and name the first error
    # in that worker's log, instead of launching thirty-odd more JVMs (2026-12-07: broken worldgen data crashed every server at start-up).
    function Stop-CrashLoop($part, [string] $why) {
        $first = @(Select-String -LiteralPath (Join-Path $part.work 'test.log') -Pattern '(ERROR|Exception|Caused by)' -ErrorAction SilentlyContinue | Where-Object { $_.Line -notmatch 'server\.properties|ClassNotFoundException: net/blay09' } | Select-Object -First 3 | ForEach-Object { $_.Line.Trim() })
        throw ("Aborted: {0} {1} after {2} restarts, so every worker is likely crash-looping. Logs: {3}" -f $part.name, $why, $maxRestarts, $part.work) + $(if ($first.Count) { "`n    " + ($first -join "`n    ") } else { '' })
    }
    foreach ($slot in $slots) { Start-Part $slot }
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    # Wait for EVERY slot. A worker that exits with a failure is only noted: the others are left to finish, because the whole list of failures is the
    # result this script exists to produce. A slot whose bag still has untaken classes gets a new JVM, so a crash costs only the class it was running.
    while (@($slots | Where-Object { -not $_.finished }).Count -gt 0) {
        if ((Get-Date) -gt $deadline) { throw "Parallel tests timed out. Logs: $runRoot" }
        foreach ($slot in $slots) {
            if ($slot.finished) { continue }
            $part = $slot.part
            if ($part.process.HasExited) {
                Complete-Part $part
                $state = Get-QueueState $slot.queue
                if ($state.unclaimed.Count -and $slot.restarts -ge $maxRestarts) { Stop-CrashLoop $part ("ended with {0} class(es) still untaken" -f $state.unclaimed.Count) }
                if ($state.unclaimed.Count) {
                    $slot.restarts++
                    Write-Warning ("{0} ended with {1} class(es) still untaken in its bag; starting a new JVM for it" -f $part.name, $state.unclaimed.Count)
                    Start-Part $slot
                } else { $slot.finished = $true }
                Save-Manifest
                continue
            }
            if ($slot.kind -eq 'client') {
                # WATCHDOG: a client that froze while starting is killed and started again.
                if (Test-PartStalled $part ([DateTime]::UtcNow)) {
                    if ($slot.restarts -ge $maxRestarts) { Stop-CrashLoop $part 'froze at start-up again' }
                    Write-Warning "$($part.name) has done nothing for minutes (a start-up freeze): restarting it."
                    Stop-Process -Id $part.process.Id -Force -ErrorAction SilentlyContinue
                    $null = $part.process.WaitForExit(15000)
                    Complete-Part $part
                    $part.state.status = 'stalled'
                    $slot.restarts++
                    Start-Part $slot
                    continue
                }
                $part.windowHandle = Set-GraphicalTestWindow -ProcessId $part.process.Id -PreviousWindow $part.windowHandle -Name $part.name -Bounds $slot.windowBounds
                $part.state.windowArranged = $part.windowHandle -ne 0
            }
        }
        foreach ($entry in $kinds.Values) {
            $state = Get-QueueState $entry
            $manifest["$($entry.kind)Progress"] = @{classes=$entry.order.Count; claimed=$state.claimed.Count; done=$state.done.Count}
        }
        Save-Manifest
        Start-Sleep -Seconds 1
    }

    # RESULTS, per kind, from the bag itself: every class must have been taken, finished and passed. A class taken but never finished was running
    # when its JVM died. The server reports then account for every declared test case.
    foreach ($entry in $kinds.Values) {
        $state = Get-QueueState $entry
        $failed = @($entry.order | Where-Object { $state.done.ContainsKey($_) -and $state.done[$_].result -ne 'passed' } | ForEach-Object { "$_ (in $($state.done[$_].worker))" })
        $crashed = @($entry.order | Where-Object { $state.claimed -contains $_ -and -not $state.done.ContainsKey($_) } | ForEach-Object { "$_ (claimed by $(try { [IO.File]::ReadAllText((Join-Path $entry.directory "claims/$_")).Trim() } catch { '?' }))" })
        $notRun = @($state.unclaimed)
        $manifest["$($entry.kind)Results"] = [ordered]@{classes=$entry.order.Count; passed=@($entry.order | Where-Object { $state.done.ContainsKey($_) -and $state.done[$_].result -eq 'passed' }).Count; failed=$failed; crashed=$crashed; notRun=$notRun}
        $label = if ($entry.kind -eq 'server') { 'Server' } else { 'Graphical' }
        if ($failed.Count) { $problems.Add("$label test classes failed ($($failed.Count)):`n    " + ($failed -join "`n    ")) }
        if ($crashed.Count) { $problems.Add("$label test classes were running when their JVM ended ($($crashed.Count)):`n    " + ($crashed -join "`n    ")) }
        if ($notRun.Count) { $problems.Add("$label test classes never ran ($($notRun.Count)): " + ($notRun -join ', ')) }
    }
    if ($kinds.Contains('server')) {
        $cases = [System.Collections.Generic.List[object]]::new()
        foreach ($part in @($parts | Where-Object kind -eq 'server')) {
            $xmlPath = Join-Path $part.work 'native-tests.xml'
            if (-not (Test-Path -LiteralPath $xmlPath)) {
                # The report is written only at the end; the queue logs each failure as it happens, so a worker that never got there still names them.
                $named = @(Select-String -LiteralPath (Join-Path $part.work 'test.log') -Pattern 'NULLSPACE_TEST_FAILED (.*)' -ErrorAction SilentlyContinue | ForEach-Object { $m = $_.Matches[0].Groups[1].Value; if ($m.Length -gt 400) { $m.Substring(0, 400) } else { $m } })
                $problems.Add("$($part.name) wrote no test report (exit $($part.process.ExitCode)). Logs: $($part.work)" + $(if ($named.Count) { "`n    Failures it logged:`n    " + ($named -join "`n    ") } else { '' }))
                continue
            }
            try { [xml]$nativeXml = Get-Content -LiteralPath $xmlPath -Raw } catch { $problems.Add("$($part.name) wrote an unreadable test report. Logs: $($part.work)"); continue }
            $partCases = @($nativeXml.SelectNodes('//testcase'))
            $part.state.tests = $partCases.Count
            $part.state.nativeCases = @($partCases | ForEach-Object { [ordered]@{name=$_.name;class=$_.classname;seconds=$_.time} })
            foreach ($case in $partCases) { $cases.Add([pscustomobject]@{name=[string]$case.name; failure=$case.SelectSingleNode('failure|error'); part=$part.name}) }
        }
        $failedCases = @($cases | Where-Object { $_.failure } | ForEach-Object { $message = [string]$_.failure.GetAttribute('message'); if (-not $message) { $message = $_.failure.InnerText }; $message = ($message -split "`n")[0]; if ($message.Length -gt 400) { $message = $message.Substring(0, 400) }; "$($_.name) [$($_.part)]: $message" })
        if ($failedCases.Count) { $problems.Add("Server test cases failed ($($failedCases.Count)):`n    " + (($failedCases | Select-Object -First 60) -join "`n    ")) }
        $expectedCases = @(Get-VerificationNativeInventory $root @($kinds.server.classes))
        $ran = @($cases | Where-Object { $_.name -ne 'minecraft:always_pass' } | ForEach-Object name)
        $missing = @($expectedCases | Where-Object { $ran -notcontains $_ })
        $repeated = @($ran | Group-Object | Where-Object Count -gt 1 | ForEach-Object Name)
        if ($missing.Count) { $problems.Add("Server test cases with no result ($($missing.Count)):`n    " + (($missing | Select-Object -First 60) -join "`n    ")) }
        if ($repeated.Count) { $problems.Add("Server test cases that ran more than once: " + ($repeated -join ', ')) }
        $manifest.nativeModTests = $ran.Count
    }
    foreach ($part in $parts) {
        if ($part.state.status -in @('running','process-completed','failed')) { $part.state.status = if ($part.process.ExitCode) { 'failed' } else { 'passed' } }
        if ($Coverage) {
            $executionData = Join-Path $part.work 'coverage.exec'
            if (-not (Test-Path -LiteralPath $executionData) -or (Get-Item -LiteralPath $executionData).Length -eq 0) { $problems.Add("Missing coverage data for $($part.name)") }
            else { $part.state.coverage = $executionData }
        }
    }
    try { Assert-VerificationFingerprint $root $fingerprint } catch { $problems.Add($_.Exception.Message) }
    if ($Coverage -and -not $problems.Count) {
        & "$root/scripts/build/Invoke-Gradle.ps1" combinedCoverageReport "-PcoverageRun=$runRoot" *> (Join-Path $runRoot 'coverage-report.log')
        if ($LASTEXITCODE -ne 0) { throw 'Combined coverage reporting failed' }
        Copy-Item -LiteralPath "$root/build/reports/jacoco/combinedCoverageReport" -Destination (Join-Path $runRoot 'coverage') -Recurse
        $manifest.coverage = @{scope='Main production sources; unit and isolated Minecraft JVMs';report='coverage/combinedCoverageReport.xml'}
    }
    $manifest.problems = @($problems)
    if ($problems.Count) { throw ("Verification found $($problems.Count) problem(s):`n" + ($problems -join "`n")) }
    $manifest.status = if ($unit.skipped) {'passed-with-unit-skips'} else {'passed'}
} catch {
    $manifest.status = 'failed'; $manifest.error = $_.Exception.Message
    throw
} finally {
    foreach ($part in $parts) {
        if (-not $part.process.HasExited) {
            Stop-Process -Id $part.process.Id -ErrorAction SilentlyContinue
            if (-not $part.process.WaitForExit(10000)) { Write-Warning "Worker $($part.name) has not exited; its worlds will be retained" }
            $part.state.status = 'cancelled'
        } elseif ($part.state.status -eq 'running') {
            $part.state.exitCode = $part.process.ExitCode
            $part.state.status = if ($part.process.ExitCode) {'failed'} else {'completed-unverified'}
        }
    }
    if ($manifest.status -eq 'running') {
        $manifest.status = 'failed'
        $manifest.error = 'Verification was interrupted before results were verified'
    }
    $manifest.finishedUtc = [DateTime]::UtcNow.ToString('o'); Save-Manifest
    try {
        $manifest.worldCleanup = @(& "$root/scripts/test/Remove-TestWorlds.ps1" -Kind Parallel -Workspace $root -Keep $KeepSuccessfulWorldRuns -KeepFailed $KeepFailedWorldRuns)
        Save-Manifest
        $reclaimed = [long]($manifest.worldCleanup | Measure-Object bytes -Sum).Sum
        Write-Host ('Test world cleanup: {0:N1} MiB reclaimed; logs and screenshots retained' -f ($reclaimed/1MB))
    } catch {
        $manifest.cleanupError = $_.Exception.Message
        Save-Manifest
        Write-Warning "Test world cleanup failed: $($_.Exception.Message)"
    }
    Write-Host "Parallel verification: $runRoot"
}
