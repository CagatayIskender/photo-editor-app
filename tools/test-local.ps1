<#
Runs the tests that can run without a Mac. GitHub Actions is switched off for
this repository, so this is the way to test a change.

    powershell -ExecutionPolicy Bypass -File tools\test-local.ps1          shared Swift and Kotlin tests
    powershell -ExecutionPolicy Bypass -File tools\test-local.ps1 -App     the same, plus the Android app build

Exit code 0 means every step passed. See "Testing" in README.md for what this
does not cover.
#>
param([switch]$App)

# Swift and Gradle write notes to stderr; only their exit codes decide.
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
$windows = $env:OS -eq 'Windows_NT'
$results = @()

function Step([string]$Name, [string]$Folder, [scriptblock]$Run) {
    Write-Host "`n== $Name"
    $clock = [Diagnostics.Stopwatch]::StartNew()
    Push-Location (Join-Path $root $Folder)
    $global:LASTEXITCODE = 1
    try { & $Run | Out-Host; $ok = $LASTEXITCODE -eq 0 }
    catch { Write-Host $_; $ok = $false }
    finally { Pop-Location }
    $script:results += [pscustomobject]@{
        Step = $Name; Passed = $ok; Seconds = [int]$clock.Elapsed.TotalSeconds
    }
}

if ($windows -and -not $env:JAVA_HOME -and -not (Get-Command java -ErrorAction SilentlyContinue)) {
    $jdk = Get-ChildItem "$env:ProgramFiles\Eclipse Adoptium\jdk-*" -ErrorAction SilentlyContinue |
        Select-Object -Last 1
    if ($jdk) { $env:JAVA_HOME = $jdk.FullName }
    else { Write-Host 'No JDK found: set JAVA_HOME to a JDK 17 or newer.' }
}
if ($windows -and -not $env:ANDROID_HOME -and (Test-Path "$env:LOCALAPPDATA\Android\Sdk")) {
    $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
}
$gradle = if ($windows) { '.\gradlew.bat' } else { './gradlew' }

$python = Get-Command python, python3 -ErrorAction SilentlyContinue | Select-Object -First 1
if ($python) {
    Step 'Generated files' '.' {
        & $python.Source 'tools/generate_catalog.py' '--check'
        if ($LASTEXITCODE -eq 0) { & $python.Source 'android/tools/sync_android_assets.py' '--check' }
    }
}
Step 'Swift shared tests (AurumCore)' 'Packages/AurumCore' { swift test }
# --rerun: a cached pass must not stand in for a real run.
Step 'Kotlin shared tests (android/core)' 'android' {
    & $gradle ':core:test' '--rerun' '-Paurum.includeApp=false' '--console=plain'
}
if ($App) {
    # Checked above, where Python is available.
    Step 'Android app build' 'android' {
        & $gradle ':app:assembleDebug' '-Paurum.includeApp=true' '-Paurum.skipAssetCheck' '--console=plain'
    }
}

Write-Host "`n== Result"
foreach ($r in $results) {
    $word = if ($r.Passed) { 'PASS' } else { 'FAIL' }
    Write-Host ("{0}  {1}  ({2} s)" -f $word, $r.Step, $r.Seconds)
}
if (-not $python) { Write-Host 'SKIP  Generated files  (needs Python)' }
if (-not $App) { Write-Host 'SKIP  Android app build  (add -App)' }
Write-Host 'NOT TESTED  iOS app and its screens (needs a Mac)'
if ($results | Where-Object { -not $_.Passed }) { exit 1 }
exit 0
