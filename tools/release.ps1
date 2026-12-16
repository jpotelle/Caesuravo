#Requires -Version 7
<#
.SYNOPSIS
  Builds, verifies and collects signed Caesuravo release APKs. Never publishes anything.
.DESCRIPTION
  Version comes from gradle.properties (caesuravo.versionName / caesuravo.versionCode); bump both first.
  The keystore properties file stays outside the repository (see README "Release signing").
  -ExpectedPackageName guards against building the wrong app. -SkipTests skips the unit suite.
.EXAMPLE
  pwsh tools\release.ps1 -KeystoreProperties D:\keys\caesuravo.properties
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$KeystoreProperties,
    [string]$OutputDir = (Join-Path $env:USERPROFILE 'CaesuravoReleases'),
    [switch]$SkipTests
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root

if (-not (Test-Path -LiteralPath $KeystoreProperties)) { throw "Keystore properties not found: $KeystoreProperties" }
$KeystoreProperties = (Resolve-Path -LiteralPath $KeystoreProperties).Path
if ($KeystoreProperties.StartsWith($root, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Keep the keystore properties outside the repository.'
}

$props = @{}
Get-Content gradle.properties | Where-Object { $_ -match '^\s*caesuravo\.version\w+\s*=' } | ForEach-Object {
    $k, $v = $_ -split '=', 2; $props[$k.Trim()] = $v.Trim()
}
$name = $props['caesuravo.versionName']; $code = [int]$props['caesuravo.versionCode']
if (-not $name -or $code -lt 1) { throw 'gradle.properties needs caesuravo.versionName and caesuravo.versionCode.' }
if ($name -notmatch '^\d+\.\d+\.\d+$') { throw "versionName '$name' must look like 1.2.3." }

$dirty = git status --porcelain
if ($dirty) { Write-Warning "Working tree has uncommitted changes:`n$($dirty -join "`n")" }
$tag = "v$name"
if (git tag --list $tag) {
    $tagged = [int](git show "${tag}:gradle.properties" | Select-String 'caesuravo\.versionCode=(\d+)').Matches.Groups[1].Value
    if ($tagged -ne $code) { throw "Tag $tag exists with versionCode $tagged, current is $code." }
}

if (-not $SkipTests) {
    & .\gradlew.bat --quiet testDebugUnitTest --continue
    if ($LASTEXITCODE) { throw 'Unit tests failed; no release built.' }
}
& .\gradlew.bat --quiet :app:assembleRelease "-PVAYANA_KEYSTORE_PROPERTIES=$KeystoreProperties"
if ($LASTEXITCODE) { throw 'Release build failed.' }

$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$tools = Get-ChildItem (Join-Path $sdk 'build-tools') -Directory | Sort-Object { [version]($_.Name -replace '[^\d.].*$') } | Select-Object -Last 1
$apksigner = Join-Path $tools.FullName 'apksigner.bat'
$aapt2 = Join-Path $tools.FullName 'aapt2.exe'

$out = Join-Path $OutputDir "$name ($code)"
New-Item -ItemType Directory -Force $out | Out-Null
$certs = @{}
foreach ($apk in Get-ChildItem app\build\outputs\apk\release\*.apk) {
    $verify = (& $apksigner verify --verbose --print-certs $apk.FullName 2>&1 | Out-String)
    if ($verify -notmatch 'Verifies') { throw "Signature verification failed: $($apk.Name)" }
    $badging = (& $aapt2 dump badging $apk.FullName | Select-String '^package:').Line
    if ($badging -notmatch "name='com\.kt\.caesuravo'" -or $badging -notmatch "versionCode='$code'" -or $badging -notmatch "versionName='$name'") {
        throw "Unexpected package or version in $($apk.Name): $badging"
    }
    $certs[$apk.Name] = ($verify -split "`n" | Select-String 'certificate SHA-256 digest').Line.Trim()
    Copy-Item $apk.FullName $out
}
if (($certs.Values | Sort-Object -Unique).Count -ne 1) { throw 'APKs were signed with different certificates.' }

Get-ChildItem $out -Filter *.apk | ForEach-Object {
    "{0}  {1}" -f (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower(), $_.Name
} | Set-Content (Join-Path $out 'SHA256SUMS.txt')
Write-Host "Release $name ($code) built and verified: $out"
Write-Host "Signing certificate: $($certs.Values | Select-Object -First 1)"
Write-Host "Install it over the existing app only if that certificate matches the one already installed."
