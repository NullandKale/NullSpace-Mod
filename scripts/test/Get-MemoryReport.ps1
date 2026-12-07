<#
.SYNOPSIS
  What each test JVM of a release check held and what its heap really needed, from the run's own numbers.
.DESCRIPTION
  Reads the release check's memory.csv (each JVM's private bytes and working set every five seconds, and every other process together) and the GC log
  of every test JVM under the run and its parallel run (Get-GcLogArgument): a line per collection, "before->after(committed)". The heap after a
  collection is what the JVM's live data needed then; the committed heap is what it kept for it; private bytes are heap plus everything else the process
  holds (code, threads, native and graphics buffers). With Watch-HeapHistograms.ps1 beside the run, it also lists what held each server's heap at its most
  live. Writes memory-report.txt in the run and prints it.
#>
param([Parameter(Mandatory)] [string] $RunRoot)
$ErrorActionPreference = 'Stop'
$lines = [System.Collections.Generic.List[string]]::new()

$samples = @()
$memoryFile = Join-Path $RunRoot 'memory.csv'
if (Test-Path -LiteralPath $memoryFile) { $samples = @(Import-Csv -LiteralPath $memoryFile) }
$machine = @()
$cpuFile = Join-Path $RunRoot 'cpu.csv'
if (Test-Path -LiteralPath $cpuFile) { $machine = @(Import-Csv -LiteralPath $cpuFile | Where-Object { $_.freeGB -ne '' }) }

if ($samples.Count) {
    $lines.Add('Each process at its largest (GB):')
    $lines.Add(('{0,-28} {1,10} {2,12}' -f 'process', 'private', 'working set'))
    foreach ($group in $samples | Group-Object process | Sort-Object { ($_.Group | ForEach-Object { [double]$_.privateGB } | Measure-Object -Maximum).Maximum } -Descending) {
        $private = ($group.Group | ForEach-Object { [double]$_.privateGB } | Measure-Object -Maximum).Maximum
        $working = ($group.Group | Where-Object { $_.workingSetGB -ne '' } | ForEach-Object { [double]$_.workingSetGB } | Measure-Object -Maximum).Maximum
        $lines.Add(('{0,-28} {1,10:N2} {2,12}' -f $group.Name, $private, $(if ($null -eq $working) { '' } else { '{0:N2}' -f $working })))
    }
    if ($machine.Count) {
        $least = $machine | Sort-Object { [double]$_.freeGB } | Select-Object -First 1
        $at = @($samples | Where-Object time -eq $least.time)
        $lines.Add('')
        $lines.Add(('When free memory was least ({0} GB at {1}), {2:N1} GB was held by:' -f $least.freeGB, $least.time, (($at | ForEach-Object { [double]$_.privateGB } | Measure-Object -Sum).Sum)))
        foreach ($row in $at | Sort-Object { [double]$_.privateGB } -Descending) { $lines.Add(('  {0,-26} {1,8:N2}' -f $row.process, [double]$row.privateGB)) }
    }
}

$roots = @($RunRoot)
$parallelLog = Join-Path $RunRoot 'parallel.log'
if (Test-Path -LiteralPath $parallelLog) {
    $found = Select-String -LiteralPath $parallelLog -Pattern '^Parallel verification: (.+)$' | Select-Object -Last 1
    if ($found) { $roots += $found.Matches[0].Groups[1].Value.Trim() }
}
$logs = @($roots | Where-Object { Test-Path -LiteralPath $_ } | ForEach-Object { Get-ChildItem -LiteralPath $_ -Recurse -Filter 'gc.log' -File -ErrorAction SilentlyContinue })
if ($logs.Count) {
    $lines.Add('')
    # A young collection leaves the old generation's garbage in place, and one that failed part way (an evacuation failure) leaves what it could not move,
    # so neither says what the JVM's data needs. The live heap is read from full collections where there were any, else from the mixed collections that
    # finished, else from the young ones.
    $lines.Add('Heap, from each JVM''s GC log (MB): most live after an old-generation collection, most kept, full collections (stalls) and all collections:')
    $lines.Add(('{0,-28} {1,10} {2,10} {3,6} {4,12}' -f 'JVM', 'live', 'kept', 'full', 'collections'))
    $pattern = [regex] '(\d+)M->(\d+)M\((\d+)M\)'
    $rows = foreach ($log in $logs) {
        $fullLive = 0; $mixed = 0; $young = 0; $kept = 0; $count = 0; $full = 0
        foreach ($line in [IO.File]::ReadAllLines($log.FullName)) {
            $match = $pattern.Match($line)
            if (-not $match.Success) { continue }
            $count++
            $after = [int]$match.Groups[2].Value
            $kept = [Math]::Max($kept, [int]$match.Groups[3].Value)
            if ($line -match 'Pause Full') { $full++; $fullLive = [Math]::Max($fullLive, $after) }
            elseif ($line -match 'Mixed' -and $line -notmatch 'Evacuation Failure') { $mixed = [Math]::Max($mixed, $after) }
            elseif ($line -match 'Pause Young') { $young = [Math]::Max($young, $after) }
        }
        $live = if ($fullLive) { $fullLive } elseif ($mixed) { $mixed } else { $young }
        [pscustomobject]@{name = $log.Directory.Name; live = $live; kept = $kept; full = $full; count = $count}
    }
    foreach ($row in $rows | Sort-Object kept -Descending) { $lines.Add(('{0,-28} {1,10} {2,10} {3,6} {4,12}' -f $row.name, $row.live, $row.kept, $row.full, $row.count)) }
}
$histograms = @($roots | Where-Object { Test-Path -LiteralPath $_ } | ForEach-Object { Get-ChildItem -LiteralPath $_ -Recurse -Filter 'histogram-*MB.txt' -File -ErrorAction SilentlyContinue })
foreach ($group in $histograms | Group-Object { $_.Directory.FullName }) {
    # Each server's histogram at its most live (Watch-HeapHistograms.ps1): what held its heap then, the largest classes first.
    $largest = $group.Group | Sort-Object { [int]($_.Name -replace '^histogram-\d+-(\d+)MB\.txt$', '$1') } | Select-Object -Last 1
    $content = [IO.File]::ReadAllLines($largest.FullName)
    $lines.Add('')
    $lines.Add(('{0}, {1}:' -f (Split-Path -Leaf $group.Name), $largest.Name))
    foreach ($line in $content | Select-Object -First 2) { $lines.Add('  ' + $line) }
    foreach ($line in $content | Where-Object { $_ -match '^\s*\d+:' } | Select-Object -First 25) { $lines.Add('  ' + $line.Trim()) }
}
if (-not $lines.Count) { $lines.Add('No memory samples or GC logs in ' + $RunRoot) }
$lines | Set-Content -LiteralPath (Join-Path $RunRoot 'memory-report.txt')
$lines | ForEach-Object { Write-Host $_ }
