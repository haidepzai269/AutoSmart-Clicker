# Copyright (C) 2026 Kevin Buzeau
#
# This program is free software: you can redistribute it and/or modify
# it under the terms of the GNU General Public License as published by
# the Free Software Foundation, either version 3 of the License, or
# (at your option) any later version.
#
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
# GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License
# along with this program.  If not, see <http://www.gnu.org/licenses/>.

<#
    The slot test came back with two identical screenshots and no crosshair in
    either, including the single contact control. That rules nothing in: the
    overlay may be off, screencap may not see it, or the injection may never
    reach the input reader.

    This separates them using a touch nobody can doubt -- a real mouse press --
    so the overlay and the capture are tested without the daemon in the loop.

    The overlay is left ON, so it can be looked at directly afterwards.
#>

param(
    [string] $AdbPath,
    [string] $Serial,
    # Seconds to hold the mouse down before the screenshot is taken.
    [int] $HoldSeconds = 5
)

$ErrorActionPreference = 'Stop'

function Resolve-Adb {
    param([string] $Preferred)

    if ($Preferred) {
        if (-not (Test-Path $Preferred)) { throw "No adb at $Preferred" }
        return (Resolve-Path $Preferred).Path
    }

    $onPath = Get-Command adb -ErrorAction SilentlyContinue
    if ($onPath) { return $onPath.Source }

    $candidates = @(
        (Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'),
        (Join-Path $env:USERPROFILE 'AppData\Local\Android\Sdk\platform-tools\adb.exe'),
        'C:\LDPlayer\LDPlayer9\adb.exe'
    )
    foreach ($candidate in $candidates) {
        if (Test-Path $candidate) { return $candidate }
    }

    throw 'adb not found. Pass its full path with -AdbPath.'
}

function Invoke-Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]] $Arguments)

    $full = if ($script:Serial) { @('-s', $script:Serial) + $Arguments } else { $Arguments }

    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { $output = & $script:Adb @full } finally { $ErrorActionPreference = $previous }

    if ($LASTEXITCODE -ne 0) { throw "adb $($full -join ' ') failed with exit $LASTEXITCODE" }
    return $output
}

function Merge-DuplicateEmulator {
    param([string[]] $Serials)

    $consolePorts = @{}
    foreach ($serial in $Serials) {
        if ($serial -match '^emulator-(\d+)$') { $consolePorts[[int]$Matches[1]] = $serial }
    }
    return @($Serials | Where-Object {
        -not ($_ -match '^127\.0\.0\.1:(\d+)$' -and $consolePorts.ContainsKey([int]$Matches[1] - 1))
    })
}

$script:Adb = Resolve-Adb -Preferred $AdbPath
& $script:Adb connect 127.0.0.1:5555 | Out-Null

$attached = @((& $script:Adb devices) -split "`n" |
    Where-Object { $_ -match "`tdevice$" } |
    ForEach-Object { ($_ -split "`t")[0].Trim() })
if ($attached.Count -eq 0) { throw 'No device.' }

if (-not $script:Serial) {
    $unique = @(Merge-DuplicateEmulator -Serials $attached)
    if ($unique.Count -gt 1) { throw "Several devices, pick one with -Serial:`n$($unique -join "`n")" }
    $script:Serial = $unique[0]
}
Write-Host "serial=$script:Serial"

Write-Host '== overlay' -ForegroundColor Cyan
Invoke-Adb shell settings put system pointer_location 1 | Out-Null
$readBack = (Invoke-Adb shell 'settings get system pointer_location').Trim()
Write-Host "settings system pointer_location = $readBack"
if ($readBack -ne '1') {
    Write-Host 'The setting did not stick. That alone explains the blank captures.' -ForegroundColor Red
}

# If the window is not listed, the overlay is genuinely absent rather than merely
# invisible to screencap, and the two failures need different fixes.
$windows = (Invoke-Adb shell dumpsys window windows) -join "`n"
$hasPointerWindow = $windows -match 'PointerLocation'
Write-Host "PointerLocation window present: $hasPointerWindow"

$outDir = Join-Path $PSScriptRoot 'slottest-out'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$shot = Join-Path $outDir 'overlay_mouse.png'

Write-Host ''
Write-Host '== real touch' -ForegroundColor Yellow
Write-Host 'Put the mouse over the LDPlayer window, PRESS AND HOLD the left button,'
Write-Host "and keep holding. The screenshot is taken $HoldSeconds seconds after you press Enter."
Read-Host 'Press Enter, then hold the mouse down'

Start-Sleep -Seconds $HoldSeconds
Invoke-Adb shell screencap -p /data/local/tmp/overlay_mouse.png | Out-Null
Invoke-Adb pull /data/local/tmp/overlay_mouse.png $shot | Out-Null

Write-Host ''
Write-Host "captured: $shot" -ForegroundColor Green
Write-Host 'The overlay is left ON so it can be inspected directly.'
Write-Host 'Turn it off later with: adb shell settings put system pointer_location 0'
