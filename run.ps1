<#
.SYNOPSIS
    Builds and runs CleanLanka MAS without requiring JAVA_HOME to be set on the machine.

.DESCRIPTION
    Finds a JDK 25 (or newer) installation automatically, sets JAVA_HOME and PATH for this
    PowerShell process only (nothing is changed permanently), then calls the Gradle wrapper.

    JDK search order:
      1. -JdkPath parameter
      2. existing JAVA_HOME (if it is JDK 25+)
      3. Windows registry (JavaSoft, Eclipse Adoptium, Eclipse Foundation, Microsoft, Azul, BellSoft)
      4. common install folders (Program Files, %LOCALAPPDATA%\Programs, %USERPROFILE%\.jdks)
      5. java.exe on PATH

.PARAMETER Task
    run       open the JavaFX dashboard (default)
    build     compile and run all tests
    test      run the tests only
    headless  one headless simulation; options via -AppArgs (e.g. "--preset C")
    compare   paired experiments; default "--compare all", or pass -AppArgs
    selftest  scripted GUI exercise (report in build\ui-selftest)
    verify    two-agent MaDKit messaging check
    dist      build a stand-alone launcher in build\install\cleanlanka-mas
    jdk       only show which JDK would be used

.EXAMPLE
    .\run.ps1
.EXAMPLE
    .\run.ps1 headless -AppArgs "--preset C --seed 7"
.EXAMPLE
    .\run.ps1 compare -AppArgs "--compare SENSITIVITY"
.EXAMPLE
    .\run.ps1 run -JdkPath "D:\tools\jdk-25"
#>
[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [ValidateSet('run', 'build', 'test', 'headless', 'compare', 'selftest', 'verify', 'dist', 'jdk')]
    [string]$Task = 'run',

    [string]$AppArgs = '',

    [string]$JdkPath = '',

    [int]$MinVersion = 25
)

$ErrorActionPreference = 'Stop'

function Get-JdkMajorVersion([string]$jdkHome) {
    # Reads the JDK's "release" file (JAVA_VERSION="25.0.5"); returns 0 if not a usable JDK.
    if ([string]::IsNullOrWhiteSpace($jdkHome)) { return 0 }
    $java = Join-Path $jdkHome 'bin\java.exe'
    $release = Join-Path $jdkHome 'release'
    if (-not (Test-Path -LiteralPath $java) -or -not (Test-Path -LiteralPath $release)) { return 0 }
    $line = Select-String -LiteralPath $release -Pattern '^JAVA_VERSION="?([0-9]+)' -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if ($null -eq $line) { return 0 }
    $major = [int]$line.Matches[0].Groups[1].Value
    if ($major -eq 1) { return 8 }   # "1.8.0" style
    return $major
}

function Get-JdkCandidates {
    $list = New-Object System.Collections.Generic.List[string]

    if ($env:JAVA_HOME) { $list.Add($env:JAVA_HOME) }

    # Registry entries written by JDK installers
    $regRoots = @(
        'HKLM:\SOFTWARE\JavaSoft\JDK',
        'HKLM:\SOFTWARE\Eclipse Adoptium\JDK',
        'HKLM:\SOFTWARE\Eclipse Foundation\JDK',
        'HKLM:\SOFTWARE\Microsoft\JDK',
        'HKLM:\SOFTWARE\Azul Systems\Zulu',
        'HKLM:\SOFTWARE\BellSoft\Liberica',
        'HKCU:\SOFTWARE\JavaSoft\JDK',
        'HKCU:\SOFTWARE\Eclipse Adoptium\JDK',
        'HKCU:\SOFTWARE\Eclipse Foundation\JDK'
    )
    foreach ($root in $regRoots) {
        if (-not (Test-Path $root)) { continue }
        Get-ChildItem -Path $root -Recurse -ErrorAction SilentlyContinue | ForEach-Object {
            $props = Get-ItemProperty -Path $_.PSPath -ErrorAction SilentlyContinue
            foreach ($name in @('JavaHome', 'Path', 'InstallationPath')) {
                if ($props -and $props.PSObject.Properties[$name]) {
                    $list.Add([string]$props.$name)
                }
            }
        }
    }

    # Common installation folders
    $parents = @(
        (Join-Path $env:LOCALAPPDATA 'Programs\Eclipse Adoptium'),
        (Join-Path $env:LOCALAPPDATA 'Programs\Java'),
        (Join-Path $env:LOCALAPPDATA 'Programs\Microsoft'),
        (Join-Path $env:USERPROFILE '.jdks')
    )
    foreach ($pf in @($env:ProgramFiles, ${env:ProgramFiles(x86)}, $env:ProgramW6432)) {
        if ($pf) {
            foreach ($vendor in @('Eclipse Adoptium', 'Java', 'Microsoft', 'Zulu', 'Amazon Corretto', 'BellSoft',
                    'OpenJDK', 'Eclipse Foundation', 'SapMachine\JDK', 'Semeru')) {
                $parents += (Join-Path $pf $vendor)
            }
        }
    }
    foreach ($p in $parents) {
        if (Test-Path -LiteralPath $p) {
            Get-ChildItem -LiteralPath $p -Directory -ErrorAction SilentlyContinue | ForEach-Object {
                $list.Add($_.FullName)
            }
        }
    }

    # java.exe on PATH
    $cmd = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($cmd) { $list.Add((Split-Path (Split-Path $cmd.Source -Parent) -Parent)) }

    return $list | Where-Object { $_ } | Select-Object -Unique
}

function Find-Jdk {
    if ($JdkPath) {
        $v = Get-JdkMajorVersion $JdkPath
        if ($v -ge $MinVersion) { return $JdkPath }
        throw "The folder given with -JdkPath is not a JDK $MinVersion+ (detected version: $v): $JdkPath"
    }
    $best = $null
    $bestVersion = 0
    foreach ($c in Get-JdkCandidates) {
        $v = Get-JdkMajorVersion $c
        if ($v -ge $MinVersion -and $v -gt $bestVersion) {
            $best = $c
            $bestVersion = $v
        }
    }
    return $best
}

# ---------------------------------------------------------------------------- main

Set-Location -LiteralPath $PSScriptRoot

$jdk = Find-Jdk
if (-not $jdk) {
    Write-Host ""
    Write-Host "No JDK $MinVersion or newer was found." -ForegroundColor Red
    Write-Host "Install one (for example Eclipse Temurin 25 from https://adoptium.net) and run this script again,"
    Write-Host "or point to it explicitly:   .\run.ps1 -JdkPath 'C:\path\to\jdk-25'"
    exit 1
}

# Process-local environment only: the machine/user JAVA_HOME is not modified.
$env:JAVA_HOME = (Resolve-Path -LiteralPath $jdk).Path
$env:Path = (Join-Path $env:JAVA_HOME 'bin') + ';' + $env:Path

Write-Host "Using JDK $(Get-JdkMajorVersion $env:JAVA_HOME): $env:JAVA_HOME" -ForegroundColor Cyan
if ($Task -eq 'jdk') { exit 0 }

$gradle = Join-Path $PSScriptRoot 'gradlew.bat'
switch ($Task) {
    'run'      { $gradleArgs = @('run') }
    'build'    { $gradleArgs = @('build') }
    'test'     { $gradleArgs = @('test') }
    'headless' { $gradleArgs = @('runHeadless'); if ($AppArgs) { $gradleArgs += "--args=$AppArgs" } }
    'compare'  {
        if (-not $AppArgs) { $AppArgs = '--compare all' }
        $gradleArgs = @('runHeadless', "--args=$AppArgs")
    }
    'selftest' { $gradleArgs = @('uiSelfTest') }
    'verify'   { $gradleArgs = @('verifyMessaging') }
    'dist'     { $gradleArgs = @('installDist') }
}

Write-Host "> gradlew.bat $($gradleArgs -join ' ')" -ForegroundColor DarkGray
& $gradle @gradleArgs
$code = $LASTEXITCODE

if ($code -eq 0) {
    switch ($Task) {
        'test'     { Write-Host "Test report: build\reports\tests\test\index.html" -ForegroundColor Green }
        'build'    { Write-Host "Build OK. Test report: build\reports\tests\test\index.html" -ForegroundColor Green }
        'selftest' { Write-Host "GUI self-test report: build\ui-selftest\ui-selftest-report.txt" -ForegroundColor Green }
        'dist'     { Write-Host "Launcher: build\install\cleanlanka-mas\bin\cleanlanka-mas.bat (needs JAVA_HOME or use run.ps1)" -ForegroundColor Green }
        { $_ -in @('headless', 'compare') } { Write-Host "Results exported under: runs\" -ForegroundColor Green }
    }
}
exit $code
