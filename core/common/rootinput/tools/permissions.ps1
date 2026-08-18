# Grants the permissions the app needs on the emulator, without hunting through
# the Android settings screens.
#
#   & ".\core\common\rootinput\tools\permissions.ps1"
#
# Screen capture cannot be granted this way: Android asks for it with a dialog at
# the moment a scenario starts, and it has to be accepted there.
#
param(
    [string] $Device = "",
    [string] $Adb = "",
    [string] $Package = ""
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

    foreach ($line in (& $AdbPath devices)) {
        if ($line -match "^(\S+)\s+device$") { return $Matches[1] }
    }

    throw "No device attached, start the emulator first"
}

$adbPath = Find-Adb
$deviceId = Find-Device -AdbPath $adbPath

if ($Package -eq "") {
    $Package = (& $adbPath -s $deviceId shell pm list packages |
        Where-Object { $_ -match "clicker" } |
        ForEach-Object { $_ -replace "^package:", "" } |
        Select-Object -First 1)
}
if ($null -eq $Package -or $Package -eq "") { throw "App not installed, run deploy.ps1 first" }
$Package = $Package.Trim()

Write-Host "device  : $deviceId"
Write-Host "package : $Package"

Write-Host ""
Write-Host "--- draw over other apps ---"
& $adbPath -s $deviceId shell appops set $Package SYSTEM_ALERT_WINDOW allow
Write-Host "granted"

# The accessibility service class is obfuscated at build time, so it is read back
# from the package rather than hardcoded.
Write-Host ""
Write-Host "--- accessibility service ---"
$dump = & $adbPath -s $deviceId shell dumpsys package $Package
$component = $null
$inAccessibilitySection = $false
foreach ($line in $dump) {
    if ($line -match "android\.accessibilityservice\.AccessibilityService:") {
        $inAccessibilitySection = $true
        continue
    }
    if ($inAccessibilitySection) {
        if ($line -match "($([regex]::Escape($Package))/\S+)") {
            $component = $Matches[1]
            break
        }
        if ($line -match "^\s*\S+:\s*$") { $inAccessibilitySection = $false }
    }
}

if ($null -eq $component) {
    Write-Host "Could not find the service component. Enable it by hand:"
    Write-Host "  emulator Settings -> Accessibility -> the app -> On"
} else {
    Write-Host "component: $component"
    & $adbPath -s $deviceId shell settings put secure enabled_accessibility_services $component
    & $adbPath -s $deviceId shell settings put secure accessibility_enabled 1
    Write-Host "enabled"
}

Write-Host ""
Write-Host "Left to do by hand, inside the emulator:"
Write-Host "  - accept the screen capture dialog when a scenario starts"
Write-Host "  - app Settings: check that 'Native touch injection' is on"
