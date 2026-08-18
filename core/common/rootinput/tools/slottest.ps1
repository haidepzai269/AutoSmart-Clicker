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
    Answers one question: does ABS_MT_SLOT reach the input reader on this device?

    The daemon writes two contacts on two slots and, while they are still down,
    `dumpsys input` is dumped. Its TouchInputMapper section reports the pointer
    count as the input reader understands it, after the slots have been
    demultiplexed -- the layer a getevent capture cannot reach, and the reason
    the earlier "ABS_MT_SLOT never came through" reading proves nothing either
    way: the input core consumes that event by design and regenerates it.

    Two earlier approaches were dropped rather than patched:
      - counting crosshairs by eye made a person the instrument;
      - the pointer location overlay does not exist on LDPlayer, where
        `settings put system pointer_location 1` sticks but no window appears.

    A single contact is injected first as a control, so "one pointer" cannot be
    confused with "nothing was injected".
#>

param(
    [string] $AdbPath,
    [string] $Serial
)

$ErrorActionPreference = 'Stop'

# Raw touchscreen coordinates, not display pixels: the daemon writes to the node
# directly and the Kotlin scaling is not in the loop. Range on LDPlayer 9 is
# 0..959 by 0..539.
$FirstContact  = '300 200'
$SecondContact = '640 380'

# Comfortably under the daemon's own 10 s idle watchdog, which would otherwise
# lift the contacts before the dump and confound the result.
$HoldSeconds = 6

$RemoteDir = '/data/local/tmp'


function Resolve-Adb {
    param([string] $Preferred)

    if ($Preferred) {
        if (-not (Test-Path $Preferred)) { throw "No adb at $Preferred" }
        return (Resolve-Path $Preferred).Path
    }

    $onPath = Get-Command adb -ErrorAction SilentlyContinue
    if ($onPath) { return $onPath.Source }

    # The SDK build comes before the one bundled with the emulator: the bundled
    # one is usually older, and an older client silently kills a newer server.
    $candidates = @(
        (Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'),
        (Join-Path $env:USERPROFILE 'AppData\Local\Android\Sdk\platform-tools\adb.exe'),
        'C:\LDPlayer\LDPlayer9\adb.exe'
    )
    foreach ($candidate in $candidates) {
        if (Test-Path $candidate) { return $candidate }
    }

    throw 'adb not found. Pass its full path: .\slottest.ps1 -AdbPath "C:\path\to\adb.exe"'
}

function Invoke-Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]] $Arguments)

    $full = if ($script:Serial) { @('-s', $script:Serial) + $Arguments } else { $Arguments }

    # adb reports progress on stderr even when it succeeds, and redirecting that
    # into the stream turns every push into a terminating error under
    # ErrorActionPreference Stop. The exit code is the only honest signal here.
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { $output = & $script:Adb @full } finally { $ErrorActionPreference = $previous }

    if ($LASTEXITCODE -ne 0) { throw "adb $($full -join ' ') failed with exit $LASTEXITCODE" }
    return $output
}

<#
    One emulator shows up twice: once as the console port it was started on, once
    as the adb port we just connected to, which is the console port plus one.
    Both entries are the same machine and either serial reaches it.
#>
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

# The device shell reads these, so they need LF endings and no BOM whatever the
# host would write by default.
function Write-UnixFile {
    param([string] $Path, [string] $Content)
    [IO.File]::WriteAllText($Path, $Content + "`n", (New-Object Text.UTF8Encoding $false))
}

<#
    Everything the device runs is pushed as a file rather than quoted inline.
    Three layers re-parse an inline command -- PowerShell, adb, then su -- and
    each strips a level of quoting, which is what once left `chmod` with no
    arguments at all.
#>
function New-InjectionScript {
    param([string] $Name, [string] $Commands, [string] $Dump)

    Write-UnixFile -Path (Join-Path $staging $Name) -Content @"
(printf '$Commands'; sleep $HoldSeconds) | $RemoteDir/evdevd &
sleep 2
dumpsys input > $RemoteDir/$Dump 2>&1
wait
"@
}

function Invoke-Injection {
    param([string] $RemoteScript)
    # Single quotes only: PowerShell strips double quotes on the way to a native
    # executable, which is what left su holding a command with no arguments.
    Invoke-Adb shell "su -c '/system/bin/sh $RemoteScript'" | Write-Host
}

# The dump is thousands of lines; only the reader's own view of how many
# contacts it is tracking matters here.
function Show-PointerCounts {
    param([string] $Label, [string] $Path)

    # Only the touchscreen matters; the virtual device reports a permanent zero
    # and would read as a contradiction next to it.
    $device = ''
    $lines = @(Get-Content $Path | ForEach-Object {
        if ($_ -match '^  Device \d+: (.+)$') { $device = $Matches[1] }
        if ($device -eq 'input' -and $_ -match 'Last Raw Touch|^\s+\[\d\]: id=') { $_.Trim() }
    })

    Write-Host ""
    Write-Host "-- $Label" -ForegroundColor Cyan
    if ($lines.Count -eq 0) {
        Write-Host '  no pointer state in the dump' -ForegroundColor Red
    } else {
        # isHovering tells a tracked contact apart from a touching one: a pointer
        # carrying no pressure is followed by the reader and ignored by the app.
        $lines | ForEach-Object { Write-Host "  $_" }
    }
}


$script:Adb = Resolve-Adb -Preferred $AdbPath
Write-Host "adb=$script:Adb" -ForegroundColor DarkGray

Write-Host '== device' -ForegroundColor Cyan
# Both calls go straight to the binary: neither takes a -s, and one of them is
# what discovers the serial in the first place.
& $script:Adb connect 127.0.0.1:5555 | Out-Null

$attached = @((& $script:Adb devices) -split "`n" |
    Where-Object { $_ -match "`tdevice$" } |
    ForEach-Object { ($_ -split "`t")[0].Trim() })
if ($attached.Count -eq 0) {
    throw 'No device. Start LDPlayer, then retry; another instance may be on 5556 or 5557.'
}

if (-not $script:Serial) {
    # Wrapped at the call site: a single element comes back unwrapped as a string,
    # and indexing a string yields its first character rather than the serial.
    $unique = @(Merge-DuplicateEmulator -Serials $attached)
    if ($unique.Count -gt 1) {
        throw "Several devices attached, pick one with -Serial:`n$($unique -join "`n")"
    }
    $script:Serial = $unique[0]
}
Write-Host "serial=$script:Serial"

$abi = (Invoke-Adb shell getprop ro.product.cpu.abi).Trim()
Write-Host "abi=$abi"

$objDir = Join-Path $PSScriptRoot '..\build\intermediates\cxx\Debug'
$binary = Get-ChildItem -Path $objDir -Recurse -Filter 'libevdevd.so' -ErrorAction SilentlyContinue |
    Where-Object { $_.DirectoryName -like "*\$abi" } |
    Select-Object -First 1
if ($null -eq $binary) {
    throw "No libevdevd.so built for $abi. Run: .\gradlew :core:common:rootinput:assembleFDroidDebug"
}

$rootCheck = (Invoke-Adb shell 'su -c id').Trim()
Write-Host $rootCheck
if ($rootCheck -notmatch 'uid=0') { throw "No root on this device: $rootCheck" }

Write-Host '== deploy' -ForegroundColor Cyan
$staging = Join-Path ([IO.Path]::GetTempPath()) 'slottest'
New-Item -ItemType Directory -Force -Path $staging | Out-Null
$outDir = Join-Path $PSScriptRoot 'slottest-out'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

# `s` makes the daemon answer, it does not release: the contacts stay down until
# stdin closes, which is what the trailing sleep holds open.
New-InjectionScript -Name 'control.sh' -Dump 'slot_control.txt' -Commands "b\nd 0 0 $FirstContact -1\ns\n"
New-InjectionScript -Name 'test.sh' -Dump 'slot_test.txt' -Commands "b\nd 0 0 $FirstContact -1\nd 100000 1 $SecondContact -1\ns\n"
# Same two contacts, but both carrying ABS_MT_PRESSURE. Without it the reader
# tracks the second contact and marks it hovering, which no application sees as
# a touch. The driver caps pressure at 2.
New-InjectionScript -Name 'pressure.sh' -Dump 'slot_pressure.txt' -Commands "b\nd 0 0 $FirstContact 2\nd 100000 1 $SecondContact 2\ns\n"
# A held contact on its own slot, then a two stroke batch on the slots a
# dispatched gesture uses, all through one daemon as the app would. Three
# pointers means a lane can hold the screen while the ordered loop keeps
# injecting; fewer means the two have to take turns.
New-InjectionScript -Name 'coexist.sh' -Dump 'slot_coexist.txt' -Commands "b\nd 0 10 480 270 2\nd 500000 0 $FirstContact 2\nd 100000 1 $SecondContact 2\ns\n"

Invoke-Adb push $binary.FullName "$RemoteDir/evdevd" | Out-Null
Invoke-Adb push (Join-Path $staging 'control.sh') "$RemoteDir/slot_control.sh" | Out-Null
Invoke-Adb push (Join-Path $staging 'test.sh') "$RemoteDir/slot_test.sh" | Out-Null
Invoke-Adb push (Join-Path $staging 'pressure.sh') "$RemoteDir/slot_pressure.sh" | Out-Null
Invoke-Adb push (Join-Path $staging 'coexist.sh') "$RemoteDir/slot_coexist.sh" | Out-Null
# No su here: /data/local/tmp belongs to the shell user, and the quoting su would
# have needed is exactly what broke.
Invoke-Adb shell chmod 755 "$RemoteDir/evdevd" | Out-Null
Write-Host 'binary and scripts deployed'

Write-Host ''
Write-Host '== CONTROL: one contact' -ForegroundColor Yellow
Invoke-Injection "$RemoteDir/slot_control.sh"
Invoke-Adb pull "$RemoteDir/slot_control.txt" (Join-Path $outDir 'slot_control.txt') | Out-Null

Write-Host ''
Write-Host '== TEST: two contacts, slot 0 and slot 1' -ForegroundColor Yellow
Invoke-Injection "$RemoteDir/slot_test.sh"
Invoke-Adb pull "$RemoteDir/slot_test.txt" (Join-Path $outDir 'slot_test.txt') | Out-Null

Write-Host ''
Write-Host '== PRESSURE: two contacts, both with ABS_MT_PRESSURE' -ForegroundColor Yellow
Invoke-Injection "$RemoteDir/slot_pressure.sh"
Invoke-Adb pull "$RemoteDir/slot_pressure.txt" (Join-Path $outDir 'slot_pressure.txt') | Out-Null

Write-Host ''
Write-Host '== COEXIST: one held contact plus a two stroke batch' -ForegroundColor Yellow
Invoke-Injection "$RemoteDir/slot_coexist.sh"
Invoke-Adb pull "$RemoteDir/slot_coexist.txt" (Join-Path $outDir 'slot_coexist.txt') | Out-Null

Show-PointerCounts -Label 'CONTROL (expect one pointer)' -Path (Join-Path $outDir 'slot_control.txt')
Show-PointerCounts -Label 'TEST (two pointers, no pressure)' -Path (Join-Path $outDir 'slot_test.txt')
Show-PointerCounts -Label 'PRESSURE (two pointers, both touching?)' -Path (Join-Path $outDir 'slot_pressure.txt')
Show-PointerCounts -Label 'COEXIST (expect three, none hovering)' -Path (Join-Path $outDir 'slot_coexist.txt')

Write-Host ''
Write-Host '== CAPTURED' -ForegroundColor Cyan
Get-ChildItem $outDir -Filter '*.txt' | ForEach-Object {
    Write-Host "$($_.FullName)  ($($_.Length) bytes)"
}
