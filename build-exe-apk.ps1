[CmdletBinding()]
param(
    [ValidateSet('x64')][string]$Architecture = 'x64',
    [string]$Version = '',
    [string]$OutputDir = (Join-Path $PSScriptRoot 'dist'),
    [string]$Cache = (Join-Path $env:LOCALAPPDATA 'TailRemoteBuild'),
    [string]$JavaHome = '',
    [string]$AndroidSdk = '',
    [switch]$SkipWindows,
    [switch]$SkipAndroid
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot

function Resolve-ReleaseVersion {
    param([string]$Requested)
    $value = ($Requested -replace '^[vV]', '').Trim()
    if ($value) { return $value }
    $changelog = Join-Path $root 'CHANGELOG.md'
    if (Test-Path -LiteralPath $changelog) {
        $match = [regex]::Match((Get-Content -Raw -LiteralPath $changelog), '(?m)^##\s+v?(\d+\.\d+\.\d+)')
        if ($match.Success) { return $match.Groups[1].Value }
    }
    throw 'Could not determine version from CHANGELOG.md. Pass -Version explicitly.'
}

function Resolve-VersionCode {
    param([string]$Name)
    $match = [regex]::Match($Name, '(\d+)\.(\d+)\.(\d+)')
    if (-not $match.Success) { return 1 }
    return [int]$match.Groups[1].Value * 10000 + [int]$match.Groups[2].Value * 100 + [int]$match.Groups[3].Value
}

function Add-ToPath {
    param([string]$Directory, [switch]$Append)
    if (-not $Directory -or -not (Test-Path -LiteralPath $Directory)) { return }
    $parts = $env:PATH -split ';'
    if ($parts -contains $Directory) { return }
    if ($Append) { $env:PATH = "$env:PATH;$Directory" } else { $env:PATH = "$Directory;$env:PATH" }
}

function Resolve-WindowsToolchain {
    if (-not (Get-Command cmake.exe -ErrorAction SilentlyContinue)) {
        $cmakeCandidates = @()
        $vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio\Installer\vswhere.exe'
        if (Test-Path -LiteralPath $vswhere) {
            $installations = & $vswhere -all -products * -property installationPath 2>$null
            foreach ($installation in $installations) {
                $cmakeCandidates += (Join-Path $installation 'Common7\IDE\CommonExtensions\Microsoft\CMake\CMake\bin')
            }
        }
        $cmakeCandidates += @(
            (Join-Path $env:ProgramFiles 'CMake\bin'),
            (Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio\2022\BuildTools\Common7\IDE\CommonExtensions\Microsoft\CMake\CMake\bin')
        )
        foreach ($candidate in $cmakeCandidates) {
            if (Test-Path -LiteralPath (Join-Path $candidate 'cmake.exe')) {
                Add-ToPath $candidate
                break
            }
        }
        if (-not (Get-Command cmake.exe -ErrorAction SilentlyContinue)) {
            throw 'cmake.exe not found. Install Visual Studio 2022 C++ Build Tools (with CMake) or CMake 3.24+.'
        }
    }

    # Windows bsdtar.exe needs bzip2.exe on PATH to unpack the Mbed TLS .tar.bz2 archive.
    if (-not (Get-Command bzip2.exe -ErrorAction SilentlyContinue)) {
        foreach ($candidate in @(
            (Join-Path $env:ProgramFiles 'Git\usr\bin'),
            (Join-Path $env:ProgramFiles 'Git\mingw64\bin'),
            'C:\msys64\usr\bin',
            'C:\msys64\mingw64\bin'
        )) {
            if (Test-Path -LiteralPath (Join-Path $candidate 'bzip2.exe')) {
                Add-ToPath $candidate -Append
                break
            }
        }
    }
}

function Test-JavaHome {
    param([string]$Directory)
    if (-not $Directory) { return $false }
    $java = Join-Path $Directory 'bin\java.exe'
    if (-not (Test-Path -LiteralPath $java)) { return $false }
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $java -version 2>&1 | Out-String
    } finally {
        $ErrorActionPreference = $previous
    }
    $match = [regex]::Match($output, 'version\s+"(\d+)')
    if (-not $match.Success) { return $false }
    return ([int]$match.Groups[1].Value -ge 17)
}

function Resolve-AndroidToolchain {
    if ($JavaHome) {
        if (Test-JavaHome $JavaHome) {
            $script:JavaHome = $JavaHome
        } else {
            Write-Warning "Java at '$JavaHome' is missing or older than 17; searching for JDK 17+."
            $script:JavaHome = ''
        }
    }
    if (-not $script:JavaHome) {
        $javaCandidates = @()
        if ($env:JAVA_HOME) { $javaCandidates += $env:JAVA_HOME }
        $javaCandidates += @(
            (Join-Path $env:USERPROFILE 'android-toolchain\jdk'),
            (Join-Path $env:LOCALAPPDATA 'Programs\Android Studio\jbr'),
            (Join-Path $env:ProgramFiles 'Android\Android Studio\jbr'),
            (Join-Path $env:ProgramFiles 'Java\jdk-17'),
            (Join-Path $env:ProgramFiles 'Eclipse Adoptium\jdk-17')
        )
        foreach ($candidate in $javaCandidates) {
            if (Test-JavaHome $candidate) {
                $script:JavaHome = $candidate
                break
            }
        }
    }
    if (-not (Test-JavaHome $script:JavaHome)) {
        throw 'JDK 17+ not found. Set JAVA_HOME or pass -JavaHome pointing to a JDK 17 installation.'
    }

    if ($AndroidSdk) {
        $script:AndroidSdk = $AndroidSdk
    } else {
        $localProps = Join-Path $root 'android\local.properties'
        if (Test-Path -LiteralPath $localProps) {
            $line = Get-Content -LiteralPath $localProps | Where-Object { $_ -match '^\s*sdk\.dir\s*=' } | Select-Object -First 1
            if ($line) {
                $script:AndroidSdk = ($line -replace '^\s*sdk\.dir\s*=', '').Trim() -replace '\\\\', '\'
            }
        }
        if (-not $script:AndroidSdk -and $env:ANDROID_HOME -and (Test-Path -LiteralPath $env:ANDROID_HOME)) {
            $script:AndroidSdk = $env:ANDROID_HOME
        }
        if (-not $script:AndroidSdk -and $env:ANDROID_SDK_ROOT -and (Test-Path -LiteralPath $env:ANDROID_SDK_ROOT)) {
            $script:AndroidSdk = $env:ANDROID_SDK_ROOT
        }
        if (-not $script:AndroidSdk) {
            foreach ($candidate in @(
                (Join-Path $env:USERPROFILE 'android-toolchain\sdk'),
                (Join-Path $env:LOCALAPPDATA 'Android\Sdk')
            )) {
                if ($candidate -and (Test-Path -LiteralPath $candidate)) {
                    $script:AndroidSdk = $candidate
                    break
                }
            }
        }
    }
    if (-not $script:AndroidSdk -or -not (Test-Path -LiteralPath $script:AndroidSdk)) {
        throw 'Android SDK not found. Set ANDROID_HOME, create android\local.properties, or pass -AndroidSdk.'
    }
    if (-not (Test-Path -LiteralPath (Join-Path $script:AndroidSdk 'platforms\android-35'))) {
        throw "Android SDK at '$($script:AndroidSdk)' is missing platforms\android-35."
    }
}

$Version = Resolve-ReleaseVersion $Version
$VersionCode = Resolve-VersionCode $Version

New-Item -ItemType Directory -Force $OutputDir | Out-Null
$OutputDir = (Resolve-Path -LiteralPath $OutputDir).Path
New-Item -ItemType Directory -Force $Cache | Out-Null
$Cache = (Resolve-Path -LiteralPath $Cache).Path

Write-Host "TailRemote build script: version $Version (versionCode $VersionCode)"

if (-not $SkipWindows) {
    Write-Host ''
    Write-Host '=== Windows host (x64) ==='
    Resolve-WindowsToolchain
    & "$root\windows\build.ps1" -Architecture $Architecture -Version $Version -Cache $Cache | Out-Host
    if ($LASTEXITCODE -ne 0) { throw 'Windows build failed.' }
    & "$root\windows\release.ps1" -Architecture $Architecture -Version $Version -Cache $Cache -OutputDir $OutputDir -SkipBuild | Out-Host
    if ($LASTEXITCODE -ne 0) { throw 'Windows packaging failed.' }
}

if (-not $SkipAndroid) {
    Write-Host ''
    Write-Host '=== Android APK ==='
    Resolve-AndroidToolchain
    $env:JAVA_HOME = $script:JavaHome
    $env:ANDROID_HOME = $script:AndroidSdk
    $env:ANDROID_SDK_ROOT = $script:AndroidSdk
    Push-Location (Join-Path $root 'android')
    try {
        & .\gradlew.bat assembleDebug assembleRelease --console=plain `
            "-Ptailremote.versionName=$Version" "-Ptailremote.versionCode=$VersionCode"
        if ($LASTEXITCODE -ne 0) { throw 'Android Gradle build failed.' }
    } finally {
        Pop-Location
    }

    $debugApk = Join-Path $root 'android\app\build\outputs\apk\debug\app-debug.apk'
    $releaseApk = Join-Path $root 'android\app\build\outputs\apk\release\app-release-unsigned.apk'
    $debugDst = Join-Path $OutputDir "TailRemote-$Version-android-debug.apk"
    $releaseDst = Join-Path $OutputDir "TailRemote-$Version-android-release-unsigned.apk"
    Copy-Item -LiteralPath $debugApk -Destination $debugDst -Force
    Copy-Item -LiteralPath $releaseApk -Destination $releaseDst -Force
    Write-Host "Android debug APK: $debugDst"
    Write-Host "Android release APK (unsigned): $releaseDst"
}

Write-Host ''
Write-Host '=== Artifacts ==='
Get-ChildItem -LiteralPath $OutputDir -File | Where-Object { $_.Name -match "^TailRemote-$([regex]::Escape($Version))-" } |
    Sort-Object Name |
    ForEach-Object { Write-Host ("  {0} ({1:N0} bytes)" -f $_.FullName, $_.Length) }
