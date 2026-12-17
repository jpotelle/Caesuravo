#Requires -Version 7.0
<#
.SYNOPSIS
  Build and verify the three Caesuravo APKs. No installation or publication.
.DESCRIPTION
  By default use the existing PKCS12 key and 1Password CLI. Alternatively pass
  -KeystoreProperties with an external Gradle signing properties file.
  -ExpectedCertificate pins the SHA-256 of a known installation.
  -VerifyOnly checks an existing release directory against this checkout and
  a required certificate pin without running Gradle or accessing a key.
#>
[CmdletBinding(DefaultParameterSetName='Vault')]
param(
    [Parameter(ParameterSetName='File',Mandatory)][string]$KeystoreProperties,
    [Parameter(ParameterSetName='Vault')][string]$PasswordReference = 'op://Private/Caesuravo Release Signing/password',
    [ValidatePattern('^[0-9a-fA-F]{64}$')][string]$ExpectedCertificate,
    [Parameter(ParameterSetName='Verify',Mandatory)][ValidateNotNullOrEmpty()][string]$VerifyOnly,
    [Parameter(ParameterSetName='File')][Parameter(ParameterSetName='Vault')][string]$OutputDir = (Join-Path $HOME 'CaesuravoReleases'),
    [Parameter(ParameterSetName='File')][Parameter(ParameterSetName='Vault')][switch]$SkipTests
)
$ProjectRoot = Split-Path $PSScriptRoot -Parent
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$OutputDir = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputDir)
if ($KeystoreProperties) {
    $KeystoreProperties = (Resolve-Path -LiteralPath $KeystoreProperties).ProviderPath
    if (!(Test-Path -LiteralPath $KeystoreProperties -PathType Leaf) -or
        $KeystoreProperties.StartsWith($ProjectRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Use a signing properties file outside the repository.'
    }
}
$wrapper = Join-Path $ProjectRoot 'gradle/wrapper/gradle-wrapper.jar'
$appConfig = Join-Path $ProjectRoot 'app/build.gradle.kts'
if (!(Test-Path -LiteralPath $wrapper) -or !(Test-Path -LiteralPath $appConfig) -or
    !(Select-String -LiteralPath $appConfig -Quiet -Pattern 'applicationId\s*=\s*"com\.kt\.caesuravo"')) {
    throw 'Run tools/release.ps1 from a complete Caesuravo checkout. The Gradle wrapper or app configuration is missing or invalid.'
}
$keystore = Join-Path $HOME '.android/keystores/Caesuravo.p12'
if (!$VerifyOnly -and !$KeystoreProperties -and !(Test-Path -LiteralPath $keystore -PathType Leaf)) { throw "Missing signing key at $keystore" }
$jbr = if ($IsWindows) { Join-Path $env:ProgramFiles 'Android/Android Studio/jbr' } else { $env:JAVA_HOME }
$ext = if ($IsWindows) { '.exe' } else { '' }
$java = Join-Path $jbr "bin/java$ext"
$keytool = Join-Path $jbr "bin/keytool$ext"
if (!(Test-Path $java) -or (!$VerifyOnly -and !(Test-Path $keytool))) { throw "Missing Java tools under $jbr" }

$sdk = $env:ANDROID_HOME
$localProps = Join-Path $ProjectRoot 'local.properties'
if (Test-Path -LiteralPath $localProps) {
    $line = Get-Content -LiteralPath $localProps | Where-Object { $_ -match '^\s*sdk\.dir\s*=' } | Select-Object -First 1
    if ($line) { $sdk = ($line -split '=',2)[1].Trim().Replace('\:',':').Replace('\\','\').Replace('\ ',' ') }
}
if (!$sdk -and $IsWindows) { $sdk = Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
if (!$sdk) { throw 'Android SDK not found. Set ANDROID_HOME.' }
$tools = Get-ChildItem -LiteralPath (Join-Path $sdk 'build-tools') -Directory |
    Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' -and
        (Test-Path (Join-Path $_.FullName 'lib/apksigner.jar')) -and
        (Test-Path (Join-Path $_.FullName "aapt2$ext")) -and
        (Test-Path (Join-Path $_.FullName "zipalign$ext")) } |
    Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
if (!$tools) { throw 'Install Android SDK Build-Tools in Android Studio.' }
$apksigner = Join-Path $tools.FullName 'lib/apksigner.jar'
$aapt = Join-Path $tools.FullName "aapt2$ext"

$props = @{}
Get-Content (Join-Path $ProjectRoot 'gradle.properties') | Where-Object { $_ -match '^\s*caesuravo\.version\w+\s*=' } | ForEach-Object {
    $k, $v = $_ -split '=', 2; $props[$k.Trim()] = $v.Trim()
}
$name = $props['caesuravo.versionName']; $code = [int]$props['caesuravo.versionCode']
if (-not $name -or $code -lt 1) { throw 'gradle.properties needs caesuravo.versionName and caesuravo.versionCode.' }
if ($name -notmatch '^\d+\.\d+\.\d+$') { throw "versionName '$name' must look like 1.2.3." }

$abis = [ordered]@{ 'arm64-v8a' = 'arm64-v8a'; 'x86_64' = 'x86_64'; 'universal' = 'arm64-v8a x86_64' }
$zipalign = Join-Path $tools.FullName "zipalign$ext"
function Confirm-CaesuravoApks([string]$Directory, [string]$Pin) {
    $expected = $Pin
    $hashes = foreach ($abi in $abis.Keys) {
        $file = "app-$abi-release.apk"
        $apk = Join-Path $Directory $file
        $details = & $java '--enable-native-access=ALL-UNNAMED' -jar $apksigner verify --print-certs $apk
        if ($LASTEXITCODE -ne 0) { throw "APK signature verification failed for $file" }
        $signers = @($details | ForEach-Object {
            if ($_ -match '^.*?Signer.*?certificate SHA-256 digest:\s*([0-9a-f]{64})\s*$') { $Matches[1] }
        } | Sort-Object -Unique)
        if ($signers.Count -ne 1 -or ($expected -and $signers[0] -ne $expected)) {
            throw "Wrong or ambiguous signing certificate for $file"
        }
        $expected = $signers[0]
        $info = & $aapt dump badging $apk
        if ($LASTEXITCODE -ne 0) { throw "Cannot read metadata for $file" }
        $version = [regex]::Escape($name)
        $native = (($info -match '^native-code:') -replace "^native-code:\s*|'", '') -split '\s+'
        if (!($info -match "^package: name='com\.kt\.caesuravo' versionCode='$code' versionName='$version'") -or
            ($info -match '^application-(debuggable|testOnly)') -or
            (($native | Sort-Object) -join ' ').Trim() -ne $abis[$abi]) {
            throw "Unexpected package, version, build type or CPU architecture in $file"
        }
        & $zipalign -c -P 16 4 $apk | Out-Host
        if ($LASTEXITCODE -ne 0) { throw "ZIP alignment check failed for $file" }
        "{0}  {1}" -f (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant(), $file
    }
    [pscustomobject]@{ Hashes = $hashes; Certificate = $expected }
}

if ($VerifyOnly) {
    if (!$ExpectedCertificate) { throw 'Verification requires -ExpectedCertificate from a trusted previous build.' }
    $directory = (Resolve-Path -LiteralPath $VerifyOnly).ProviderPath
    $manifest = Get-Content -LiteralPath (Join-Path $directory 'SHA256SUMS.txt') -Encoding ascii
    $checked = Confirm-CaesuravoApks $directory $ExpectedCertificate
    # Compare only the three known filenames. Never treat paths supplied by a manifest as input files.
    if (($manifest -join "`n") -cne ($checked.Hashes -join "`n")) {
        throw 'SHA256SUMS.txt differs from the verified APKs.'
    }
    Write-Host "Verified existing release $name ($code) in $directory"
    Write-Host "Signing certificate SHA-256  $($checked.Certificate)"
    return
}

$dirty = git -C $ProjectRoot status --porcelain
if ($dirty) { Write-Warning "Working tree has uncommitted changes:`n$($dirty -join "`n")" }
$tag = "v$name"
if (git -C $ProjectRoot tag --list $tag) {
    $tagged = [int](git -C $ProjectRoot show "${tag}:gradle.properties" | Select-String 'caesuravo\.versionCode=(\d+)').Matches.Groups[1].Value
    if ($tagged -ne $code) { throw "Tag $tag exists with versionCode $tagged, current is $code." }
}

# Only pass the password to these two child processes. Do not pass 1Password
# session tokens to the project or put the password into files or arguments.
function Invoke-SigningTool([string]$Program, [string[]]$ToolArgs) {
    $start = [System.Diagnostics.ProcessStartInfo]::new()
    $start.UseShellExecute = $false
    $start.FileName = $Program
    $start.WorkingDirectory = $ProjectRoot
    foreach ($arg in $ToolArgs) { $start.ArgumentList.Add($arg) }
    foreach ($name in @($start.Environment.Keys)) {
        if ($name -like 'OP_*') { [void]$start.Environment.Remove($name) }
    }
    [void]$start.Environment.Remove('CAESURAVO_RELEASE_PASSWORD')
    if ($password) { $start.Environment['CAESURAVO_RELEASE_PASSWORD'] = $password }
    $start.Environment['ANDROID_HOME'] = $sdk
    $proc = [System.Diagnostics.Process]::Start($start)
    try {
        $proc.WaitForExit()
        if ($proc.ExitCode -ne 0) { throw "Signing step failed with exit code $($proc.ExitCode). See the error above." }
    } finally { $proc.Dispose() }
}


$gradle = @('-jar',$wrapper,'--no-daemon','--no-configuration-cache','--console=plain')
$password = $null
$expected = $ExpectedCertificate
if (!$SkipTests) {
    Invoke-SigningTool $java ($gradle + @('testDebugUnitTest','--continue'))
}

if ($KeystoreProperties) {
    Invoke-SigningTool $java ($gradle + @("-PVAYANA_KEYSTORE_PROPERTIES=$KeystoreProperties",':app:assembleRelease'))
} else {
    $work = Join-Path ([IO.Path]::GetTempPath()) ("caesuravo-" + [guid]::NewGuid().ToString('N'))
    [void][IO.Directory]::CreateDirectory($work)
    try {
        $cert = Join-Path $work 'public.cer'
        $props = Join-Path $work 'signing.properties'
        $init = Join-Path $work 'signing.init.gradle'
        # java.util.Properties uses Latin-1. Escape non-ASCII Windows account names.
        $storePath = [regex]::Replace($keystore.Replace('\','/'), '[^ -~]', {
            param($match)
            '\u{0:x4}' -f [int][char]$match.Value
        })
        @(
            "storeFile=$storePath"
            'keyAlias=caesuravo'
            'storeType=PKCS12'
        ) | Set-Content -LiteralPath $props -Encoding ascii
        @'
    gradle.beforeProject { p ->
        if (p.path == ':app') {
            p.pluginManager.withPlugin('com.android.application') {
                p.extensions.getByName('androidComponents').finalizeDsl { dsl ->
                    def release = dsl.signingConfigs.getByName('release')
                    def pass = System.getenv('CAESURAVO_RELEASE_PASSWORD')
                    if (!pass) throw new GradleException('Missing signing password')
                    release.storePassword = pass
                    release.keyPassword = pass
                }
            }
        }
    }
'@ | Set-Content -LiteralPath $init -Encoding ascii
        Write-Host "Checking the Caesuravo key for $ProjectRoot"
        $password = & op read $PasswordReference
        if ($LASTEXITCODE -ne 0 -or $password -isnot [string] -or !$password) {
            throw 'Cannot read the Caesuravo password. Check op whoami and sign in again if needed.'
        }
        Invoke-SigningTool $keytool @('-exportcert','-keystore',$keystore,'-storetype','PKCS12',
            '-alias','caesuravo','-storepass:env','CAESURAVO_RELEASE_PASSWORD','-file',$cert)
        $expected = (Get-FileHash -LiteralPath $cert -Algorithm SHA256).Hash
        if ($ExpectedCertificate -and $ExpectedCertificate -ne $expected) {
            throw 'The local key does not match the requested upgrade certificate.'
        }
        Write-Host 'Building the release APKs...'
        Invoke-SigningTool $java ($gradle + @("-PVAYANA_KEYSTORE_PROPERTIES=$props",'--init-script',$init,':app:assembleRelease'))
    } finally {
        $password = $null
        Remove-Item -LiteralPath $work -Recurse -Force
    }
}

$source = Join-Path $ProjectRoot 'app/build/outputs/apk/release'
$stage = Join-Path $OutputDir ('.partial-' + [guid]::NewGuid().ToString('N'))
[void][IO.Directory]::CreateDirectory($stage)
try {
    foreach ($abi in $abis.Keys) {
        $file = "app-$abi-release.apk"
        Copy-Item -LiteralPath (Join-Path $source $file) -Destination (Join-Path $stage $file) -ErrorAction Stop
    }
    $checked = Confirm-CaesuravoApks $stage $expected
    $expected = $checked.Certificate
    $hashes = $checked.Hashes
    $hashes | Set-Content -LiteralPath (Join-Path $stage 'SHA256SUMS.txt') -Encoding ascii
    $out = Join-Path $OutputDir "$name ($code)"
    if (Test-Path -LiteralPath $out) {
        $out += ' ' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff')
    }
    [IO.Directory]::Move($stage, $out)
    Write-Host "Verified release $name ($code) in $out"
    Write-Host "Signing certificate SHA-256  $expected"
} finally {
    if (Test-Path -LiteralPath $stage) { Remove-Item -LiteralPath $stage -Recurse -Force }
}
