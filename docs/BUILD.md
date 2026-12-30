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
