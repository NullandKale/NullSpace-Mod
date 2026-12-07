<#
.SYNOPSIS
  Takes a class histogram of each test server whenever its heap reaches a new high, while a parallel run goes on.
.DESCRIPTION
  Start it beside parallel-test.ps1 (or release-check.ps1). It waits for the next parallel run (or watches -RunRoot) and, for each running server, reads
  its GC log (Get-GcLogArgument): when a collection of the old generation (a full or a finished mixed one) leaves -StepMB more than the largest live
  heap a histogram of that server has found, it runs
  jcmd GC.class_histogram, which collects in full first so only live objects are counted, and writes histogram-NN-<live>MB.txt in the server's
  directory with the test classes that were running. It ends when the run has finished. Get-MemoryReport.ps1 shows each server's largest.
#>
param([string] $RunRoot, [ValidateRange(64, 8192)] [int] $StepMB = 512)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$started = Get-Date

if (-not $RunRoot) {
    $parent = Join-Path $repo 'build/parallel-verification'
    while (-not $RunRoot) {
        $RunRoot = Get-ChildItem -LiteralPath $parent -Directory -ErrorAction SilentlyContinue | Where-Object { $_.CreationTime -ge $started -and (Test-Path -LiteralPath (Join-Path $_.FullName 'result.json')) } | Sort-Object CreationTime | Select-Object -Last 1 -ExpandProperty FullName
        if (-not $RunRoot) { Start-Sleep -Seconds 5 }
    }
}
Write-Host "Watching $RunRoot"

$pattern = [regex] '(\d+)M->(\d+)M\(\d+M\)'
# A running JVM holds its GC log and game log open: read them shared.
function Read-Shared([string] $path) {
    $stream = [IO.FileStream]::new($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete)
    try { return ([IO.StreamReader]::new($stream)).ReadToEnd() -split "`r?`n" } finally { $stream.Dispose() }
}
$watched = @{}
while ($true) {
    $result = try { Get-Content -LiteralPath (Join-Path $RunRoot 'result.json') -Raw | ConvertFrom-Json } catch { $null }
    if ($null -eq $result) { Start-Sleep -Seconds 5; continue }
    $servers = @($result.jobs | Where-Object { $_.kind -eq 'server' })
    foreach ($job in $servers | Where-Object { $_.status -eq 'running' }) {
        $work = Join-Path $RunRoot $job.workDirectory
        $key = '{0}:{1}' -f $job.workDirectory, $job.pid
        if (-not $watched.ContainsKey($key)) { $watched[$key] = [pscustomobject]@{live = 0; count = @(Get-ChildItem -LiteralPath $work -Filter 'histogram-*.txt' -ErrorAction SilentlyContinue).Count} }
        $state = $watched[$key]
        $log = Join-Path $work 'gc.log'
        if (-not (Test-Path -LiteralPath $log)) { continue }
        # What is live is read only from collections of the old generation; a young one leaves the old generation's garbage, and the histogram's own
        # collection is not the tests'. A histogram is taken at a new high, never again at a level already seen.
        $high = 0
        foreach ($line in Read-Shared $log) {
            if ($line -match 'Diagnostic Command' -or $line -match 'Evacuation Failure' -or ($line -notmatch 'Pause Full' -and $line -notmatch 'Mixed')) { continue }
            $match = $pattern.Match($line)
            if ($match.Success) { $high = [Math]::Max($high, [int]$match.Groups[2].Value) }
        }
        if ($high - $state.live -lt $StepMB) { continue }
        $process = Get-Process -Id $job.pid -ErrorAction SilentlyContinue
        if ($null -eq $process -or -not $process.Path) { continue }
        $jcmd = Join-Path (Split-Path -Parent $process.Path) 'jcmd.exe'
        if (-not (Test-Path -LiteralPath $jcmd)) { $jcmd = Join-Path $repo '.tools/jdk-25.0.2/bin/jcmd.exe' }
        $histogram = & $jcmd $job.pid GC.class_histogram 2>&1 | ForEach-Object { "$_" }
        $total = $histogram | Where-Object { $_ -match '^Total\s+\d+\s+(\d+)' } | Select-Object -Last 1
        if (-not $total) { continue }
        $null = $total -match '^Total\s+\d+\s+(\d+)'
        $found = [int]([long]$Matches[1] / 1MB)
        # The next histogram waits for a collection above both this one's and the one that called for it: a mixed collection can leave more than is live.
        $state.live = [Math]::Max($state.live, [Math]::Max($found, $high))
        # The classes that started on this server and had not finished when the histogram was taken.
        $running = [System.Collections.Generic.List[string]]::new()
        $gameLog = Join-Path $work 'logs/latest.log'
        if (Test-Path -LiteralPath $gameLog) {
            foreach ($event in [regex]::Matches((Read-Shared $gameLog) -join "`n", 'NULLSPACE_CLASS_(STARTED|PASSED|FAILED) (\S+)')) {
                $name = $event.Groups[2].Value
                if ($event.Groups[1].Value -eq 'STARTED') { $running.Add($name) } else { $null = $running.Remove($name) }
            }
        }
        $state.count++
        $file = Join-Path $work ('histogram-{0:00}-{1}MB.txt' -f $state.count, $found)
        $header = @(('Taken {0:o}; an old-generation collection left {1} MB; live after the histogram''s collection {2} MB' -f (Get-Date), $high, $found), ('Running: ' + ($running -join ', ')), '')
        Set-Content -LiteralPath $file -Value ($header + $histogram)
        Write-Host ('{0}: histogram at {1} MB live ({2})' -f $job.workDirectory, $found, (Split-Path -Leaf $file))
    }
    if ($result.status -ne 'running' -and @($servers | Where-Object { $_.status -eq 'running' }).Count -eq 0) { break }
    Start-Sleep -Seconds 5
}
