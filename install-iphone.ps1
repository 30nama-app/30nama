# Install or renew 30nama on an iPhone or iPad from a Windows computer.
#   irm https://raw.githubusercontent.com/30nama-app/30nama/main/install-iphone.ps1 | iex
# With options, download the file first:  .\install-iphone.ps1 -Check | -Ipa FILE | -SignOut
param([switch]$Check, [string]$Ipa = '', [switch]$SignOut)

function Install-Nama {
    param([bool]$Check, [string]$Ipa, [bool]$SignOut)
    $ErrorActionPreference = 'Stop'
    $ProgressPreference = 'SilentlyContinue'
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12

    $repo = if ($env:NAMA_REPO) { $env:NAMA_REPO } else { '30nama-app/30nama' }
    $appFile = '30nama-ios-unsigned.ipa'
    $help = "https://github.com/$repo/blob/main/docs/INSTALL-IPHONE.md#errors"
    $toolVersion = 'v2.7.3'
    $toolUrl = "https://github.com/claration/Impactor/releases/download/$toolVersion"
    $cache = Join-Path $env:LOCALAPPDATA '30nama-installer'
    # The signing tool keeps its Apple session and signing key here, apart from any other copy of it.
    $config = Join-Path $cache 'config'
    New-Item -ItemType Directory -Force -Path $config | Out-Null

    function Get-Sha([string]$path) { (Get-FileHash -Algorithm SHA256 -LiteralPath $path).Hash.ToLowerInvariant() }
    function Test-Sha([string]$path, [string]$sha) { (Test-Path -LiteralPath $path) -and ((Get-Sha $path) -eq $sha) }

    $arch = if ($env:PROCESSOR_ARCHITEW6432) { $env:PROCESSOR_ARCHITEW6432 } else { $env:PROCESSOR_ARCHITECTURE }
    switch ($arch) {
        'AMD64' { $toolName = 'plumesign-windows-x86_64.exe'; $toolSha = '94664749fbbceb9a16bf89583f473dafb9b35c8d058a9d8665dc963b3453c6fc' }
        'ARM64' { $toolName = 'plumesign-windows-arm64.exe'; $toolSha = 'cb137127c3c4f1f5b43340bdf3976b5f5d581017152d7c218953e0575f2ec0c0' }
        'x86'   { $toolName = 'plumesign-windows-x86.exe'; $toolSha = 'e0ed0fd796650d824d3fe21924982a2ba79c0307922f07b71d75cb8abfec70a4' }
        default { throw "This computer is not supported ($arch)." }
    }
    $tool = Join-Path $cache "$toolVersion-$toolName"

    Write-Host "`n== Getting ready"
    if (-not (Test-Sha $tool $toolSha)) {
        Write-Host 'Downloading the signing tool (about 10 MB)...'
        Invoke-WebRequest -UseBasicParsing -Uri "$toolUrl/$toolName" -OutFile "$tool.part"
        if (-not (Test-Sha "$tool.part" $toolSha)) { throw 'The signing tool does not match its known fingerprint. Nothing was run.' }
        Move-Item -Force -LiteralPath "$tool.part" -Destination $tool
    }
    Write-Host 'Signing tool: ready'

    # The tool stores its data under APPDATA and logs to the error stream, so both are set only around each call.
    function Invoke-Tool([string[]]$toolArgs, [bool]$capture) {
        $oldData = $env:APPDATA; $oldLog = $env:RUST_LOG; $oldPref = $ErrorActionPreference
        try {
            $env:APPDATA = $config; $env:RUST_LOG = 'plumesign=info,plume_utils=info,plume_core=warn'; $ErrorActionPreference = 'Continue'
            if ($capture) { return (& $tool @toolArgs 2>&1 | Out-String) }
            & $tool @toolArgs | Out-Host
        } finally { $env:APPDATA = $oldData; $env:RUST_LOG = $oldLog; $ErrorActionPreference = $oldPref }
    }
    function Test-SignedIn { (Invoke-Tool @('account', 'list') $true).Contains('(selected)') }

    if ($SignOut) {
        if (Test-SignedIn) { Invoke-Tool @('account', 'logout') $false } else { Write-Host 'No Apple session is saved.' }
        return
    }

    if ($Ipa) {
        if (-not (Test-Path -LiteralPath $Ipa)) { throw "No such file: $Ipa" }
        $Ipa = (Resolve-Path -LiteralPath $Ipa).Path
    } else {
        $base = "https://github.com/$repo/releases/latest/download"
        $Ipa = Join-Path $cache $appFile
        $shaFile = "$Ipa.sha256"
        Invoke-WebRequest -UseBasicParsing -Uri "$base/$appFile.sha256" -OutFile $shaFile
        $expected = ((Get-Content -Raw -LiteralPath $shaFile).Trim() -split '\s+')[0]
        if ($expected -notmatch '^[0-9a-f]{64}$') { throw 'The published app fingerprint is not readable.' }
        if (-not (Test-Sha $Ipa $expected)) {
            Write-Host 'Downloading 30nama (about 50 MB)...'
            Invoke-WebRequest -UseBasicParsing -Uri "$base/$appFile" -OutFile "$Ipa.part"
            if (-not (Test-Sha "$Ipa.part" $expected)) { throw 'The app download is damaged. Run the command again.' }
            Move-Item -Force -LiteralPath "$Ipa.part" -Destination $Ipa
        }
    }
    Write-Host 'App: ready'

    if (-not (Get-Service -Name 'Apple Mobile Device Service' -ErrorAction SilentlyContinue)) {
        Write-Host 'Note: the Apple device driver was not found. Install iTunes from https://support.apple.com/en-us/106372, then plug the phone in again.'
    }
    if ($Check) {
        if (Test-SignedIn) { Write-Host 'Apple ID: signed in' } else { Write-Host 'Apple ID: not signed in yet' }
        Write-Host 'Check finished. Nothing was signed or installed.'
        return
    }

    if (-not ('NamaConsole' -as [type])) {
        Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class NamaConsole {
    [DllImport("kernel32.dll", SetLastError = true)] static extern IntPtr GetStdHandle(int id);
    [DllImport("kernel32.dll", SetLastError = true)] static extern bool GetConsoleMode(IntPtr h, out uint mode);
    [DllImport("kernel32.dll", SetLastError = true)] static extern bool SetConsoleMode(IntPtr h, uint mode);
    public static bool Echo(bool on) {
        IntPtr h = GetStdHandle(-10); uint mode;
        if (!GetConsoleMode(h, out mode)) return false;
        return SetConsoleMode(h, on ? (mode | 4u) : (mode & ~4u));
    }
}
'@
    }

    function Invoke-SignIn {
        Write-Host "`n== Sign in with an Apple ID"
        Write-Host 'Your normal Apple ID works. Use a different one only if you make apps yourself or pay for'
        Write-Host 'an Apple developer account, or already install apps from outside the App Store. Otherwise'
        Write-Host 'this tool may cancel the certificates of those other apps, and they would stop opening.'
        Write-Host ''
        Write-Host 'The password goes to the open-source signing tool, which signs in to Apple. This script never sees it.'
        Write-Host 'The tool also asks a public helper server (mac-ani.jkcoxson.com) for device data that Apple requires.'
        if ((Read-Host 'Type yes to continue') -ne 'yes') { throw 'Not confirmed.' }
        $email = Read-Host 'Apple ID email'
        if (-not $email) { throw 'No email given.' }
        Write-Host 'Type the password, press Enter, then type the 6-digit code and press Enter.'
        Write-Host 'Nothing appears while you type. That is normal.'
        if (-not [NamaConsole]::Echo($false)) { throw 'Run this in a normal PowerShell window, so the password can be hidden.' }
        try { Invoke-Tool @('account', 'login', '-u', $email) $false } finally { [void][NamaConsole]::Echo($true) }
        if (-not (Test-SignedIn)) { throw 'Apple did not accept the sign-in. Run the command again.' }
    }
    function Invoke-Install {
        Invoke-Tool @('sign', '--package', $Ipa, '--apple-id', '--register-and-install') $false
        return ($LASTEXITCODE -eq 0)
    }

    [void](Read-Host "`nPlug in the iPhone or iPad with a cable, unlock it, tap Trust, then press Enter")
    if (-not (Test-SignedIn)) { Invoke-SignIn }

    Write-Host "`n== Signing and installing"
    Write-Host 'If a list of devices appears, choose yours and press Enter. Keep the phone unlocked.'
    if (-not (Invoke-Install)) {
        Write-Host "`nThat did not work. A saved Apple session expires after a while, so signing in again often fixes it."
        if ((Read-Host 'Sign in again and retry? (yes/no)') -notmatch '^[yY]') { throw "Not installed. Known errors: $help" }
        Invoke-SignIn
        if (-not (Invoke-Install)) { throw "Not installed. Known errors: $help" }
    }

    Write-Host "`n== Installed"
    Write-Host 'First time only, on the iPhone:'
    Write-Host '  1. Settings > Privacy & Security > Developer Mode > on, then restart.'
    Write-Host '  2. Settings > General > VPN & Device Management > your Apple ID > Trust.'
    Write-Host 'With a free Apple ID the app opens for 7 days. Run the same command again to renew it.'
    Write-Host 'Do not delete the app first: renewing over it keeps your 30nama login and downloads.'
}

try { Install-Nama -Check $Check.IsPresent -Ipa $Ipa -SignOut $SignOut.IsPresent }
catch { Write-Host "`nStopped: $($_.Exception.Message)" -ForegroundColor Red }
