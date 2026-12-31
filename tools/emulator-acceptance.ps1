<#
.SYNOPSIS
Автопрогон приёмки Jarvis на эмуляторе Android: отладочный вход фразой и сценарии.

.DESCRIPTION
Скрипт собирает debug-APK (если не указан -SkipBuild), ставит его на эмулятор,
выдаёт разрешения, включает службу доступности и слушатель уведомлений, заводит
контакт «Мама» для сценария звонка и прогоняет сценарии из tools/emulator-scenarios.json
через отладочный вход:
  adb shell am start -n net.jarvis.agent/.MainActivity --es jarvis_phrase '...'
  ... --es jarvis_answer 'yes|no'
  ... --es jarvis_cancel 'voice|undo'
Отладочный вход работает только в debug-сборке (BuildConfig.DEBUG, ADR-079).

После каждого шага снимается UI-текст (uiautomator dump) и строки logcat с тегами
Jarvis.*; факт сверяется с ожиданием шага (регулярное выражение). Итоги пишутся в
docs/emulator-acceptance.json и docs/emulator-acceptance.md, скриншоты — в docs/emulator/.

.PARAMETER Serial
Серийный номер эмулятора (по умолчанию emulator-5554).

.PARAMETER Scenarios
Файл сценариев (по умолчанию tools/emulator-scenarios.json).

.PARAMETER OutDir
Каталог для итогов (по умолчанию docs в корне репозитория).

.PARAMETER SkipBuild
Не собирать :app:assembleDebug.

.PARAMETER SkipInstall
Не устанавливать APK, не выдавать разрешения и не заводить контакт.

.PARAMETER SettleMs
Пауза после действия перед снятием UI, мс (по умолчанию 3000).

.PARAMETER WaitMs
Сколько ждать появления ожидаемого текста, мс (по умолчанию 15000).

.EXAMPLE
$env:ANDROID_HOME = 'C:\Android\sdk'
$env:PATH = 'C:\Gradle\bin;' + $env:PATH
powershell -NoProfile -ExecutionPolicy Bypass -File tools\emulator-acceptance.ps1
#>
[CmdletBinding()]
param(
    [string]$Serial = 'emulator-5554',
    [string]$Scenarios,
    [string]$OutDir,
    [switch]$SkipBuild,
    [switch]$SkipInstall,
    [int]$SettleMs = 3000,
    [int]$WaitMs = 15000
)

$ErrorActionPreference = 'Continue'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$OutputEncoding = [Text.Encoding]::UTF8

$LF = [string][char]10
$CR = [string][char]13
$root = Split-Path -Parent $PSScriptRoot
if (-not $Scenarios) { $Scenarios = Join-Path $PSScriptRoot 'emulator-scenarios.json' }
if (-not $OutDir) { $OutDir = Join-Path $root 'docs' }
$shotDir = Join-Path $OutDir 'emulator'
$workDir = Join-Path $root '.ops\emulator-acceptance'
New-Item -ItemType Directory -Force -Path $shotDir | Out-Null
New-Item -ItemType Directory -Force -Path $workDir | Out-Null
$utf8 = New-Object System.Text.UTF8Encoding($false)

$script:Adb = $null
$script:AdbArgs = @()
$script:App = 'net.jarvis.agent'
$script:Activity = 'net.jarvis.agent/.MainActivity'

function Resolve-Adb {
    if ($env:ANDROID_HOME) {
        $p = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
        if (Test-Path $p) { return $p }
    }
    if ($env:ANDROID_SDK_ROOT) {
        $p = Join-Path $env:ANDROID_SDK_ROOT 'platform-tools\adb.exe'
        if (Test-Path $p) { return $p }
    }
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    throw 'adb не найден: задай ANDROID_HOME или добавь platform-tools в PATH'
}

function Resolve-Gradle {
    $cmd = Get-Command gradle.bat -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    if ($env:GRADLE_HOME) {
        $p = Join-Path $env:GRADLE_HOME 'bin\gradle.bat'
        if (Test-Path $p) { return $p }
    }
    $wrapper = Join-Path $root 'gradlew.bat'
    if (Test-Path $wrapper) { return $wrapper }
    throw 'gradle.bat не найден: добавь Gradle в PATH или задай GRADLE_HOME'
}

function Invoke-Adb {
    param([string[]]$Arguments)
    $all = @($script:AdbArgs + $Arguments)
    $out = & $script:Adb @all 2>&1
    $lines = @()
    foreach ($item in @($out)) {
        if ($null -ne $item) { $lines += $item.ToString() }
    }
    return $lines
}

function Wake-Device {
    $out = (Invoke-Adb @('shell', 'dumpsys power')) -join $LF
    if ($out -match 'mWakefulness=Awake') { return }
    Invoke-Adb @('shell', 'input keyevent KEYCODE_WAKEUP') | Out-Null
    Invoke-Adb @('shell', 'wm dismiss-keyguard') | Out-Null
    Start-Sleep -Milliseconds 700
}

function Send-DebugExtra {
    param([string]$Name, [string]$Value)
    Wake-Device
    $safe = $Value.Replace("'", "'\''")
    $cmd = 'am start -n ' + $script:Activity + ' --es ' + $Name + " '" + $safe + "'"
    Invoke-Adb @('shell', $cmd) | Out-Null
}

function Get-UiNodes {
    $remote = '/sdcard/jarvis-ui.xml'
    $local = Join-Path $workDir 'ui.xml'
    for ($try = 0; $try -lt 4; $try++) {
        if (Test-Path $local) { Remove-Item $local -Force -ErrorAction SilentlyContinue }
        Invoke-Adb @('shell', 'rm -f ' + $remote) | Out-Null
        $dump = (Invoke-Adb @('shell', 'uiautomator dump ' + $remote)) -join ' '
        if ($dump -notmatch 'dumped to') {
            # Экран погас или окно ещё не готово: будим и пробуем снова.
            Invoke-Adb @('shell', 'input keyevent KEYCODE_WAKEUP') | Out-Null
            Invoke-Adb @('shell', 'wm dismiss-keyguard') | Out-Null
            Start-Sleep -Milliseconds 900
            continue
        }
        Invoke-Adb @('pull', $remote, $local) | Out-Null
        if (Test-Path $local) {
            try {
                [xml]$doc = Get-Content $local -Raw -Encoding UTF8
                $nodes = @()
                foreach ($n in $doc.SelectNodes('//node')) {
                    $t = $n.GetAttribute('text')
                    if ($t -ne '') {
                        $nodes += New-Object psobject -Property @{ text = $t; bounds = $n.GetAttribute('bounds') }
                    }
                }
                return $nodes
            } catch {
            }
        }
        Start-Sleep -Milliseconds 700
    }
    return @()
}

function Invoke-TapNode {
    param($Node)
    $b = [string]$Node.bounds
    if ($b -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
        $x = [int](([int]$Matches[1] + [int]$Matches[3]) / 2)
        $y = [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
        Invoke-Adb @('shell', ('input tap ' + $x + ' ' + $y)) | Out-Null
        return $true
    }
    return $false
}

function Invoke-TapText {
    param([string]$Text, [string]$Pre)
    $nodes = @(Get-UiNodes)
    $target = $null
    foreach ($n in $nodes) { if ($n.text -eq $Text) { $target = $n; break } }
    if (-not $target -and $Pre) {
        $preNode = $null
        foreach ($n in $nodes) { if ($n.text -eq $Pre) { $preNode = $n; break } }
        if ($preNode) {
            Invoke-TapNode $preNode | Out-Null
            Start-Sleep -Milliseconds 1500
            $nodes = @(Get-UiNodes)
            foreach ($n in $nodes) { if ($n.text -eq $Text) { $target = $n; break } }
        }
    }
    if (-not $target) { return $false }
    Invoke-TapNode $target | Out-Null
    return $true
}

function Save-Screenshot {
    param([string]$Name)
    $remote = '/sdcard/jarvis-shot.png'
    $local = Join-Path $shotDir ($Name + '.png')
    Invoke-Adb @('shell', 'screencap -p ' + $remote) | Out-Null
    if (Test-Path $local) { Remove-Item $local -Force -ErrorAction SilentlyContinue }
    Invoke-Adb @('pull', $remote, $local) | Out-Null
    Invoke-Adb @('shell', 'rm -f ' + $remote) | Out-Null
    if (Test-Path $local) { return $local }
    return ''
}

function Get-JarvisLog {
    $lines = Invoke-Adb @('logcat', '-d')
    $hits = @()
    foreach ($l in $lines) { if ($l -match 'Jarvis\.') { $hits += $l } }
    return $hits
}

function Get-DeviceMinutes {
    $out = (Invoke-Adb @('shell', 'date +%H:%M')) -join ''
    if ($out -match '(\d{1,2}):(\d{2})') { return [int]$Matches[1] * 60 + [int]$Matches[2] }
    return -1
}

function Ensure-MomContact {
    $rows = (Invoke-Adb @('shell', 'content query --uri content://com.android.contacts/data --projection display_name:data1')) -join $LF
    if ($rows -match '\+79990001122') { return $true }
    Invoke-Adb @('shell', 'content insert --uri content://com.android.contacts/raw_contacts --bind account_type:s:com.jarvis.demo --bind account_name:s:jarvis') | Out-Null
    $ids = (Invoke-Adb @('shell', 'content query --uri content://com.android.contacts/raw_contacts --projection _id')) -join $LF
    $id = 0
    foreach ($m in [regex]::Matches($ids, '_id=(\d+)')) { $id = [int]$m.Groups[1].Value }
    if ($id -le 0) { return $false }
    Invoke-Adb @('shell', ("content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:" + $id + " --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'Мама'")) | Out-Null
    Invoke-Adb @('shell', ("content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:" + $id + " --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:'+79990001122' --bind data2:i:2")) | Out-Null
    Start-Sleep -Milliseconds 600
    $check = (Invoke-Adb @('shell', 'content query --uri content://com.android.contacts/data --projection display_name:data1')) -join $LF
    return ($check -match 'Мама' -and $check -match '79990001122')
}

function Enable-Accessibility {
    # После переустановки система может асинхронно очистить список служб —
    # пишем и проверяем, что значение удержалось.
    $comp = 'net.jarvis.agent/net.jarvis.agent.tools.a11y.android.JarvisAccessibilityService'
    for ($try = 0; $try -lt 4; $try++) {
        Invoke-Adb @('shell', ("settings put secure enabled_accessibility_services '" + $comp + "'")) | Out-Null
        Invoke-Adb @('shell', 'settings put secure accessibility_enabled 1') | Out-Null
        Start-Sleep -Milliseconds 900
        $got = ((Invoke-Adb @('shell', 'settings get secure enabled_accessibility_services')) -join ' ')
        if ($got -match 'JarvisAccessibilityService') {
            Start-Sleep -Milliseconds 900
            $again = ((Invoke-Adb @('shell', 'settings get secure enabled_accessibility_services')) -join ' ')
            if ($again -match 'JarvisAccessibilityService') { return $true }
        }
        Start-Sleep -Milliseconds 1200
    }
    return $false
}

function Install-App {
    $apk = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk'
    if (-not (Test-Path $apk)) { throw ('нет debug-APK: ' + $apk) }
    # Подпись debug-сборки отличается от релизной: старая установка удаляется.
    Invoke-Adb @('uninstall', $script:App) | Out-Null
    $out = (Invoke-Adb @('install', '-r', $apk)) -join ' '
    if ($out -notmatch 'Success') { throw ('установка не удалась: ' + $out) }
    Write-Host 'APK установлен'
    $perms = @(
        'android.permission.RECORD_AUDIO', 'android.permission.POST_NOTIFICATIONS', 'android.permission.CAMERA',
        'android.permission.CALL_PHONE', 'android.permission.READ_CONTACTS', 'android.permission.WRITE_CONTACTS',
        'android.permission.READ_PHONE_STATE', 'android.permission.ANSWER_PHONE_CALLS', 'android.permission.READ_CALL_LOG',
        'android.permission.ACCESS_FINE_LOCATION', 'android.permission.ACCESS_COARSE_LOCATION',
        'android.permission.READ_CALENDAR', 'android.permission.WRITE_CALENDAR',
        'android.permission.READ_MEDIA_IMAGES', 'android.permission.READ_MEDIA_AUDIO', 'android.permission.BLUETOOTH_CONNECT'
    )
    foreach ($p in $perms) { Invoke-Adb @('shell', 'pm grant ' + $script:App + ' ' + $p) | Out-Null }
    Invoke-Adb @('shell', 'appops set ' + $script:App + ' WRITE_SETTINGS allow') | Out-Null
    Invoke-Adb @('shell', 'appops set ' + $script:App + ' SCHEDULE_EXACT_ALARM allow') | Out-Null
    $a11y = Enable-Accessibility
    Write-Host ('Служба доступности: ' + $a11y)
    Invoke-Adb @('shell', 'cmd notification allow_listener net.jarvis.agent/net.jarvis.agent.tools.system.android.JarvisNotificationListener') | Out-Null
    Invoke-Adb @('shell', 'settings put global hide_error_dialogs 1') | Out-Null
    # Экран не должен гаснуть посреди прогона: иначе uiautomator dump не работает.
    Invoke-Adb @('shell', 'svc power stayon true') | Out-Null
    Invoke-Adb @('shell', 'settings put system screen_off_timeout 1800000') | Out-Null
    Invoke-Adb @('shell', 'settings put global stay_on_while_plugged_in 3') | Out-Null
    Invoke-Adb @('shell', 'input keyevent 224') | Out-Null
    Invoke-Adb @('shell', 'wm dismiss-keyguard') | Out-Null
    Write-Host 'Разрешения и службы включены'
}

function Run-Step {
    param($Step)

    $r = [ordered]@{
        id = [string]$Step.id
        group = [string]$Step.group
        title = [string]$Step.title
        action = [string]$Step.action
        input = [string]$Step.text
        expect = [string]$Step.expect
        verdict = 'info'
        fact = ''
        log = ''
        shot = ''
        ui = @()
        note = ''
    }

    $action = [string]$Step.action
    $expect = [string]$Step.expect
    $expectLog = [string]$Step.expectLog
    $settle = $SettleMs
    if ($Step.settleMs) { $settle = [int]$Step.settleMs }
    $poll = 1200
    if ($Step.pollMs) { $poll = [int]$Step.pollMs }

    if ($action -eq 'alarms') {
        $lines = Invoke-Adb @('shell', 'dumpsys alarm')
        $hits = @()
        foreach ($l in $lines) { if ($l -match 'net\.jarvis\.agent') { $hits += $l.Trim() } }
        $r.fact = (($hits | Select-Object -First 3) -join ' | ')
        $r.ui = @($hits | Select-Object -First 20)
        if ($expect -and (($hits -join $LF) -match $expect)) { $r.verdict = 'pass' } else { $r.verdict = 'fail' }
        return $r
    }

    if ($action -eq 'phrase') {
        Invoke-Adb @('logcat', '-c') | Out-Null
        Send-DebugExtra 'jarvis_phrase' ([string]$Step.text)
    } elseif ($action -eq 'answer') {
        Invoke-Adb @('logcat', '-c') | Out-Null
        Send-DebugExtra 'jarvis_answer' ([string]$Step.text)
    } elseif ($action -eq 'cancel') {
        Invoke-Adb @('logcat', '-c') | Out-Null
        Send-DebugExtra 'jarvis_cancel' ([string]$Step.text)
    } elseif ($action -eq 'sleep') {
        Start-Sleep -Milliseconds ([int]$Step.text)
    } elseif ($action -eq 'shell') {
        Wake-Device
        Invoke-Adb @('shell', ([string]$Step.text)) | Out-Null
        Start-Sleep -Milliseconds 1200
    } elseif ($action -eq 'bring') {
        if ($Step.text) { Start-Sleep -Milliseconds ([int]$Step.text) }
        Wake-Device
        Invoke-Adb @('shell', 'am start -n ' + $script:Activity) | Out-Null
        Start-Sleep -Milliseconds 1500
    } elseif ($action -eq 'tap') {
        $ok = Invoke-TapText ([string]$Step.text) ([string]$Step.pre)
        if ($ok) { $r.note = 'нажато: ' + [string]$Step.text } else { $r.note = 'не найдено на экране: ' + [string]$Step.text }
    }

    $matched = ''
    $texts = @()
    $deadline = (Get-Date).AddMilliseconds($WaitMs)
    Start-Sleep -Milliseconds $settle
    while ($true) {
        $nodes = @(Get-UiNodes)
        $texts = @()
        foreach ($n in $nodes) { $texts += $n.text }
        if ($expect) {
            foreach ($t in $texts) {
                if ($t -match $expect) { $matched = $t; break }
            }
            if (-not $matched) {
                $joined = $texts -join $LF
                if ($joined -match $expect) { $matched = $Matches[0] }
            }
        }
        if ($matched) { break }
        if (-not $expect) { break }
        if ((Get-Date) -ge $deadline) { break }
        Start-Sleep -Milliseconds $poll
    }
    $r.ui = $texts

    if (-not $matched -and $expect) {
        # Ответ мог уйти в лог, пока экран приложения закрыт панелью настроек.
        $probe = @(Get-JarvisLog)
        foreach ($l in $probe) {
            if ($l -match $expect) { $matched = $l.Trim(); break }
        }
        if ($matched -and -not $r.note) { $r.note = 'подтверждено по logcat' }
    }

    $log = @(Get-JarvisLog)
    if ($log.Count -gt 0) {
        $r.log = (($log | Select-Object -Last 6) -join ' | ')
    }

    if ($expect) {
        if ($matched) {
            $r.verdict = 'pass'
            $r.fact = $matched
            if ($Step.timePlusMinutes) {
                $deviceMinutes = Get-DeviceMinutes
                if ($matched -match '(\d{1,2}):(\d{2})') {
                    $got = [int]$Matches[1] * 60 + [int]$Matches[2]
                    $want = ($deviceMinutes + [int]$Step.timePlusMinutes) % 1440
                    $diff = [Math]::Abs($got - $want)
                    if ($diff -gt 720) { $diff = 1440 - $diff }
                    if ($diff -le 1) {
                        $r.note = 'время на устройстве ' + $deviceMinutes + ' мин, в ответе ' + $got + ' мин — совпадает'
                    } else {
                        $r.verdict = 'fail'
                        $r.note = 'время не совпало: устройство ' + $deviceMinutes + ' мин, ответ ' + $got + ' мин'
                    }
                } else {
                    $r.verdict = 'fail'
                    $r.note = 'в ответе нет времени'
                }
            }
        } else {
            $r.verdict = 'fail'
            $r.fact = ($texts -join ' | ')
        }
    } elseif ($expectLog) {
        $hit = $null
        foreach ($l in $log) { if ($l -match $expectLog) { $hit = $l; break } }
        if ($hit) { $r.verdict = 'pass'; $r.fact = $hit } else { $r.verdict = 'fail'; $r.fact = ($log -join ' | ') }
    } else {
        $r.verdict = 'info'
        if ($texts.Count -gt 0) { $r.fact = ($texts -join ' | ') }
    }

    if ($Step.shot) {
        $saved = Save-Screenshot ([string]$Step.shot)
        if ($saved) { $r.shot = 'docs/emulator/' + [string]$Step.shot + '.png' }
    }
    return $r
}

function Format-Cell {
    param([string]$Text, [int]$Max)
    if ($null -eq $Text) { return '' }
    $t = $Text.Replace('|', '\|').Replace($CR, ' ').Replace($LF, ' ')
    if ($t.Length -gt $Max) { $t = $t.Substring(0, $Max) + '…' }
    return $t
}

# --- Подготовка -------------------------------------------------------------

$script:Adb = Resolve-Adb
$script:AdbArgs = @('-s', $Serial)

if (-not $SkipBuild) {
    $gradle = Resolve-Gradle
    Write-Host ('Сборка debug-APK: ' + $gradle + ' :app:assembleDebug')
    Push-Location $root
    & $gradle ':app:assembleDebug' '--console=plain'
    $code = $LASTEXITCODE
    Pop-Location
    if ($code -ne 0) { throw ('сборка не удалась, код ' + $code) }
}

if (-not $SkipInstall) {
    Install-App
    $mom = Ensure-MomContact
    Write-Host ('Контакт «Мама»: ' + $mom)
}

$data = Get-Content $Scenarios -Raw -Encoding UTF8 | ConvertFrom-Json

# Чистый старт: приложение остановлено, logcat очищен.
Invoke-Adb @('shell', 'svc power stayon true') | Out-Null
Invoke-Adb @('shell', 'settings put system screen_off_timeout 1800000') | Out-Null
$ready = Enable-Accessibility
Write-Host ('Служба доступности перед прогоном: ' + $ready)
Wake-Device
Invoke-Adb @('shell', 'am force-stop ' + $script:App) | Out-Null
Invoke-Adb @('logcat', '-c') | Out-Null
Invoke-Adb @('shell', 'am start -n ' + $script:Activity) | Out-Null
Start-Sleep -Seconds 6

$model = ((Invoke-Adb @('shell', 'getprop ro.product.model')) -join ' ').Trim()
$android = ((Invoke-Adb @('shell', 'getprop ro.build.version.release')) -join ' ').Trim()
$pkg = (Invoke-Adb @('shell', 'dumpsys package ' + $script:App)) -join $LF
$version = ''
if ($pkg -match 'versionName=([^\s]+)') { $version = $Matches[1] }

$results = @()
$passed = 0
$failed = 0
$info = 0
foreach ($step in @($data.steps)) {
    $watch = [Diagnostics.Stopwatch]::StartNew()
    $res = Run-Step $step
    $watch.Stop()
    $results += $res
    if ($res.verdict -eq 'pass') { $passed++; $mark = 'PASS' }
    elseif ($res.verdict -eq 'fail') { $failed++; $mark = 'FAIL' }
    else { $info++; $mark = '----' }
    Write-Host ('[' + $mark + '] ' + $res.id + ' — ' + $res.title + ' (' + [int]$watch.Elapsed.TotalSeconds + ' с)')
    if ($res.verdict -eq 'fail') { Write-Host ('       факт: ' + $res.fact) }
}

# --- Итоги ------------------------------------------------------------------

$generated = (Get-Date).ToString('yyyy-MM-dd HH:mm:ss')
$summary = [ordered]@{
    generatedAt = $generated
    serial = $Serial
    device = ($model + ' / Android ' + $android)
    appVersion = $version
    total = $results.Count
    passed = $passed
    failed = $failed
    info = $info
    steps = $results
}
$jsonPath = Join-Path $OutDir 'emulator-acceptance.json'
[IO.File]::WriteAllText($jsonPath, (($summary | ConvertTo-Json -Depth 6) -replace "`r`n", "`n"), $utf8)

$md = New-Object System.Text.StringBuilder
[void]$md.AppendLine('# ' + $data.title)
[void]$md.AppendLine('')
[void]$md.AppendLine('- Прогон: ' + $generated)
[void]$md.AppendLine('- Устройство: ' + $model + ', Android ' + $android + ' (' + $Serial + ')')
[void]$md.AppendLine('- Сборка: debug, versionName ' + $version)
[void]$md.AppendLine('- Итого: ' + $passed + ' pass, ' + $failed + ' fail, ' + $info + ' без оценки (подготовка/ожидание)')
[void]$md.AppendLine('- Машиночитаемые итоги: docs/emulator-acceptance.json')
[void]$md.AppendLine('')
$lastGroup = ''
foreach ($r in $results) {
    if ($r.group -ne $lastGroup) {
        $lastGroup = $r.group
        [void]$md.AppendLine('')
        [void]$md.AppendLine('## ' + $lastGroup)
        [void]$md.AppendLine('')
        [void]$md.AppendLine('| ID | Что проверялось | Вход | Ожидаемо | Факт | Вердикт |')
        [void]$md.AppendLine('| --- | --- | --- | --- | --- | --- |')
    }
    $label = '—'
    if ($r.verdict -eq 'pass') { $label = 'PASS' }
    if ($r.verdict -eq 'fail') { $label = '**FAIL**' }
    [void]$md.AppendLine('| ' + $r.id + ' | ' + (Format-Cell $r.title 80) + ' | ' + (Format-Cell $r.input 60) + ' | ' + (Format-Cell $r.expect 60) + ' | ' + (Format-Cell $r.fact 160) + ' | ' + $label + ' |')
}
[void]$md.AppendLine('')
[void]$md.AppendLine('## Что не проверялось')
[void]$md.AppendLine('')
foreach ($item in @($data.notVerified)) { [void]$md.AppendLine('- ' + $item) }
$mdPath = Join-Path $OutDir 'emulator-acceptance.md'
[IO.File]::WriteAllText($mdPath, ($md.ToString() -replace "`r`n", "`n"), $utf8)

Write-Host ''
Write-Host ('Итого: ' + $passed + ' pass, ' + $failed + ' fail, ' + $info + ' info. Файлы: ' + $jsonPath + ', ' + $mdPath)
if ($failed -gt 0) {
    Write-Host 'Провалы:'
    foreach ($r in $results) { if ($r.verdict -eq 'fail') { Write-Host ('  - ' + $r.id + ': ' + $r.fact) } }
    exit 1
}
exit 0
