# Builds the debug apk, installs it on the running emulator and launches it.
#
#   & ".\core\common\rootinput\tools\deploy.ps1"
#   & ".\core\common\rootinput\tools\deploy.ps1" -SkipBuild        # reinstall only
#   & ".\core\common\rootinput\tools\deploy.ps1" -Watch            # then tail the logs
#
# The f-droid debug application id can be randomized by the obfuscation plugin,
# so the package is read back from the device rather than hardcoded.
#
param(
    [switch] $SkipBuild,
    [switch] $Watch,
    [string] $Device = "",
    [string] $Adb = ""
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

if (-not $SkipBuild) {
    Write-Host "--- building ---"
    & ".\gradlew.bat" :smartautoclicker:assembleFDroidDebug --console=plain

    if ($LASTEXITCODE -ne 0) {
        # Windows keeps handles on freshly written jars, usually a leftover gradle
        # daemon or a virus scanner, and the build dies on a locked classes.jar.
        # Clearing the daemons and the locked folder fixes it; one retry is enough.
        Write-Host ""
        Write-Host "--- build failed, clearing daemons and locked outputs, retrying once ---"
        & ".\gradlew.bat" --stop | Out-Null
        Start-Sleep -Seconds 3

        $locked = "core\common\rootinput\build\intermediates\runtime_library_classes_jar"
        if (Test-Path $locked) {
            try { Remove-Item -Recurse -Force $locked } catch { Write-Host "Could not remove $locked" }
        }

        & ".\gradlew.bat" :smartautoclicker:assembleFDroidDebug --console=plain
        if ($LASTEXITCODE -ne 0) { throw "Build failed twice, see the output above" }
    }
}

$apk = Get-ChildItem "smartautoclicker\build\outputs\apk\fDroid\debug\*.apk" |
    Sort-Object LastWriteTime -Descending |
    Select-Object -First 1
if ($null -eq $apk) { throw "No apk found, build first" }

$adbPath = Find-Adb
$deviceId = Find-Device -AdbPath $adbPath

Write-Host ""
Write-Host "--- installing $($apk.Name) ($([int]($apk.Length / 1MB)) MB) on $deviceId ---"
& $adbPath -s $deviceId install -r -t $apk.FullName

$package = (& $adbPath -s $deviceId shell pm list packages |
    Where-Object { $_ -match "clicker" } |
    ForEach-Object { $_ -replace "^package:", "" } |
    Select-Object -First 1)
if ($null -eq $package) { throw "Installed, but no matching package found on the device" }
$package = $package.Trim()

Write-Host ""
Write-Host "--- launching $package ---"
& $adbPath -s $deviceId shell monkey -p $package -c android.intent.category.LAUNCHER 1

Write-Host ""
Write-Host "Next, inside the emulator:"
Write-Host "  1. grant the accessibility service, the overlay permission and screen capture"
Write-Host "  2. Settings -> 'Native touch injection' must be on (it is by default)"
Write-Host "  3. run a scenario with a click on it"
Write-Host ""
Write-Host "The root backend logs its startup. To watch it:"
Write-Host "  & '.\core\common\rootinput\tools\deploy.ps1' -SkipBuild -Watch"

if ($Watch) {
    Write-Host ""
    Write-Host "--- logs (Ctrl+C to stop) ---"
    & $adbPath -s $deviceId logcat -c
    & $adbPath -s $deviceId logcat -s EvdevDaemon:V RootShell:V RootInputBackend:V ServiceActionExecutor:V
}
