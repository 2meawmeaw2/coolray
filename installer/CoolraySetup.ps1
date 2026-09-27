#PS-BEGIN
# Coolray setup: the installer. build.sh wraps it in CoolraySetup.cmd, with the apps
# it installs appended as base64, so a Windows laptop needs nothing else but adb,
# which it fetches from Google once if missing. installer/README.md explains it all.
# Windows PowerShell 5.1: no ternary, no ??, no && here.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 2

$SetupVersion = '__VERSION__'   # stamped by build.sh
$SetupFile = $env:COOLRAY_SETUP_FILE

# ---------------------------------------------------------------- the car and what goes on it

$ModelKnown = 'IHU624G'
$Launcher = 'com.flyme.auto.launcher'
$LauncherKnown = '1.0.20250226G(72)'   # the card list in the overlay repeats this version's stock list
$Overlay = 'com.coolray.overlay.launcher.whitelist'
$Weather = 'com.flyme.auto.weather'
$SlotProvider = 'com.flyme.auto.weather/com.flyme.auto.weather.module.ipcservice.appwidget.OrdinaryAppWidgetProvider'
$SlotMarker = 'cockpit-top-'           # versionName prefix of our build in the weather slot

$Titles = @{
    'drive-card.apk'         = 'Gear and drive mode card'
    'cockpit.apk'            = 'Cockpit panel and its 8 home-screen cards'
    'weather-slot.apk'       = 'Cockpit top widget, in place of the weather tile'
    'launcher-whitelist.apk' = 'Card list for the home screen (launcher overlay)'
}

# ---------------------------------------------------------------- options

$Mode = 'install'; $Yes = $false; $Dry = $false
foreach ($a in (('' + $env:COOLRAY_SETUP_ARGS) -split '\s+')) {
    switch ($a.ToLower()) {
        ''         { }
        'install'  { $Mode = 'install' }
        'status'   { $Mode = 'status' }
        'rollback' { $Mode = 'rollback' }
        '-y'       { $Yes = $true }
        '-n'       { $Dry = $true }
        default    { Write-Host "Unknown option: $a  (use: install | status | rollback, -n dry run, -y no questions)"; exit 2 }
    }
}
# Developers only: accept any device (the laptop emulator) and skip the car checks.
$AnyDevice = ($env:COOLRAY_TEST_DEVICE -eq '1')

# Set by the steps below; strict mode wants every one set before it is read.
$script:LogPath = $null; $script:Adb = $null; $script:Serial = $null; $script:Model = $null
$script:HasFlyme = $false; $script:LauncherOk = $false; $script:failed = @()

# ---------------------------------------------------------------- output

function Section([string]$t) { Write-Host ''; Write-Host $t -ForegroundColor Cyan }
function Ok([string]$t)      { Write-Host "  [ok] $t" -ForegroundColor Green }
function Warn([string]$t)    { Write-Host "  [!]  $t" -ForegroundColor Yellow }
function Bad([string]$t)     { Write-Host "  [x]  $t" -ForegroundColor Red }
function Info([string]$t)    { Write-Host "       $t" }

function Finish([int]$code) {
    Write-Host ''
    if ($script:LogPath) { Write-Host "Log: $script:LogPath" }
    try { Stop-Transcript | Out-Null } catch { }
    exit $code
}

function Stop-Setup([string]$why) {
    Write-Host ''
    Write-Host "Stopped: $why" -ForegroundColor Red
    Finish 1
}

function Ask([string]$question) {
    if ($Yes -or $Dry) { return $true }
    $a = Read-Host "  $question [y/N]"
    return ($a -match '^[yY]')
}

# A change to the car goes through here, so -n can print it instead.
function Change([string]$what, [scriptblock]$do) {
    if ($Dry) { Write-Host "  [dry run] $what" -ForegroundColor DarkGray; return $true }
    return (& $do)
}

# ---------------------------------------------------------------- log

function Start-Log {
    $dirs = @()
    if ($SetupFile) { $dirs += (Join-Path (Split-Path -Parent $SetupFile) 'CoolraySetup-logs') }
    $dirs += (Join-Path $env:LOCALAPPDATA 'CoolraySetup\logs')
    foreach ($d in $dirs) {
        try {
            New-Item -ItemType Directory -Force -Path $d | Out-Null
            $p = Join-Path $d ((Get-Date -Format 'yyyy-MM-dd_HHmmss') + "_$Mode.log")
            Start-Transcript -Path $p | Out-Null
            $script:LogPath = $p
            return
        } catch { }
    }
}

# ---------------------------------------------------------------- the apps inside this file

function Expand-Payload {
    $dir = Join-Path $env:TEMP "CoolraySetup-$SetupVersion"
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $text = [IO.File]::ReadAllText($SetupFile)
    $at = $text.IndexOf([char]10 + '#' + 'PAYLOAD')
    if ($at -lt 0) { Stop-Setup 'this file has no apps inside: rebuild it with installer/build.sh' }
    $apps = @()
    $cur = $null
    $b64 = New-Object System.Text.StringBuilder
    foreach ($line in $text.Substring($at).Split([char]10)) {
        $l = $line.Trim()
        if ($l.StartsWith('#FILE ') -or $l -eq '#END') {
            if ($cur) {
                [IO.File]::WriteAllBytes($cur.Path, [Convert]::FromBase64String($b64.ToString()))
                $h = (Get-FileHash -Algorithm SHA256 -Path $cur.Path).Hash.ToLower()
                if ($h -ne $cur.Sha256) { Stop-Setup "$($cur.Name) inside this file is damaged (checksum). Get a fresh copy of CoolraySetup.cmd" }
                $apps += $cur
                [void]$b64.Clear()
            }
            if ($l -eq '#END') { break }
            $f = $l.Split(' ')
            $cur = [pscustomobject]@{
                Name = $f[1]; Package = $f[2]; VersionCode = [long]$f[3]; Sha256 = $f[4]
                Path = (Join-Path $dir $f[1]); Title = $Titles[$f[1]]
            }
        } elseif ($cur -and $l -and -not $l.StartsWith('#')) {
            [void]$b64.Append($l)
        }
    }
    return $apps
}

# ---------------------------------------------------------------- adb

function Find-Adb {
    $c = Get-Command adb.exe -ErrorAction SilentlyContinue
    if ($c) { return $c.Source }
    foreach ($p in @("$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe",
                     "$env:LOCALAPPDATA\CoolraySetup\platform-tools\adb.exe")) {
        if (Test-Path $p) { return $p }
    }
    return $null
}

function Get-Adb {
    $a = Find-Adb
    if ($a) { return $a }
    Warn "adb (Google's Android platform-tools) is not on this laptop."
    Info 'It is needed once. From Google, about 7 MB, under Google''s platform-tools terms:'
    Info 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip'
    if (-not (Ask 'Download it now? (internet needed for this step only)')) {
        Stop-Setup 'adb is needed: run again and answer y, or install Android platform-tools'
    }
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    $zip = Join-Path $env:TEMP 'coolray-platform-tools.zip'
    try {
        $ProgressPreference = 'SilentlyContinue'
        Invoke-WebRequest -UseBasicParsing -Uri 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' -OutFile $zip
        Expand-Archive -Force -Path $zip -DestinationPath (Join-Path $env:LOCALAPPDATA 'CoolraySetup')
    } catch {
        Stop-Setup "could not download adb: $($_.Exception.Message)"
    }
    $a = Find-Adb
    if (-not $a) { Stop-Setup 'adb did not unpack' }
    Ok "adb downloaded to $(Split-Path -Parent $a)"
    return $a
}

function Quote([string]$s) {
    if ($s -match '[\s"]') { return '"' + ($s -replace '"', '\"') + '"' }
    return $s
}

# Runs adb with pipes and a timeout. adb's server must already run (Start-AdbServer):
# a server started from here would inherit the pipes and the call would never end.
function Invoke-Adb([string[]]$argv, [int]$timeoutSec = 180) {
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $script:Adb
    $psi.Arguments = (($argv | ForEach-Object { Quote $_ }) -join ' ')
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.CreateNoWindow = $true
    $p = [Diagnostics.Process]::Start($psi)
    $out = $p.StandardOutput.ReadToEndAsync()
    $err = $p.StandardError.ReadToEndAsync()
    if (-not $p.WaitForExit($timeoutSec * 1000)) {
        try { $p.Kill() } catch { }
        return [pscustomobject]@{ Code = -1; Out = ''; Err = 'timed out' }
    }
    $p.WaitForExit()
    return [pscustomobject]@{ Code = $p.ExitCode; Out = $out.Result.Replace("`r", ''); Err = $err.Result.Replace("`r", '') }
}

function Start-AdbServer {
    Start-Process -FilePath $script:Adb -ArgumentList 'start-server' -Wait -NoNewWindow
}

function Sh([string]$cmd) { return (Invoke-Adb @('-s', $script:Serial, 'shell', $cmd)).Out.Trim() }

# ---------------------------------------------------------------- the car

function Select-Car {
    while ($true) {
        $r = Invoke-Adb @('devices')
        $ready = @(); $unauthorized = $false
        foreach ($l in ($r.Out -split "`n" | Select-Object -Skip 1)) {
            $f = $l.Trim() -split '\s+'
            if ($f.Count -lt 2) { continue }
            if ($f[1] -eq 'device' -and ($AnyDevice -or -not $f[0].StartsWith('emulator-'))) { $ready += $f[0] }
            if ($f[1] -eq 'unauthorized') { $unauthorized = $true }
        }
        if ($ready.Count -eq 1) { return $ready[0] }
        if ($ready.Count -gt 1) {
            # the same unit on USB and Wi-Fi at once is fine; different units are not
            $units = @($ready | ForEach-Object { (Invoke-Adb @('-s', $_, 'shell', 'getprop ro.serialno')).Out.Trim() } | Select-Object -Unique)
            if ($units.Count -eq 1) { return $ready[0] }
            Warn "Several cars are connected: $($ready -join ', '). Keep only one plugged in."
        } elseif ($unauthorized) {
            Warn 'The car screen is asking "Allow USB debugging?". Tap Allow there (tick Always allow).'
        } else {
            Warn 'No car found. Plug this laptop into the car''s USB port, ignition on.'
            Info 'First time on this car: turn on USB debugging in its developer options (see USER.md).'
        }
        if ($Yes) { Stop-Setup 'no car connected' }
        $a = Read-Host '  Press Enter to look again, or type q and Enter to quit'
        if ($a -match '^[qQ]') { Stop-Setup 'no car connected' }
    }
}

function Get-Pkg([string]$pkg) {
    $o = Sh "dumpsys package $pkg"
    # The package's own section only; its first one is the installed version (an update
    # of a system app comes before the hidden system original).
    $at = $o.IndexOf("Package [$pkg]")
    if ($at -lt 0) { return $null }
    $o = $o.Substring($at)
    $vc = [regex]::Match($o, 'versionCode=(\d+)')
    if (-not $vc.Success) { return $null }
    $vn = [regex]::Match($o, 'versionName=(\S+)')
    return [pscustomobject]@{ VersionCode = [long]$vc.Groups[1].Value; VersionName = $vn.Groups[1].Value }
}

function Show-Car {
    $script:Model = Sh 'getprop ro.product.model'
    $api = Sh 'getprop ro.build.version.sdk'
    Info "adb $script:Serial"
    if ($script:Model -eq $ModelKnown) { Ok "model $script:Model" }
    else { Warn "model $($script:Model): this was built and tested on the $ModelKnown" }
    if ($api -eq '28') { Ok 'Android 9 (API 28)' }
    elseif ($AnyDevice) { Warn "API $api (test device)" }
    else { Bad "API $($api): everything here is built for Android 9 (API 28)"; return $false }
    $l = Get-Pkg $Launcher
    $script:HasFlyme = [bool]$l
    $script:LauncherOk = $false
    if (-not $l) { if ($AnyDevice) { Warn 'no Flyme launcher (test device)' } else { Bad 'no Flyme launcher on this unit' } }
    elseif ($l.VersionName -eq $LauncherKnown) { Ok "home screen (launcher) $($l.VersionName)"; $script:LauncherOk = $true }
    else { Warn "home screen (launcher) $($l.VersionName), not $LauncherKnown`: the card list is left alone on this car" }
    return $true
}

# drive-card reports the gear it reads: "gear=0x4 P". 0x4 is P.
function Read-Gear {
    for ($i = 0; $i -lt 8; $i++) {
        $m = [regex]::Match((Sh 'dumpsys activity service com.coolray.drivecard/.DriveCardService'), 'gear=(0x[0-9A-Fa-f]+)')
        if ($m.Success) { return $m.Groups[1].Value.ToLower() }
        if ($i -eq 0) { Sh 'am broadcast -a android.appwidget.action.APPWIDGET_UPDATE -n com.coolray.drivecard/.DriveCardWidget --eia appWidgetIds 0' | Out-Null }
        Start-Sleep -Seconds 1
    }
    return $null
}

function Require-Park {
    if ($AnyDevice) { Warn 'gear not checked (test device)'; return }
    $g = Read-Gear
    if ($g -eq '0x4') { Ok 'the car is in P'; return }
    if ($g) { Stop-Setup "the car is not in P (gear $g). Put it in P, then run this again: it continues where it stopped" }
    Warn 'could not read the gear'
    if (-not (Ask 'Is the car parked, in P?')) { Stop-Setup 'the home screen restarts in the next step: only in P' }
}

# ---------------------------------------------------------------- the launcher, changed safely
# Any change to the launcher's overlay or to the weather app relaunches the home
# screen. Its app drawer crashes on that relaunch (stock bug, overlays/launcher-whitelist).
# So: stop the launcher, bring home back, change, then stop and start it once more.

function Restart-Launcher {
    Sh "am force-stop $Launcher" | Out-Null
    Sh 'am start -W -a android.intent.action.MAIN -c android.intent.category.HOME' | Out-Null
    if (-not $script:HasFlyme) { return $true }
    for ($i = 0; $i -lt 10; $i++) {
        if (Sh "pidof $Launcher") { return $true }
        Start-Sleep -Seconds 1
    }
    Bad 'the home screen did not come back: press Home on the car'
    return $false
}

function Invoke-LauncherSafely([scriptblock]$changes) {
    $t0 = Sh "date +'%m-%d %H:%M:%S.000'"
    [void](Restart-Launcher)
    & $changes
    Start-Sleep -Seconds 2
    [void](Restart-Launcher)
    if (-not $script:HasFlyme) { return }
    Start-Sleep -Seconds 3
    $crashes = ([regex]::Matches((Sh "logcat -d -b crash -v time -T '$t0'"), "Process: $([regex]::Escape($Launcher)),")).Count
    if ($crashes -gt 0) {
        Warn "the home screen crashed $crashes time(s) while changing (known stock bug); restarting it again"
        [void](Restart-Launcher)
    } else {
        Ok 'home screen restarted cleanly'
    }
}

function Install-Apk($app) {
    $r = Invoke-Adb @('-s', $script:Serial, 'install', '-r', $app.Path)
    $text = ($r.Out + "`n" + $r.Err)
    if ($text -match '(?m)^Success') { return 'ok' }
    $m = [regex]::Match($text, 'INSTALL_[A-Z_]+')
    if ($m.Success) { return $m.Value }
    return ($text.Trim() -replace '\s+', ' ')
}

# ---------------------------------------------------------------- what to do

function Get-OverlayState {
    $l = Sh "cmd overlay list $Launcher"
    if ($l -match "\[x\]\s+$([regex]::Escape($Overlay))") { return 'enabled' }
    if ($l -match "\[ \]\s+$([regex]::Escape($Overlay))") { return 'disabled' }
    return 'absent'
}

function Get-InstalledSha([string]$pkg) {
    $p = (Sh "pm path $pkg") -replace '^package:', ''
    if (-not $p) { return $null }
    $local = Join-Path $env:TEMP "coolray-installed-$pkg.apk"
    [void](Invoke-Adb @('-s', $script:Serial, 'pull', $p.Split("`n")[0].Trim(), $local))
    if (-not (Test-Path $local)) { return $null }
    return (Get-FileHash -Algorithm SHA256 -Path $local).Hash.ToLower()
}

# install | update | replace (the stock weather app) | enable | none | skip
function Get-Plan($app) {
    switch ($app.Name) {
        'launcher-whitelist.apk' {
            if (-not $script:LauncherOk) { return 'skip' }
            $st = Get-OverlayState
            if ($st -eq 'absent') { return 'install' }
            if ((Get-InstalledSha $Overlay) -ne $app.Sha256) { return 'install' }
            if ($st -eq 'disabled') { return 'enable' }
            return 'none'
        }
        'weather-slot.apk' {
            $have = Get-Pkg $Weather
            if (-not $have) { return 'install' }
            if (-not $have.VersionName.StartsWith($SlotMarker)) { return 'replace' }
            if ($app.VersionCode -gt $have.VersionCode) { return 'update' }
            return 'none'
        }
        default {
            $have = Get-Pkg $app.Package
            if (-not $have) { return 'install' }
            if ($app.VersionCode -gt $have.VersionCode) { return 'update' }
            return 'none'
        }
    }
}

function Describe([string]$plan) {
    switch ($plan) {
        'install' { 'install' }
        'update'  { 'update' }
        'replace' { 'install, replacing the stock weather tile' }
        'enable'  { 'switch on' }
        'none'    { 'up to date' }
        'skip'    { 'skipped: this home screen version is not the known one' }
        default   { $plan }
    }
}

# ---------------------------------------------------------------- after installing

function Wait-TopWidget {
    for ($i = 0; $i -lt 15; $i++) {
        $d = Sh "dumpsys activity service $Weather/com.coolray.cockpit.CardService"
        if ($d -match 'placed\s+top') { return $true }
        if ($i -eq 3) { Sh "am broadcast -a android.appwidget.action.APPWIDGET_UPDATE -n $SlotProvider --eia appWidgetIds 0" | Out-Null }
        Start-Sleep -Seconds 1
    }
    return $false
}

function Show-Status($apps) {
    Section 'On the car'
    foreach ($app in $apps) {
        $pkg = $app.Package
        if ($app.Name -eq 'launcher-whitelist.apk') {
            $st = Get-OverlayState
            if ($st -eq 'enabled') { Ok "$($app.Title): on" } elseif ($st -eq 'disabled') { Warn "$($app.Title): installed but off" } else { Info "$($app.Title): not installed" }
            continue
        }
        $have = Get-Pkg $pkg
        if ($app.Name -eq 'weather-slot.apk' -and $have -and -not $have.VersionName.StartsWith($SlotMarker)) {
            Info "$($app.Title): not installed (the stock weather app is there)"; continue
        }
        if (-not $have) { Info "$($app.Title): not installed"; continue }
        if ($app.VersionCode -gt $have.VersionCode) { Warn "$($app.Title): installed, an update is in this file" }
        else { Ok "$($app.Title): installed, up to date" }
    }
    if (Get-Pkg 'com.coolray.drivecard') {
        $g = Read-Gear
        if ($g) { Ok "the gear card reads the car: gear $g" } else { Warn 'the gear card has no reading yet' }
    }
    $w = Get-Pkg $Weather
    if ($w -and $w.VersionName.StartsWith($SlotMarker)) {
        if (Wait-TopWidget) { Ok 'the top widget is on the home screen' }
        else { Warn 'the top widget is installed but the home screen has not shown it yet: press Home on the car' }
    }
    $d = Sh 'dumpsys activity service com.coolray.cockpit/.CardService'
    $placed = @([regex]::Matches($d, 'placed\s+(\w+)') | ForEach-Object { $_.Groups[1].Value })
    if ($placed.Count) { Ok "cockpit cards on the home screen: $($placed -join ', ')" }
    else { Info 'no cockpit card on the home screen yet (placed by hand, see Next)' }
}

function Show-Next {
    Section 'Next, on the car screen (in P)'
    Info 'The top widget is already there, top right. To add cards to the bottom row:'
    Info '1. Long-press any card on the home screen for half a second.'
    Info '2. In the panel that opens, tap the cards the customer wants (Gear / Drive mode,'
    Info '   Speed and RPM, Fuel and range, Coolant and battery, Trip A, Trip B, Tires,'
    Info '   Vehicle, Status). Each tap adds one to the end of the row.'
    Info '3. Tap Submit.'
}

# ---------------------------------------------------------------- the three modes

function Do-Install($apps) {
    Section 'Checks'
    if (-not (Show-Car)) { Stop-Setup 'this unit is not supported' }
    if ($script:Model -ne $ModelKnown -and -not $AnyDevice) {
        if (-not (Ask "Continue on a $script:Model anyway?")) { Stop-Setup 'nothing changed' }
    }
    $plan = @{}
    foreach ($app in $apps) { $plan[$app.Name] = Get-Plan $app }

    Section "Plan ($SetupVersion)"
    $n = 1
    foreach ($app in $apps) { Info ("{0}. {1,-50} {2}" -f $n, $app.Title, (Describe $plan[$app.Name])); $n++ }
    $todo = @($apps | Where-Object { $plan[$_.Name] -notin @('none', 'skip') })
    if ($todo.Count -eq 0) { Section 'Nothing to change: this car is up to date'; Show-Status $apps; Show-Next; return }
    $launcherTouched = @($todo | Where-Object { $_.Name -in @('weather-slot.apk', 'launcher-whitelist.apk') }).Count -gt 0
    if ($launcherTouched) { Info 'The home screen restarts twice on the way; the car must stay in P.' }
    if ($plan['weather-slot.apk'] -eq 'replace') { Info 'The stock weather tile and weather app are replaced (rollback brings them back).' }
    if (-not (Ask 'Make these changes on the car?')) { Stop-Setup 'nothing changed' }

    $failed = @()
    Section 'Installing'
    foreach ($app in @($apps | Where-Object { $_.Name -in @('drive-card.apk', 'cockpit.apk') })) {
        if ($plan[$app.Name] -eq 'none') { Ok "$($app.Title): up to date"; continue }
        $r = Change "install $($app.Name)" { Install-Apk $app }
        if ($r -eq 'ok' -or $r -eq $true) { if (-not $Dry) { Ok "$($app.Title): installed" } }
        else { Bad "$($app.Title): $r"; $failed += $app.Title }
    }

    if ($launcherTouched) {
        Section 'Home screen'
        Require-Park
        $slot = $apps | Where-Object { $_.Name -eq 'weather-slot.apk' }
        $wl = $apps | Where-Object { $_.Name -eq 'launcher-whitelist.apk' }
        if ($Dry) {
            foreach ($app in @($slot, $wl)) { if ($plan[$app.Name] -notin @('none', 'skip')) { [void](Change "$($plan[$app.Name]) $($app.Name), with the home screen restarted around it" { $true }) } }
        } else {
            Invoke-LauncherSafely {
                if ($plan[$slot.Name] -notin @('none', 'skip')) {
                    $r = Install-Apk $slot
                    if ($r -eq 'ok') { Ok "$($slot.Title): installed" }
                    elseif ($r -match 'UPDATE_INCOMPATIBLE|SHARED_USER_INCOMPATIBLE|NO_MATCHING') {
                        Bad "$($slot.Title): this car's weather app is signed with another key ($r)."
                        Info 'The top widget cannot take its place on this car. Everything else goes on.'
                        $script:failed += $slot.Title
                    } else { Bad "$($slot.Title): $r"; $script:failed += $slot.Title }
                }
                if ($plan[$wl.Name] -in @('install', 'enable')) {
                    $ok = $true
                    if ($plan[$wl.Name] -eq 'install') {
                        $r = Install-Apk $wl
                        if ($r -ne 'ok') { Bad "$($wl.Title): $r"; $script:failed += $wl.Title; $ok = $false }
                    }
                    if ($ok) {
                        Sh "cmd overlay enable --user 0 $Overlay" | Out-Null
                        if ((Get-OverlayState) -eq 'enabled') { Ok "$($wl.Title): on" } else { Bad "$($wl.Title): did not switch on"; $script:failed += $wl.Title }
                    }
                }
            }
        }
    }
    $failed += @($script:failed | Where-Object { $_ })

    if (-not $Dry) {
        Section 'Check'
        Show-Status $apps
    }
    if ($failed.Count) {
        Section 'Finished, with problems'
        foreach ($f in $failed) { Bad $f }
        Info 'Send the log below to support.'
        Show-Next
        Finish 1
    }
    Section 'Finished'
    Show-Next
}

function Do-Rollback($apps) {
    Section 'Checks'
    [void](Show-Car)
    $weatherOurs = $false
    $w = Get-Pkg $Weather
    if ($w -and $w.VersionName.StartsWith($SlotMarker)) { $weatherOurs = $true }
    $wlOn = (Get-OverlayState) -ne 'absent'
    $haveCard = [bool](Get-Pkg 'com.coolray.drivecard')
    $haveCockpit = [bool](Get-Pkg 'com.coolray.cockpit')
    Section 'Plan'
    Info ("1. {0,-50} {1}" -f 'Card list for the home screen', $(if ($wlOn) { 'remove' } else { 'not installed' }))
    Info ("2. {0,-50} {1}" -f 'Cockpit top widget', $(if ($weatherOurs) { 'remove, the stock weather tile comes back' } else { 'not installed' }))
    Info ("3. {0,-50} {1}" -f 'Cockpit panel and cards', $(if ($haveCockpit) { 'remove' } else { 'not installed' }))
    Info ("4. {0,-50} {1}" -f 'Gear and drive mode card', $(if ($haveCard) { 'remove' } else { 'not installed' }))
    if (-not ($wlOn -or $weatherOurs -or $haveCard -or $haveCockpit)) { Section 'Nothing installed'; return }
    if (-not (Ask 'Remove these from the car?')) { Stop-Setup 'nothing changed' }
    if ($wlOn -or $weatherOurs) {
        Require-Park
        if ($Dry) { [void](Change 'remove the card list and the top widget, with the home screen restarted around it' { $true }) }
        else {
            Invoke-LauncherSafely {
                if ($weatherOurs) { [void](Invoke-Adb @('-s', $script:Serial, 'uninstall', $Weather)); Ok 'top widget removed' }
                if ($wlOn) { [void](Invoke-Adb @('-s', $script:Serial, 'uninstall', $Overlay)); Ok 'card list removed' }
            }
        }
    }
    foreach ($p in @(@('com.coolray.cockpit', $haveCockpit, 'Cockpit panel and cards'), @('com.coolray.drivecard', $haveCard, 'Gear and drive mode card'))) {
        if (-not $p[1]) { continue }
        $pkg = $p[0]
        if (Change "uninstall $pkg" { (Invoke-Adb @('-s', $script:Serial, 'uninstall', $pkg)).Out -match 'Success' }) { if (-not $Dry) { Ok "$($p[2]) removed" } }
        else { Bad "$($p[2]): could not remove" }
    }
    if (-not $Dry) {
        $w = Get-Pkg $Weather
        if ($w) { Ok "weather app back: $($w.VersionName)" }
    }
    Section 'Finished'
}

# ---------------------------------------------------------------- main

Start-Log
Write-Host "Coolray setup $SetupVersion  ($Mode$(if ($Dry) { ', dry run: nothing is changed' }))" -ForegroundColor Cyan
Write-Host 'For the Geely Coolray, head unit IHU624G.'
if ($AnyDevice) { Warn 'COOLRAY_TEST_DEVICE=1: any device accepted, car checks skipped (developers only)' }
$apps = Expand-Payload
$script:Adb = Get-Adb
Start-AdbServer
Section 'Car'
$script:Serial = Select-Car
$script:failed = @()
switch ($Mode) {
    'install'  { Do-Install $apps }
    'status'   { Section 'Checks'; [void](Show-Car); Show-Status $apps }
    'rollback' { Do-Rollback $apps }
}
Finish 0
#PS-END
