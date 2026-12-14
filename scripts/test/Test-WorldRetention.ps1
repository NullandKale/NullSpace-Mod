# Checks Remove-TestWorlds.ps1 for each kind of finished run on fixture workspaces: what it removes, and what it must never touch.
param([string] $ArtifactRoot = '')
$ErrorActionPreference = 'Stop'
if (-not $ArtifactRoot) { $ArtifactRoot = Join-Path (Split-Path -Parent (Split-Path -Parent $PSScriptRoot)) ('build/retention-tests/' + [guid]::NewGuid()) }
$null = New-Item -ItemType Directory -Path $ArtifactRoot -Force
$remove = Join-Path $PSScriptRoot 'Remove-TestWorlds.ps1'
$script:cases = @()
function Check([bool]$Condition,[string]$Message) { if (-not $Condition) { throw $Message } }

function Test-GameTestSessions([string] $ArtifactRoot) {
    $null = New-Item -ItemType Directory -Path $ArtifactRoot -Force
    $workspace = (Resolve-Path -LiteralPath $ArtifactRoot).Path
    $sessions = Join-Path $workspace 'build/run/gameTest-sessions'
    $null = New-Item -ItemType Directory -Path $sessions -Force
    $worlds = @()
    for ($i = 0; $i -lt 5; $i++) {
        $world = Join-Path $sessions ([guid]::NewGuid().ToString())
        $null = New-Item -ItemType Directory -Path (Join-Path $world 'world') -Force
        [IO.File]::WriteAllText((Join-Path $world 'world/session.lock'), 'test lock')
        (Get-Item -LiteralPath $world).LastWriteTime = (Get-Date).AddMinutes(-$i)
        $worlds += $world
    }
    $sentinels = @(
        (Join-Path $sessions 'handmade-test'),
        (Join-Path $workspace 'run/saves/World 5'),
        (Join-Path $workspace 'build/recovery/original-save')
    )
    foreach ($sentinel in $sentinels) {
        $null = New-Item -ItemType Directory -Path $sentinel -Force
        [IO.File]::WriteAllText((Join-Path $sentinel 'precious'), 'preserve')
    }
    $active = [IO.File]::Open((Join-Path $worlds[4] 'world/session.lock'), [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
    try {
        & $remove -Kind GameTest -Workspace $workspace -Keep 2
        foreach ($index in @(0, 1, 4)) {
            if (-not (Test-Path -LiteralPath $worlds[$index])) { throw 'Retention deleted a recent or active test world' }
        }
        foreach ($index in @(2, 3)) {
            if (Test-Path -LiteralPath $worlds[$index]) { throw 'Old disposable test world was not pruned' }
        }
    } finally { $active.Dispose() }
    & $remove -Kind GameTest -Workspace $workspace -Keep 2
    if (Test-Path -LiteralPath $worlds[4]) { throw 'Closed old test world was not pruned' }
    foreach ($sentinel in $sentinels) {
        if ([IO.File]::ReadAllText((Join-Path $sentinel 'precious')) -ne 'preserve') { throw 'Retention changed a protected directory' }
    }
    $script:cases += @('gametest: recent sessions', 'gametest: active locks', 'gametest: closed sessions', 'gametest: unknown folders', 'gametest: player saves', 'gametest: backups')
}

function Test-LocalRuns([string] $ArtifactRoot) {
    $null=New-Item -ItemType Directory -Force -Path $ArtifactRoot
    $workspace=(Resolve-Path -LiteralPath $ArtifactRoot).Path
    function Run([string]$Root,[string]$Id,[string]$Status,[string]$Worker,[bool]$Preserve=$false) {
        $run=Join-Path $workspace "build/$Root/$Id"
        $work=if($Worker){Join-Path $run $Worker}else{$run}
        $null=New-Item -ItemType Directory -Force -Path (Join-Path $work 'world')
        [IO.File]::WriteAllText((Join-Path $work 'world/level.dat'),'world')
        [IO.File]::WriteAllText((Join-Path $work 'test.log'),'evidence')
        [IO.File]::WriteAllText((Join-Path $run 'result.json'),(@{status=$Status;preserveWorlds=$Preserve}|ConvertTo-Json))
        return $work
    }
    $crash=Run 'local-crash' '20260101-000000-aaaaaa' 'passed' 'launch/PREPARED'
    $yard=Run 'shipyard-crash' '20260101-000000-bbbbbb' 'failed' 'INTENT_SAVED'
    $multi=Run 'local-multiplayer' '20260101-000000-cccccc' 'passed' 'pilot'
    $focused=Run 'ui-core-client' '20260101-000000' 'passed' ''
    $active=Run 'local-multiplayer' '20260102-000000-dddddd' 'passed' 'pilot'
    $running=Run 'star-systems-client' '20260101-000000' 'running' ''
    $debug=Run 'local-crash' '20260103-000000-eeeeee' 'passed' 'launch/PREPARED' $true
    $unknown=Run 'local-crash' 'unknown' 'passed' 'launch/PREPARED'
    # Process discovery is injected so this fixture never depends on the desktop.
    function Get-CimInstance { [pscustomobject]@{CommandLine=('java.exe @"'+(Join-Path (Split-Path -Parent $active) 'pilot/launch.args')+'"')} }
    $removed=@(& $remove -Kind Local -Workspace $workspace)
    Check (@($removed|Where-Object status -eq 'removed').Count -eq 4) 'Completed known local runners were not cleaned'
    foreach($work in @($crash,$yard,$multi,$focused)) {
        Check (-not(Test-Path -LiteralPath (Join-Path $work 'world'))) 'A completed disposable world remains'
        Check ([IO.File]::ReadAllText((Join-Path $work 'test.log')) -eq 'evidence') 'Local retention damaged evidence'
    }
    foreach($work in @($active,$running,$debug,$unknown)) {
        Check (Test-Path -LiteralPath (Join-Path $work 'world/level.dat')) 'Local retention removed an active, preserved or unknown world'
    }
    # Missing command lines mean process ownership cannot be established safely.
    function Get-CimInstance { [pscustomobject]@{CommandLine=$null} }
    Check (@(& $remove -Kind Local -Workspace $workspace).Count -eq 0) 'Unknown Java ownership was ignored'
    function Get-CimInstance { }
    $removed=@(& $remove -Kind Local -Workspace $workspace)
    Check (@($removed|Where-Object status -eq 'removed').Count -eq 1) 'Closed former active run was not cleaned'
    $script:cases += @('local: crash world', 'local: shipyard failure', 'local: multiplayer', 'local: focused client', 'local: live argument file', 'local: missing process command line', 'local: running receipt', 'local: debug preservation', 'local: unknown directory', 'local: retained evidence')
}

function Test-ParallelRuns([string] $ArtifactRoot) {
    $workspace = Join-Path $ArtifactRoot 'fixture'
    $root = Join-Path $workspace 'build/parallel-verification'
    $null = New-Item -ItemType Directory -Force -Path $root
    function Make-Run([string]$Id,[string]$Status,[string]$Finished) {
        $run = Join-Path $root $Id
        foreach ($job in @('server','graphics-1')) {
            $leaf=if($job -eq 'server'){'world'}else{'saves/New World'}
            $null=New-Item -ItemType Directory -Force -Path (Join-Path $run "$job/$leaf")
            [IO.File]::WriteAllText((Join-Path $run "$job/$leaf/level.dat"),'test world')
            [IO.File]::WriteAllText((Join-Path $run "$job/test.log"),'evidence')
        }
        [IO.File]::WriteAllText((Join-Path $run 'result.json'),(@{status=$Status;finishedUtc=$Finished;jobs=@(@{name='server'},@{name='graphics-1'})}|ConvertTo-Json -Depth 4))
        return $run
    }
    $old=Make-Run '20260101-000000-aaaaaa' 'passed' '2026-01-01T00:00:00Z'
    $retry = Join-Path $old 'graphics-1-retry/saves/New World'
    $null = New-Item -ItemType Directory -Force -Path $retry
    [IO.File]::WriteAllText((Join-Path $retry 'level.dat'),'retry world')
    [IO.File]::WriteAllText((Join-Path $old 'graphics-1-retry/test.log'),'retry evidence')
    $recent=Make-Run '20260102-000000-bbbbbb' 'passed-with-unit-skips' '2026-01-02T00:00:00Z'
    $failed=Make-Run '20260103-000000-cccccc' 'failed' '2026-01-03T00:00:00Z'
    $running=Make-Run '20260104-000000-dddddd' 'running' '2026-01-04T00:00:00Z'
    $active=Make-Run '20251231-000000-eeeeee' 'passed' '2025-12-31T00:00:00Z'
    $sentinels=@((Join-Path $workspace 'run/saves/World 5'),(Join-Path $workspace 'run/backups'),(Join-Path $root 'unknown'),(Join-Path $workspace 'build/recovery'))
    foreach($path in $sentinels){$null=New-Item -ItemType Directory -Force -Path $path;[IO.File]::WriteAllText((Join-Path $path 'precious'),'preserve')}
    $lockPath=Join-Path $active 'server/world/session.lock'
    [IO.File]::WriteAllText($lockPath,'lock')
    $handle=[IO.File]::Open($lockPath,[IO.FileMode]::Open,[IO.FileAccess]::ReadWrite,[IO.FileShare]::None)
    try {
        $removed=@(& $remove -Kind Parallel -Workspace $workspace -Keep 1)
        if(Test-Path -LiteralPath (Join-Path $old 'server/world')){throw 'Old closed native world was retained'}
        if(Test-Path -LiteralPath (Join-Path $old 'graphics-1/saves')){throw 'Old closed graphical worlds were retained'}
        if(Test-Path -LiteralPath $retry){throw 'Retry worlds were retained'}
        if([IO.File]::ReadAllText((Join-Path $old 'graphics-1-retry/test.log')) -ne 'retry evidence'){throw 'Retry cleanup removed evidence'}
        if(Test-Path -LiteralPath (Join-Path $failed 'server/world')){throw 'Failed-run worlds accumulated instead of being cleaned'}
        foreach($run in @($recent,$running)) {
            if(-not(Test-Path -LiteralPath (Join-Path $run 'server/world/level.dat'))){throw 'Retention removed a recent or running world'}
        }
        if(-not(Test-Path -LiteralPath (Join-Path $active 'server/world/level.dat'))){throw 'Retention removed an active world'}
        foreach($run in @($old,$recent,$failed,$running,$active)) {
            if([IO.File]::ReadAllText((Join-Path $run 'server/test.log')) -ne 'evidence'){throw 'Retention changed a test log'}
            if(-not(Test-Path -LiteralPath (Join-Path $run 'result.json'))){throw 'Retention removed a receipt'}
        }
    } finally {$handle.Dispose()}
    foreach($path in $sentinels){if([IO.File]::ReadAllText((Join-Path $path 'precious')) -ne 'preserve'){throw 'Retention changed protected data'}}
    $kept=Make-Run '20260105-000000-111111' 'failed' '2026-01-05T00:00:00Z'
    $preserved=Make-Run '20260106-000000-222222' 'passed' '2026-01-06T00:00:00Z'
    $receipt=Get-Content -LiteralPath (Join-Path $preserved 'result.json') -Raw|ConvertFrom-Json
    $receipt|Add-Member -NotePropertyName preserveWorlds -NotePropertyValue $true
    [IO.File]::WriteAllText((Join-Path $preserved 'result.json'),($receipt|ConvertTo-Json -Depth 5))
    & $remove -Kind Parallel -Workspace $workspace -Keep 0 -KeepFailed 1 | Out-Null
    if(Test-Path -LiteralPath (Join-Path $recent 'server/world')){throw 'Keep zero did not clean the newest passing run'}
    foreach($run in @($kept,$preserved)) {
        if(-not(Test-Path -LiteralPath (Join-Path $run 'server/world/level.dat'))){throw 'Debug world retention was ignored'}
    }
    & $remove -Kind Parallel -Workspace $workspace | Out-Null
    if(Test-Path -LiteralPath (Join-Path $kept 'server/world')){throw 'Default cleanup retained failed worlds'}
    # An apparently valid worker redirected toward other data must be rejected.
    $redirected=Make-Run '20250101-000000-ffffff' 'passed' '2025-01-01T00:00:00Z'
    $linkPath=Join-Path $redirected 'graphics-2'
    $null=New-Item -ItemType Junction -Path $linkPath -Value $sentinels[0]
    $receipt=Get-Content -LiteralPath (Join-Path $redirected 'result.json') -Raw|ConvertFrom-Json
    $receipt.jobs+=@{name='graphics-2'}
    [IO.File]::WriteAllText((Join-Path $redirected 'result.json'),($receipt|ConvertTo-Json -Depth 5))
    $rejected=$false
    try { & $remove -Kind Parallel -Workspace $workspace -Keep 1 | Out-Null } catch {$rejected=$true}
    if(-not $rejected){throw 'Retention followed a redirected worker'}
    if([IO.File]::ReadAllText((Join-Path $sentinels[0] 'precious')) -ne 'preserve'){throw 'Retention traversed the redirected target'}
    $script:cases += @('parallel: recent passing runs', 'parallel: old closed worlds', 'parallel: active locks', 'parallel: failed runs cleaned', 'parallel: running runs retained', 'parallel: logs and receipts', 'parallel: player saves and backups', 'parallel: recovery files', 'parallel: unknown folders', 'parallel: junction rejection', 'parallel: keep zero', 'parallel: failed retention count', 'parallel: explicit debug preservation')
}

Test-GameTestSessions (Join-Path $ArtifactRoot 'gametest')
Test-LocalRuns (Join-Path $ArtifactRoot 'local')
Test-ParallelRuns (Join-Path $ArtifactRoot 'parallel')
[IO.File]::WriteAllText((Join-Path $ArtifactRoot 'result.json'), (@{status = 'passed'; cases = $script:cases} | ConvertTo-Json))
Write-Output 'World retention checks passed'
