# Puts libVLC (64-bit) into resources\windows\vlc, so that the installer includes it.
#   vlc-bundle.ps1             copies it from the VLC installed on this PC
#   vlc-bundle.ps1 -Download   downloads the pinned official build and checks its SHA-256
# vlc-cache-gen.exe comes along so that the package build can create the plugin cache.
# The licence of VLC (COPYING.txt), the notice of this app and the GPLv3 text are copied along.
param(
    [string]$Vlc = "C:\Program Files\VideoLAN\VLC",
    [switch]$Download
)
$ErrorActionPreference = "Stop"
$version = "3.0.24"
$sha256 = "fcf30850371ad10c9373cc4f0f4501e7dee49e3e9ae9f20c72fb2661a1ca6323"
$dest = Join-Path $PSScriptRoot "..\resources\windows\vlc"

if ($Download) {
    $work = Join-Path $PSScriptRoot "..\build\vlc"
    $zip = Join-Path $work "vlc-$version-win64.zip"
    New-Item -ItemType Directory -Force $work | Out-Null
    if (-not (Test-Path $zip)) {
        $ProgressPreference = "SilentlyContinue"
        Invoke-WebRequest -UseBasicParsing "https://download.videolan.org/pub/videolan/vlc/$version/win64/vlc-$version-win64.zip" -OutFile $zip
    }
    $actual = (Get-FileHash -Algorithm SHA256 $zip).Hash.ToLowerInvariant()
    if ($actual -ne $sha256) {
        Remove-Item $zip
        throw "SHA-256 of the VLC download is $actual, expected $sha256"
    }
    Expand-Archive $zip -DestinationPath $work -Force
    $Vlc = Join-Path $work "vlc-$version"
}

if (-not (Test-Path (Join-Path $Vlc "libvlc.dll"))) { throw "libvlc.dll not found under $Vlc" }
New-Item -ItemType Directory -Force $dest | Out-Null
Copy-Item (Join-Path $Vlc "libvlc.dll"), (Join-Path $Vlc "libvlccore.dll"), (Join-Path $Vlc "COPYING.txt"), (Join-Path $Vlc "vlc-cache-gen.exe") $dest -Force
Copy-Item (Join-Path $PSScriptRoot "..\packaging\NOTICE.txt"), (Join-Path $PSScriptRoot "..\packaging\COPYING-GPLv3.txt") (Split-Path $dest) -Force
robocopy (Join-Path $Vlc "plugins") (Join-Path $dest "plugins") /MIR /NFL /NDL /NJH /NJS /NP | Out-Null
if ($LASTEXITCODE -ge 8) { throw "robocopy error $LASTEXITCODE" }
# robocopy reports copied files with exit code 1.
$global:LASTEXITCODE = 0
"libVLC copied to $dest"
