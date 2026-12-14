<#
Removes the disposable worlds of finished test runs; logs, receipts, XML and screenshots stay. -Kind says which runs:
  GameTest  server-test sessions under build/run/gameTest-sessions, newest -Keep kept
  Local     finished crash, shipyard-crash, multiplayer and focused graphical runs (a final receipt, no live Java process naming the run)
  Parallel  finished parallel-test runs under build/parallel-verification, newest -Keep passing and -KeepFailed failed kept
  WorkRoot  the worlds of one worker directory, -WorkRoot
Runs whose receipt asks to preserve worlds, running runs, locked sessions and redirected paths are never touched.
#>
param(
    [Parameter(Mandatory)][ValidateSet('GameTest', 'Local', 'Parallel', 'WorkRoot')] [string] $Kind,
    [string] $Workspace,
    [string] $WorkRoot,
    [ValidateRange(0, 100)] [int] $Keep = 0,
    [ValidateRange(0, 100)] [int] $KeepFailed = 0
)
$ErrorActionPreference = 'Stop'
# Windows PowerShell 5.1 leaves $PSScriptRoot empty inside a parameter default, so resolve it here.
if (-not $Workspace) { $Workspace = Split-Path -Parent (Split-Path -Parent $PSScriptRoot) }
Import-Module (Join-Path $PSScriptRoot '../lib/TestWorldCleanup.psm1') -Force
$workspacePath = (Resolve-Path -LiteralPath $Workspace).Path.TrimEnd('\', '/')

function Remove-GameTestSessions {
    $expectedRoot = Join-Path $workspacePath 'build/run/gameTest-sessions'
    if (-not (Test-Path -LiteralPath $expectedRoot)) { return }
    foreach ($ancestor in @((Join-Path $workspacePath 'build'),(Join-Path $workspacePath 'build/run'))) {
        if ((Get-Item -LiteralPath $ancestor).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Refusing a redirected generated-world parent' }
    }
    $root = (Resolve-Path -LiteralPath $expectedRoot).Path
    if ($root -ne [IO.Path]::GetFullPath($expectedRoot) -or (Get-Item -LiteralPath $root).Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw 'Refusing an unexpected or redirected generated-world root'
    }
    $candidates = @(Get-ChildItem -LiteralPath $root -Directory | Where-Object {
        $sessionId = [guid]::Empty
        [guid]::TryParseExact($_.Name, 'D', [ref] $sessionId) -and -not ($_.Attributes -band [IO.FileAttributes]::ReparsePoint)
    } | Sort-Object LastWriteTime -Descending | Select-Object -Skip $Keep)
    foreach ($candidate in $candidates) {
        $target = (Resolve-Path -LiteralPath $candidate.FullName).Path
        if ((Split-Path -Parent $target) -ne $root) { throw 'Generated world escaped its expected parent' }
        Remove-TestWorlds -Workspace $workspacePath -WorkRoot $target -Leaves world
        # The session directory contains only the world today. Preserve any future
        # reports/configuration rather than treating all session contents as waste.
        if (@(Get-ChildItem -LiteralPath $target -Force).Count -eq 0) { Remove-Item -LiteralPath $target }
    }
}

function Remove-LocalRuns {
    $build = Join-Path $workspacePath 'build'
    if (-not (Test-Path -LiteralPath $build)) { return }
    if ((Get-Item -LiteralPath $build).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Refusing a redirected build directory' }
    # Older runners did not record worker PIDs. Check their argument-file paths as
    # well as session locks before reclaiming completed, recognisable test runs.
    $java = @(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'")
    $crashStages = @('PREPARED','DESTINATION_STAGED','SOURCE_CLEARED','PASSENGERS_MOVED','COMMITTED','TEMP_PREPARED','TEMP_SOURCE_CLEARED')
    $yardStages = @('INTENT_SAVED','PREPARED','PARTIAL_UNSAVED','PARTIAL_SAVED','HULL_PLACED','SHIP_SAVED','SHIP_REGISTERED','WORLD_SAVED','ORDER_CLEARED','QUEUED','COMMITTED','CORRUPT_COMMITTED')
    foreach ($name in @('local-crash','shipyard-crash','local-multiplayer','ui-core-client','star-systems-client','machine-full-cubes-client')) {
        $root = Join-Path $build $name
        if (-not (Test-Path -LiteralPath $root)) { continue }
        if ((Get-Item -LiteralPath $root).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Refusing a redirected test root' }
        foreach ($run in Get-ChildItem -LiteralPath $root -Directory) {
            if ($run.Name -notmatch '^\d{8}-\d{6}(?:-[a-f0-9]{6})?$') { continue }
            if ($run.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Refusing a redirected test run' }
            $receiptPath = Join-Path $run.FullName 'result.json'
            if (-not (Test-Path -LiteralPath $receiptPath -PathType Leaf)) { continue }
            if ((Get-Item -LiteralPath $receiptPath).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Refusing a redirected receipt' }
            try { $receipt=Get-Content -LiteralPath $receiptPath -Raw|ConvertFrom-Json } catch { continue }
            if ($receipt.status -notin @('passed','failed') -or ($receipt.PSObject.Properties['preserveWorlds'] -and $receipt.preserveWorlds)) { continue }
            if (@($java | Where-Object { -not $_.CommandLine -or $_.CommandLine.Replace('/','\').IndexOf($run.FullName.Replace('/','\'),[StringComparison]::OrdinalIgnoreCase) -ge 0 }).Count) { continue }
            $workers = switch ($name) {
                'local-crash' { foreach ($direction in @('launch','landing')) { foreach ($stage in $crashStages) { Join-Path $run.FullName "$direction/$stage" } } }
                'shipyard-crash' { foreach ($stage in $yardStages) { Join-Path $run.FullName $stage } }
                'local-multiplayer' { foreach ($role in @('pilot','crew')) { Join-Path $run.FullName $role } }
                default { $run.FullName }
            }
            $cleanup = @(foreach ($worker in $workers) { Remove-TestWorlds -Workspace $workspacePath -WorkRoot $worker })
            if ($cleanup.Count) {
                $record = Join-Path $run.FullName 'world-cleanup.json'
                if ((Test-Path -LiteralPath $record) -and ((Get-Item -LiteralPath $record).Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'Refusing a redirected cleanup receipt' }
                [IO.File]::WriteAllText($record,(@{finishedUtc=[DateTime]::UtcNow.ToString('o');worlds=$cleanup}|ConvertTo-Json -Depth 6))
                $cleanup
            }
        }
    }
}

function Remove-ParallelRuns {
    $root = Join-Path $workspacePath 'build/parallel-verification'
    if (-not (Test-Path -LiteralPath $root)) { return }
    foreach ($ancestor in @((Join-Path $workspacePath 'build'),$root)) {
        if ((Get-Item -LiteralPath $ancestor).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Refusing a redirected parallel-verification root' }
    }
    $runs = @(foreach ($directory in Get-ChildItem -LiteralPath $root -Directory) {
        if ($directory.Name -notmatch '^\d{8}-\d{6}-[a-f0-9]{6}$') { continue }
        if ($directory.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Refusing a redirected test run' }
        $receiptPath = Join-Path $directory.FullName 'result.json'
        if (-not (Test-Path -LiteralPath $receiptPath -PathType Leaf)) { continue }
        if ((Get-Item -LiteralPath $receiptPath).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Refusing a redirected test receipt' }
        try {
            $receipt = Get-Content -LiteralPath $receiptPath -Raw | ConvertFrom-Json
            if ($receipt.status -notin @('passed','passed-with-unit-skips','failed') -or -not $receipt.finishedUtc -or -not $receipt.jobs) { continue }
            if ($receipt.PSObject.Properties['preserveWorlds'] -and $receipt.preserveWorlds) { continue }
            [pscustomobject]@{path=$directory.FullName;receipt=$receipt;finished=[DateTime]::Parse($receipt.finishedUtc)}
        } catch { continue }
    })
    foreach ($group in @('passing','failed')) {
        $selected = @($runs | Where-Object { ($_.receipt.status -eq 'failed') -eq ($group -eq 'failed') } | Sort-Object finished -Descending)
        $retain = if ($group -eq 'failed') { $KeepFailed } else { $Keep }
        foreach ($run in @($selected | Select-Object -Skip $retain)) {
            $cleanup = @(foreach ($job in @($run.receipt.jobs)) {
                if ($job.name -notmatch '^(server(?:-\d+)?|graphics-\d+)$') { continue }
                $leaf = if ($job.name.StartsWith('server')) {'world'} else {'saves'}
                $ids = if ($job.PSObject.Properties['pid']) { @([int]$job.pid) } else { @() }
                # Every JVM of this worker belongs to it (server-2, server-2-r1, graphics-1-retry before the queue). Only a folder name of that bounded form is
                # taken from the receipt, never a path.
                $directories = @($job.name, ($job.name + '-retry'))
                if ($job.PSObject.Properties['workDirectory'] -and ([string]$job.workDirectory) -match ('^' + [regex]::Escape($job.name) + '-r\d+$')) { $directories += [string]$job.workDirectory }
                foreach ($directory in @($directories | Select-Object -Unique)) {
                    $jobRoot = Join-Path $run.path $directory
                    if (Test-Path -LiteralPath $jobRoot) { Remove-TestWorlds -Workspace $workspacePath -WorkRoot $jobRoot -Leaves $leaf -ProcessIds $ids }
                }
            })
            if ($cleanup.Count) {
                $record = Join-Path $run.path 'world-cleanup.json'
                if ((Test-Path -LiteralPath $record) -and ((Get-Item -LiteralPath $record).Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'Refusing a redirected cleanup receipt' }
                [IO.File]::WriteAllText($record,(@{finishedUtc=[DateTime]::UtcNow.ToString('o');worlds=$cleanup} | ConvertTo-Json -Depth 6))
                $cleanup
            }
        }
    }
}

switch ($Kind) {
    'GameTest' { Remove-GameTestSessions }
    'Local' { Remove-LocalRuns }
    'Parallel' { Remove-ParallelRuns }
    'WorkRoot' {
        if (-not $WorkRoot) { throw '-Kind WorkRoot needs -WorkRoot' }
        Remove-TestWorlds -Workspace $workspacePath -WorkRoot $WorkRoot
    }
}
