# Сборка, проверка и установка

Все команды — для Windows-сервера, где лежит проект. Пути и версии зафиксированы такими, какими были на момент сборки блока 0.

## Окружение

| Что | Значение |
| --- | --- |
| Проект | R:\jarvis-agent |
| Gradle | 8.11.1 — R:\Android\gradle\current\bin\gradle.bat |
| JDK | Eclipse Adoptium 21.0.12.1 — C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot |
| Android SDK | R:\Android\sdk — platform android-35, build-tools 34.0.0 и 35.0.0, platform-tools |
| AGP | 8.7.3 |
| Kotlin | 2.0.21 (плагин Compose 2.0.21) |
| Compose BOM | 2024.10.01 |

`gradle.bat --version` показывает строку «Kotlin: 2.0.20» — это Kotlin, встроенный в сам Gradle. Проект собирается плагином Kotlin 2.0.21 из gradle/libs.versions.toml.

## Подготовка

Один раз: указать путь к SDK. Либо файл `local.properties` (в репозиторий не коммитится):

```bat
echo sdk.dir=R:/Android/sdk > R:\jarvis-agent\local.properties
```

либо переменная окружения `ANDROID_HOME` (тогда файл не нужен).

## Сборка debug-APK

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot
set ANDROID_HOME=R:\Android\sdk
cd /d R:\jarvis-agent
R:\Android\gradle\current\bin\gradle.bat :app:assembleDebug
```

Время сборки, измерено на сервере:

| Сценарий | Время |
| --- | --- |
| Первая сборка (загрузка зависимостей, новый daemon) | 2 мин 4 с (124,6 с) |
| Повторная сборка без изменений | 4,3 с (все задачи UP-TO-DATE) |
| `gradle.bat test` (тестов пока нет) | 32,3 с |

## Артефакт

| Что | Значение |
| --- | --- |
| Путь | R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk |
| Размер | 22 330 140 байт |
| SHA-256 | B55EC2AF5226F943E8687A028E394AB932ECD298C8AF1669D16BF7FDA56C0EFA |
| applicationId | net.jarvis.agent |
| versionCode | 1 |
| versionName | 0.1.0-block0 |
| minSdk / targetSdk | 30 / 35 |
| Подпись | debug — CN=Android Debug, SHA-256 сертификата 7b850fede3154c0c1ee49f336df12d4261ce257b261e480d4e3761a2c249114e |

## Проверка артефакта

```bat
R:\Android\sdk\build-tools\35.0.0\aapt2.exe dump badging R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\build-tools\35.0.0\apksigner.bat verify --print-certs R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
powershell -NoProfile -Command "(Get-FileHash 'R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk' -Algorithm SHA256).Hash"
```

Ожидаемо: `versionCode='1'`, `application-label:'Джарвис'`, signer — Android Debug, `apksigner verify` завершается с кодом 0.

## Установка на телефон

Телефон подключается по USB с включённой отладкой. В блоке 0 устройство не подключено, `adb devices` пуст.

```bat
R:\Android\sdk\platform-tools\adb.exe devices
R:\Android\sdk\platform-tools\adb.exe install -r R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\platform-tools\adb.exe shell am start -n net.jarvis.agent/.MainActivity
```

## Тесты

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot
cd /d R:\jarvis-agent
R:\Android\gradle\current\bin\gradle.bat test
```

В блоке 0 тестов нет: задача зелёная, все тестовые наборы — NO-SOURCE. Первые unit-тесты появятся вместе с логикой гейта и разбора (core, nlu).

## Если сборка не идёт

- Проверить `JAVA_HOME`: нужен JDK 21, не 17.
- Проверить `local.properties` или `ANDROID_HOME`: без них AGP не найдёт SDK.
- Освободить daemon: `R:\Android\gradle\current\bin\gradle.bat --stop`.
- Собрать с подробным выводом: добавить `--console=plain --stacktrace`.

## Блок 1: тесты, APK и установка

Раздел описывает состояние после блока 1 (ядро агента и 15 сценариев). Раздел «Тесты» выше относится к блоку 0: тестов тогда не было.

### Тесты

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot
set ANDROID_HOME=R:\Android\sdk
cd /d R:\jarvis-agent
R:\Android\gradle\current\bin\gradle.bat test
```

Профильные задачи по модулям (каждая прогоняет debug и release):

```bat
R:\Android\gradle\current\bin\gradle.bat :core:test
R:\Android\gradle\current\bin\gradle.bat :nlu:test
R:\Android\gradle\current\bin\gradle.bat :tools-local:test
R:\Android\gradle\current\bin\gradle.bat :tools-system:test
R:\Android\gradle\current\bin\gradle.bat :tools-a11y:test
R:\Android\gradle\current\bin\gradle.bat :voice:test
R:\Android\gradle\current\bin\gradle.bat :app:test
```

Один набор:

```bat
R:\Android\gradle\current\bin\gradle.bat :app:testDebugUnitTest --tests "net.jarvis.agent.ScenariosTest"
```

Число тестов после блока 1 (`gradle.bat test`, падений 0):

| Модуль | Прогонов | Наборов |
| --- | --- | --- |
| core | 106 | 10 |
| nlu | 100 | 4 |
| tools-local | 68 | 2 |
| tools-system | 104 | 4 |
| tools-a11y | 20 | 2 |
| voice | 18 | 2 |
| app | 102 | 6 |
| Итого | 518 | 30 |

Каждый тест выполняется дважды — в debug и release, поэтому 518 прогонов — это 259 разных тестов в 15 наборах. Отчёты: `build\reports\tests`, XML — в `build\test-results`.

### APK блока 1

```bat
R:\Android\gradle\current\bin\gradle.bat :app:assembleDebug
```

| Что | Значение |
| --- | --- |
| Путь | R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk |
| Размер | 23 430 676 байт |
| SHA-256 | 26C5B960EF67051F30B62E38235F614E9009F3771969567CA2572BAB5AF4FFFF |
| applicationId | net.jarvis.agent |
| versionCode / versionName | 1 / 0.1.0-block1 |
| minSdk / targetSdk | 30 / 35 |

Приложение multi-dex: 15 файлов `classes*.dex`. Проверка, что классы блока попали в dex, а манифест содержит службу доступности, приёмники и разрешения:

```bat
R:\Android\sdk\build-tools\35.0.0\aapt2.exe dump badging R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\build-tools\35.0.0\aapt2.exe dump permissions R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\build-tools\35.0.0\aapt2.exe dump xmltree R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk --file AndroidManifest.xml
```

### Установка на телефон

Телефон по USB с включённой отладкой. В блоке 1 устройство не подключалось, `adb devices` пуст, поэтому установка и запуск не проверены.

```bat
R:\Android\sdk\platform-tools\adb.exe devices
R:\Android\sdk\platform-tools\adb.exe install -r R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\platform-tools\adb.exe shell am start -n net.jarvis.agent/.MainActivity
```

Что включается руками (не проверено на устройстве):

```bat
:: служба доступности — без неё скриншот вернёт «Служба доступности не включена»
adb shell settings put secure enabled_accessibility_services net.jarvis.agent/net.jarvis.agent.tools.a11y.android.JarvisAccessibilityService
adb shell settings put secure accessibility_enabled 1

:: запись системных настроек — яркость и автоповорот
adb shell appops set net.jarvis.agent WRITE_SETTINGS allow
```

Shizuku для Wi-Fi запускается из своего приложения; через adb: `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh` (путь зависит от версии Shizuku, не проверено).

Логирования в коде блока 1 нет. При сбое запуска смотреть:

```bat
R:\Android\sdk\platform-tools\adb.exe logcat -v brief AndroidRuntime:E
```
