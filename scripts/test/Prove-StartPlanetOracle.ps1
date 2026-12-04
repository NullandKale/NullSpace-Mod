<# The selected test must reject the wrong implementation; a normal green test run is not a mutation kill. #>
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$directory = Join-Path $root 'build/test-audit/orbit-mutation'
$null = New-Item -ItemType Directory -Path $directory -Force
Push-Location $root
try {
    foreach ($relative in @('result.json', 'results/TEST-com.nullandkale.nullspace.gameplay.start.StartPlanetsTest.xml', 'results/TEST-com.nullandkale.nullspace.gameplay.start.ReviewMutationWitnessTest.xml')) {
        $previous = Join-Path $directory $relative
        if (Test-Path -LiteralPath $previous) { Remove-Item -LiteralPath $previous }
    }
    & "$root/scripts/build/Invoke-Gradle.ps1" --offline --no-daemon --no-configuration-cache test --init-script scripts/test/mutations/start-planets.gradle --console=plain *> "$directory/gradle.log"
    $gradleExit = $LASTEXITCODE
    if ($gradleExit -eq 0) { throw 'The incorrect orbit comparator survived the regression tests' }
    [xml]$cases = Get-Content -LiteralPath "$directory/results/TEST-com.nullandkale.nullspace.gameplay.start.StartPlanetsTest.xml" -Raw
    [xml]$witness = Get-Content -LiteralPath "$directory/results/TEST-com.nullandkale.nullspace.gameplay.start.ReviewMutationWitnessTest.xml" -Raw
    $killed = @($cases.SelectNodes('//testcase[failure or error]'))
    if ($killed.Count -ne 1 -or $killed[0].name -ne 'rankingUsesDistanceThenPlanetThenOrbitThenId()' -or [int]$witness.testsuite.failures -ne 0 -or [int]$witness.testsuite.errors -ne 0 -or [int]$witness.testsuite.tests -ne 1) {
        throw "The experiment did not establish the intended loaded-mutant kill; inspect $directory"
    }
    Import-Module "$root/scripts/lib/LocalVerification.psm1" -Force -DisableNameChecking
    Write-VerificationJson "$directory/result.json" @{status='killed';mutation='Reverse orbit ordering';killedBy=$killed[0].name;gradleExit=$gradleExit;witness=$witness.SelectSingleNode('/testsuite/system-out').InnerText;sourceSha256=(Get-FileHash 'src/main/java/com/nullandkale/nullspace/gameplay/start/StartPlanets.java' -Algorithm SHA256).Hash.ToLowerInvariant()}
    Write-Host "Orbit mutant killed by the ranking regression. Evidence: $directory/result.json"
    $global:LASTEXITCODE = 0
}
finally { Pop-Location }
