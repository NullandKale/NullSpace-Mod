param([string] $ArtifactRoot = '')
$ErrorActionPreference = 'Stop'
$workspacePath = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Import-Module (Join-Path $PSScriptRoot '../lib/LocalVerification.psm1') -Force -DisableNameChecking
if (-not $ArtifactRoot) { $ArtifactRoot = Join-Path $workspacePath ('build/evidence-tests/' + [guid]::NewGuid().ToString('N')) }
$artifactPath = [IO.Path]::GetFullPath($ArtifactRoot)
$null = New-Item -ItemType Directory -Path $artifactPath
$classes = Join-Path $artifactPath 'classes'
$null = New-Item -ItemType Directory -Path $classes
$spec = Get-Content -LiteralPath (Join-Path $workspacePath 'build/local-server-launch.json') -Raw | ConvertFrom-Json
$probe = Join-Path $artifactPath 'EvidenceProbe.java'
[IO.File]::WriteAllText($probe,@'
package com.nullandkale.nullspace;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import java.nio.file.*;
public final class EvidenceProbe {
  public static void main(String[] args) throws Exception {
    ClientTestEvidence.publishReceipt(Path.of(args[0]), "{\"completed\":[\"probe\"]}");
  }
}
'@)
$javac = Join-Path (Split-Path -Parent $spec.executable) 'javac.exe'
$source = Join-Path $workspacePath 'src/gametest/java/com/nullandkale/nullspace/testing/ClientTestEvidence.java'
$compileArgs = Join-Path $artifactPath 'compile.args'
Write-JavaArguments $compileArgs @('-cp',$spec.classpath,'-d',$classes,$source,$probe)
& $javac ('@' + $compileArgs)
if ($LASTEXITCODE -ne 0) { throw 'Evidence probe compilation failed' }
# unlocked: nothing holds the receipt. shared-reader: a reader of ours (delete sharing, as Read-SharedText opens) holds it: the move goes through.
# held: a reader without delete sharing holds it: the move is refused at once, naming the file, and the last complete receipt stays.
foreach ($mode in @('unlocked','shared-reader','held')) {
    $work = Join-Path $artifactPath $mode
    $null = New-Item -ItemType Directory -Path $work
    $receipt = Join-Path $work 'evidence.json'
    $previous = '{"completed":[]}'
    [IO.File]::WriteAllText($receipt,$previous)
    $handle = $null
    $process = $null
    try {
        if ($mode -eq 'shared-reader') { $handle = [IO.File]::Open($receipt,[IO.FileMode]::Open,[IO.FileAccess]::Read,([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete)) }
        if ($mode -eq 'held') { $handle = [IO.File]::Open($receipt,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::ReadWrite) }
        $argFile = Join-Path $work 'java.args'
        Write-JavaArguments $argFile @('-cp',($classes + [IO.Path]::PathSeparator + $spec.classpath),'com.nullandkale.nullspace.EvidenceProbe',$receipt)
        $process = Start-Process -FilePath $spec.executable -ArgumentList ('@"' + $argFile + '"') -WorkingDirectory $work -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $work 'test.log') -RedirectStandardError (Join-Path $work 'test.err.log')
        $null = $process.Handle
        # The probe publishes once and exits; five minutes is the one real-time limit the tests use (TestWaits.LIMIT_MINUTES).
        if (-not $process.WaitForExit(300000)) { throw "Evidence probe did not exit: $mode" }
        if ($handle) { $handle.Dispose(); $handle = $null }
        if ($mode -eq 'held') {
            if ($process.ExitCode -eq 0 -or (Read-SharedText $receipt) -ne $previous) { throw 'A held receipt must fail without publishing' }
            $errors = Read-SharedText (Join-Path $work 'test.err.log')
            if ($errors -notmatch 'AccessDeniedException' -or $errors -notmatch [regex]::Escape('evidence.json') -or $errors -notmatch 'delete sharing') { throw 'A refused move did not name the file and its cause' }
        } else {
            if ($process.ExitCode -ne 0) { throw "Evidence probe failed: $mode" }
            $actual = Read-VerificationJson $receipt
            Assert-VerificationInventory @('probe') @($actual.completed)
        }
    } finally {
        if ($handle) { $handle.Dispose() }
        if ($process -and -not $process.HasExited) { Stop-Process -Id $process.Id -ErrorAction SilentlyContinue }
    }
}
Write-VerificationJson (Join-Path $artifactPath 'result.json') @{status='passed';cases=@('unlocked','shared-reader','held');sourceSha256=(Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash.ToLowerInvariant()}
Write-Host "Client evidence publication checks passed: $artifactPath"
