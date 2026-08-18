# Pushes the evdevd daemon to a running emulator, runs its self test and prints
# the injected event stream, so it can be compared with a capture of a real user
# click. Run it from the repository root:
#
#   & ".\core\common\rootinput\tools\selftest.ps1"
#
param(
    [string] $Device = "",
    [string] $Adb = "",
    [string] $Node = "/dev/input/event2"
)

$ErrorActionPreference = "Stop"

function Find-Adb {
    if ($Adb -ne "") { return $Adb }

    $candidates = @(
        "C:\LDPlayer\LDPlayer9\adb.exe",
        "C:\LDPlayer\LDPlayer64\adb.exe",
        "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    )
    foreach ($candidate in $candidates) {
        if (Test-Path $candidate) { return $candidate }
    }

    throw "adb.exe not found, pass it with -Adb"
}

function Find-Device {
    param([string] $AdbPath)

    if ($Device -ne "") { return $Device }

    $lines = & $AdbPath devices
    foreach ($line in $lines) {
        if ($line -match "^(\S+)\s+device$") { return $Matches[1] }
    }

    throw "No device attached, start the emulator first"
}

$adbPath = Find-Adb
$deviceId = Find-Device -AdbPath $adbPath
Write-Host "adb    : $adbPath"
Write-Host "device : $deviceId"

$abi = (& $adbPath -s $deviceId shell getprop ro.product.cpu.abi).Trim()
Write-Host "abi    : $abi"

$stripped = "core\common\rootinput\build\intermediates\stripped_native_libs"
$binary = "$stripped\fDroidDebug\stripFDroidDebugDebugSymbols\out\lib\$abi\libevdevd.so"
if (-not (Test-Path $binary)) {
    throw "Missing $binary - run: .\gradlew.bat :core:common:rootinput:assembleFDroidDebug"
}

$script = "core\common\rootinput\tools\selftest.sh"

Write-Host ""
Write-Host "--- pushing ---"
& $adbPath -s $deviceId push $binary /data/local/tmp/evdevd
& $adbPath -s $deviceId push $script /data/local/tmp/selftest.sh
# The whole su command must reach the device shell as a single quoted string,
# otherwise su reads the extra words as the user to switch to.
& $adbPath -s $deviceId shell "su -c 'chmod 755 /data/local/tmp/evdevd /data/local/tmp/selftest.sh'"

Write-Host ""
Write-Host "--- running self test on $Node ---"
# -t forces a pty, without which getevent block buffers its output and nothing
# shows up until it reaches its event count.
& $adbPath -s $deviceId shell -t "su -c '/data/local/tmp/selftest.sh $Node'"
