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

## Блок 2: тесты, APK и установка

Раздел описывает состояние после блока 2 (ядро около 40 команд этапа 1 и экспорт базы). Разделы выше относятся к блокам 0 и 1.

### Тесты

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot
set ANDROID_HOME=R:\Android\sdk
cd /d R:\jarvis-agent
R:\Android\gradle\current\bin\gradle.bat test
```

Число тестов после блока 2 (`gradle.bat test`, падений 0):

| Модуль | Прогонов | Наборов |
| --- | --- | --- |
| core | 222 | 8 |
| nlu | 240 | 4 |
| tools-local | 170 | 3 |
| tools-system | 250 | 3 |
| tools-a11y | 146 | 8 |
| voice | 18 | 1 |
| app | 168 | 6 |
| Итого | 1214 | 33 |

Каждый тест выполняется дважды — в debug и release, поэтому 1214 прогонов — это 607 разных тестов в 33 наборах (66 файлов отчётов). Отчёты: `build\reports\tests`, XML — в `build\test-results`.

### APK блока 2

```bat
R:\Android\gradle\current\bin\gradle.bat :app:assembleDebug
```

| Что | Значение |
| --- | --- |
| Путь | R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk |
| Размер | 24 361 026 байт |
| SHA-256 | 4F1483DE450C614598E47D99CF7BFCBFFA40994A181FCD3A5C9E95F2D7CAAF70 |
| applicationId | net.jarvis.agent |
| versionCode / versionName | 2 / 0.2.0-block2 |
| minSdk / targetSdk | 30 / 35 |

Приложение multi-dex: 17 файлов `classes*.dex`. Новые зависимости в блоке 2 не добавлялись: версии — как в блоке 0 (ADR-002). Проверка артефакта:

```bat
R:\Android\sdk\build-tools\35.0.0\aapt.exe dump badging R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\build-tools\35.0.0\apksigner.bat verify --print-certs R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
powershell -NoProfile -Command "(Get-FileHash 'R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk' -Algorithm SHA256).Hash"
```

### Установка на телефон

Телефон по USB с включённой отладкой. В блоке 2 устройство не подключалось, `adb devices` пуст, поэтому установка и запуск не проверены.

```bat
R:\Android\sdk\platform-tools\adb.exe devices
R:\Android\sdk\platform-tools\adb.exe install -r R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\platform-tools\adb.exe shell am start -n net.jarvis.agent/.MainActivity
```

Что включается руками (не проверено на устройстве):

```bat
:: служба доступности — без неё не работают экран, скриншоты, блокировка и приложения
adb shell settings put secure enabled_accessibility_services net.jarvis.agent/net.jarvis.agent.tools.a11y.android.JarvisAccessibilityService
adb shell settings put secure accessibility_enabled 1

:: запись системных настроек — яркость и автоповорот
adb shell appops set net.jarvis.agent WRITE_SETTINGS allow
```

- Доступ к уведомлениям: «Настройки → Приложения → Специальный доступ → Доступ к уведомлениям» или `adb shell cmd notification allow_listener net.jarvis.agent/net.jarvis.agent.tools.system.android.JarvisNotificationListener` (команда на устройстве не проверялась).
- Shizuku: запускается из своего приложения; без прав переключатели открывают панель, и агент говорит об этом.
- Папка экспорта: выбирается на экране настроек приложения (Storage Access Framework).
- Запись экрана: система показывает свой диалог разрешения при каждом запуске.

Диагностика на устройстве — logcat с префиксом тега `Jarvis.`:

```bat
R:\Android\sdk\platform-tools\adb.exe logcat -v brief | findstr /C:"Jarvis."
```

## Блок 3: тесты, APK и установка

Раздел описывает состояние после блока 3 (этап 2: Telegram и LLM-шлюз). Разделы выше относятся к блокам 0, 1 и 2.

### Тесты

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot
set ANDROID_HOME=R:\Android\sdk
cd /d R:\jarvis-agent
R:\Android\gradle\current\bin\gradle.bat test
```

Профильные задачи новых модулей (каждая прогоняет debug и release):

```bat
R:\Android\gradle\current\bin\gradle.bat :llm:test
R:\Android\gradle\current\bin\gradle.bat :telegram:test
```

Число тестов после блока 3 (`gradle.bat test`, падений 0):

| Модуль | Разных тестов | Прогонов | Наборов |
| --- | --- | --- | --- |
| core | 121 | 242 | 9 |
| nlu | 188 | 376 | 5 |
| tools-local | 85 | 170 | 3 |
| tools-system | 149 | 298 | 4 |
| tools-a11y | 73 | 146 | 8 |
| voice | 9 | 18 | 1 |
| llm | 43 | 86 | 3 |
| telegram | 27 | 54 | 1 |
| app | 118 | 236 | 7 |
| Итого | 813 | 1626 | 41 |

Каждый тест выполняется дважды — в debug и release, поэтому 1626 прогонов — это 813 разных тестов в 41 наборе (82 файла отчётов). Отчёты: `build\reports\tests`, XML — в `build\test-results`.

### APK блока 3

```bat
R:\Android\gradle\current\bin\gradle.bat :app:assembleDebug
```

| Что | Значение |
| --- | --- |
| Путь | R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk |
| Размер | 24 709 902 байт |
| SHA-256 | 90DAD0B5C3E92A05D35EE42A4D272B27A4F331D4FD8BF3D1C3E9B2820E85C7B8 |
| applicationId | net.jarvis.agent |
| versionCode / versionName | 3 / 0.3.0-block3 |
| minSdk / targetSdk | 30 / 35 |

Приложение multi-dex: 17 файлов `classes*.dex`. Новые внешние зависимости в блоке 3 не добавлялись: TDLib не подключён (ADR-036), модули `llm` и `telegram` подключены как проекты. Проверка артефакта:

```bat
R:\Android\sdk\build-tools\35.0.0\aapt2.exe dump badging R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\build-tools\35.0.0\aapt2.exe dump permissions R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\build-tools\35.0.0\apksigner.bat verify --print-certs R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
powershell -NoProfile -Command "(Get-FileHash 'R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk' -Algorithm SHA256).Hash"
```

В badging видны `versionCode='3'`, `versionName='0.3.0-block3'`, `android.permission.INTERNET` и `android.permission.SEND_SMS`.

### Установка на телефон

Телефон по USB с включённой отладкой. В блоке 3 устройство не подключалось, `adb devices` пуст, поэтому установка и запуск не проверены.

```bat
R:\Android\sdk\platform-tools\adb.exe devices
R:\Android\sdk\platform-tools\adb.exe install -r R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\platform-tools\adb.exe shell am start -n net.jarvis.agent/.MainActivity
```

Что включается руками (не проверено на устройстве):

```bat
:: SMS — без разрешения инструмент честно отказывает
adb shell pm grant net.jarvis.agent android.permission.SEND_SMS

:: подключённые устройства — Bluetooth
adb shell pm grant net.jarvis.agent android.permission.BLUETOOTH_CONNECT

:: банкоматы — геолокация
adb shell pm grant net.jarvis.agent android.permission.ACCESS_FINE_LOCATION
```

- Шлюз LLM: «Настройки → Модель: шлюз LLM» — адрес OpenAI-совместимого шлюза, модель и токен. Токен сохраняется в Keystore и на экране не показывается. Пока шлюз не настроен, справочные вопросы и запасной разбор не работают.
- Telegram: клиент не подключён, все команды отвечают «Telegram не подключён» (ADR-036). Ключи `api_id` и `api_hash` сохраняются через `SettingsController.saveTelegramKeys`, но поля ввода на экране настроек нет.
- Всё, что включалось в блоках 1 и 2 (служба доступности, доступ к уведомлениям, Shizuku, папка экспорта, запись экрана), включается так же, как описано выше.

Диагностика на устройстве — logcat с префиксом тега `Jarvis.`:

```bat
R:\Android\sdk\platform-tools\adb.exe logcat -v brief | findstr /C:"Jarvis."
```

Факты о вызовах модели пишутся с тегом `Jarvis.llm`: только факт вызова и ошибка, без токена и без текстов запросов.

## Блок 4: тесты, APK и установка

Раздел описывает состояние после блока 4 (этап 3: навыки для чужих приложений, геозоны, файлы и остальные команды этапа 3). Разделы выше относятся к блокам 0, 1, 2 и 3.

### Тесты

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot
set ANDROID_HOME=R:\Android\sdk
cd /d R:\jarvis-agent
R:\Android\gradle\current\bin\gradle.bat test
```

Профильные задачи модулей, которые больше всего выросли в блоке 4 (каждая прогоняет debug и release):

```bat
R:\Android\gradle\current\bin\gradle.bat :tools-a11y:test
R:\Android\gradle\current\bin\gradle.bat :tools-system:test
R:\Android\gradle\current\bin\gradle.bat :app:test
```

Число тестов после блока 4 (`gradle.bat test`, падений 0):

| Модуль | Разных тестов | Прогонов | Наборов |
| --- | --- | --- | --- |
| core | 132 | 264 | 10 |
| nlu | 277 | 554 | 6 |
| tools-local | 85 | 170 | 3 |
| tools-system | 253 | 506 | 7 |
| tools-a11y | 240 | 480 | 20 |
| voice | 9 | 18 | 1 |
| llm | 43 | 86 | 3 |
| telegram | 49 | 98 | 2 |
| app | 152 | 304 | 8 |
| Итого | 1240 | 2480 | 60 |

Каждый тест выполняется дважды — в debug и release, поэтому 2480 прогонов — это 1240 разных тестов в 60 наборах (120 файлов отчётов). Отчёты: `build\reports\tests`, XML — в `build\test-results`.

### APK блока 4

```bat
R:\Android\gradle\current\bin\gradle.bat :app:assembleDebug
```

| Что | Значение |
| --- | --- |
| Путь | R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk |
| Размер | 24 792 454 байт |
| SHA-256 | 397EE5126C9A14DB44DE320E2B13AA8491E2058E09283A01EC46C41C77793C38 |
| applicationId | net.jarvis.agent |
| versionCode / versionName | 4 / 0.4.0-block4 |
| minSdk / targetSdk | 30 / 35 |

Приложение multi-dex: 17 файлов `classes*.dex`. Новые внешние зависимости в блоке 4 не добавлялись: геозоны сделаны на платформенном `LocationManager`, FunctionGemma не подключена (ADR-053). Проверка артефакта:

```bat
R:\Android\sdk\build-tools\35.0.0\aapt2.exe dump badging R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\build-tools\35.0.0\aapt2.exe dump permissions R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\build-tools\35.0.0\apksigner.bat verify --print-certs R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
powershell -NoProfile -Command "(Get-FileHash 'R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk' -Algorithm SHA256).Hash"
```

В badging видны `versionCode='4'`, `versionName='0.4.0-block4'`, `android.permission.ACCESS_BACKGROUND_LOCATION`, `android.permission.READ_CALL_LOG` и `android.permission.READ_MEDIA_IMAGES`.

### Установка на телефон

Телефон по USB с включённой отладкой. В блоке 4 устройство не подключалось, `adb devices` пуст, поэтому установка, запуск и навыки на реальных экранах не проверены.

```bat
R:\Android\sdk\platform-tools\adb.exe devices
R:\Android\sdk\platform-tools\adb.exe install -r R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\platform-tools\adb.exe shell am start -n net.jarvis.agent/.MainActivity
```

Что включается руками (не проверено на устройстве):

```bat
:: геозоны — точная геолокация и геолокация в фоне
adb shell pm grant net.jarvis.agent android.permission.ACCESS_FINE_LOCATION
adb shell pm grant net.jarvis.agent android.permission.ACCESS_BACKGROUND_LOCATION

:: неизвестные звонящие — журнал звонков и контакты
adb shell pm grant net.jarvis.agent android.permission.READ_CALL_LOG
adb shell pm grant net.jarvis.agent android.permission.READ_CONTACTS

:: фото — чтение медиатеки
adb shell pm grant net.jarvis.agent android.permission.READ_MEDIA_IMAGES

:: уведомление геозоны
adb shell pm grant net.jarvis.agent android.permission.POST_NOTIFICATIONS

:: загрузки на Android 13 и новее — без этого файловые команды честно отказывают
adb shell appops set net.jarvis.agent MANAGE_EXTERNAL_STORAGE allow
```

- Служба доступности: без неё навыки и чтение экрана отвечают «Служба доступности не включена». Включается так же, как описано выше.
- Навыки: идентификаторы и подписи шагов взяты из типичной вёрстки приложений. Если экран другой, навык откажет на первом несовпавшем шаге и назовёт запасной выход; подбирать идентификаторы нужно на телефоне.
- Заказы: настроен только сценарий такси, агент доводит до экрана оплаты; остальные виды заказа отвечают «не настроено» (ADR-048).
- Telegram: клиент не подключён, команды отвечают «Telegram не подключён» (ADR-036); снимок экрана и сжатое фото не отправляются.
- Всё, что включалось в блоках 1–3 (доступ к уведомлениям, Shizuku, папка экспорта, запись экрана, шлюз LLM), включается так же, как описано выше.

Диагностика на устройстве — logcat с префиксом тега `Jarvis.`:

```bat
R:\Android\sdk\platform-tools\adb.exe logcat -v brief | findstr /C:"Jarvis."
```

## Блок 5: сервер, тесты и APK

Раздел описывает состояние после блока 5 (этап 4: данные, аналитика и сервер). Разделы выше относятся к блокам 0–4.

### Сервер

```bat
cd /d R:\jarvis-agent\server
python -m venv .venv
.venv\Scripts\python.exe -m pip install -r requirements.txt
.venv\Scripts\python.exe -m pytest
.venv\Scripts\python.exe -m jarvis_server
```

Сервер слушает `127.0.0.1:8150` (порт свободен: 8125, 8130, 8145–8147 заняты чужими проектами). Токен — `JARVIS_TOKEN` или `data/token.txt`. Проверка: `GET /api/v1/auth/check` с заголовком `Authorization: Bearer <токен>` — 200, с неверным токеном — 403, без заголовка — 401.

На Linux: `python3.12 -m venv .venv && .venv/bin/python -m pip install -r requirements.txt && .venv/bin/python -m jarvis_server`. Развёртывание на VPS (systemd, `/etc/jarvis/env`, TLS-прокси на 443) описано в `server/README.md`; в блоке не выполнялось.

### Тесты Android

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot
set ANDROID_HOME=R:\Android\sdk
cd /d R:\jarvis-agent
R:\Android\gradle\current\bin\gradle.bat test
```

Число тестов после блока 5 (`gradle.bat test`, падений 0):

| Модуль | Разных тестов | Прогонов | Наборов |
| --- | --- | --- | --- |
| core | 132 | 264 | 10 |
| nlu | 357 | 714 | 7 |
| tools-local | 85 | 170 | 3 |
| tools-system | 253 | 506 | 7 |
| tools-a11y | 240 | 480 | 20 |
| voice | 9 | 18 | 1 |
| llm | 43 | 86 | 3 |
| telegram | 49 | 98 | 2 |
| server-api | 50 | 100 | 2 |
| tools-server | 116 | 232 | 5 |
| app | 184 | 368 | 11 |
| Итого | 1518 | 3036 | 71 |

Каждый тест выполняется дважды — в debug и release, поэтому 3036 прогонов — это 1518 разных тестов в 71 наборе (142 файла отчётов). Отчёты: `build\reports\tests`, XML — в `build\test-results`.

### APK блока 5

```bat
R:\Android\gradle\current\bin\gradle.bat :app:assembleDebug
```

| Что | Значение |
| --- | --- |
| Путь | R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk |
| Размер | 25 267 708 байт |
| SHA-256 | 26E7E37EE145A613ED061C1137DAB35BB52724F8DD620A4F4BFE8BDC75A95314 |
| applicationId | net.jarvis.agent |
| versionCode / versionName | 5 / 0.5.0-block5 |
| minSdk / targetSdk | 30 / 35 |

Новые внешние зависимости Android-части в блоке 5 не добавлялись: клиент сервера работает на `java.net.http`, вложения сохраняются через MediaStore. Установка на телефон не проверялась: устройство не подключалось.

### Экраны аналитики

Прототипы ключевого экрана: `design/finance-1.html`, `design/finance-2.html`, `design/finance-3.html` и скриншоты `design/finance-1.png`, `design/finance-2.png`, `design/finance-3.png` (Chrome headless, кадр 390×844, DPR 2, размер PNG 780×1688). Реализация — `app/src/main/kotlin/net/jarvis/agent/ui/analytics/`.

## Блок 6: синхронизация, трекер, проактивность, умный дом

Раздел описывает состояние после блока 6 (этап 5). Разделы выше относятся к блокам 0–5.

### Сервер

```bat
cd /d R:\jarvis-agent\server
.venv\Scripts\python.exe -m pytest
.venv\Scripts\python.exe -m jarvis_server
```

Тесты после блока 6: 409 тестов, 0 падений (`pytest -v --tb=short`). Новые модули тестов: `test_sync_v2.py`, `test_digest.py`, `test_anomalies.py`, `test_tracker.py`, `test_web.py`.

Новые маршруты: `POST /api/v1/sync/push`, `GET /api/v1/sync/pull`, расширенный `GET /api/v1/sync/status`, `GET /api/v1/sync/conflicts`, `GET /api/v1/digest/morning|evening|week`, `GET /api/v1/anomalies`, `POST` и `GET /api/v1/tracker/metrics`, `GET /api/v1/tracker/latest`, `POST /api/v1/weather/report`, `GET /api/v1/weather/latest`, веб-клиент `/web/*` и `GET /api/v1/web/summary|finance|health|tasks`. Контракт — в `docs/SERVER-API.md`, запуск и настройка — в `server/README.md`.

### Тесты Android

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot
set ANDROID_HOME=R:\Android\sdk
cd /d R:\jarvis-agent
R:\Android\gradle\current\bin\gradle.bat test
```

Число тестов после блока 6 (`gradle.bat test`, падений 0):

| Модуль | Разных тестов | Прогонов | Наборов |
| --- | --- | --- | --- |
| core | 132 | 264 | 10 |
| nlu | 458 | 916 | 9 |
| tools-local | 136 | 272 | 5 |
| tools-system | 330 | 660 | 9 |
| tools-a11y | 240 | 480 | 20 |
| voice | 9 | 18 | 1 |
| llm | 43 | 86 | 3 |
| telegram | 49 | 98 | 2 |
| server-api | 50 | 100 | 2 |
| tools-server | 189 | 378 | 7 |
| sync | 81 | 162 | 4 |
| tools-home | 90 | 180 | 2 |
| app | 252 | 504 | 17 |
| Итого | 2059 | 4118 | 91 |

Каждый тест выполняется дважды — в debug и release, поэтому 4118 прогонов — это 2059 разных тестов в 91 наборе (182 файла отчётов). Отчёты: `build\reports\tests`, XML — в `build\test-results`.

### APK блока 6

```bat
R:\Android\gradle\current\bin\gradle.bat :app:assembleDebug
```

| Что | Значение |
| --- | --- |
| Путь | R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk |
| Размер | 26 548 199 байт |
| SHA-256 | 06649512646AF504859288858D9DDD397F3636630E40324C937DFFA099DCB613 |
| applicationId | net.jarvis.agent |
| versionCode / versionName | 6 / 0.6.0-block6 |
| minSdk / targetSdk | 30 / 35 |

Новая внешняя зависимость Android-части в блоке 6: `androidx.work:work-runtime-ktx` 2.10.0 (WorkManager) — версия записана в `gradle/libs.versions.toml` (ADR-067). Установка на телефон не проверялась: устройство не подключалось.

### Проверка на устройстве

Телефон не подключался. Что нужно выполнить на Honor 200 Pro:

```bat
R:\Android\sdk\platform-tools\adb.exe install -r R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\platform-tools\adb.exe logcat -v brief | findstr /C:"Jarvis."
```

## Блок 7: релиз 1.0.0

Раздел описывает состояние после блока 7 (релиз). Разделы выше относятся к блокам 0–6.

### Тесты

Android:

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot
set ANDROID_HOME=R:\Android\sdk
cd /d R:\jarvis-agent
R:\Android\gradle\current\bin\gradle.bat test --rerun-tasks
```

Вывод: `BUILD SUCCESSFUL in 2m 56s`, 507 задач. По XML-отчётам `build\test-results`: 2059 разных тестов, 4118 прогонов, 91 набор, 182 файла отчётов, 0 падений. Разбивка по модулям — в таблице блока 6, числа не изменились.

Сервер:

```bat
cd /d R:\jarvis-agent\server
.venv\Scripts\python.exe -m pytest
```

Вывод: код возврата 0. По JUnit-отчёту (`--junitxml`): 409 тестов, 0 падений, 0 ошибок, 0 пропусков, 891 с. Итоговой строки `passed` в консоли нет: в `pyproject.toml` уже прописан `addopts = "-q"`, а второй `-q` в командной строке её скрывает.

### Релизная сборка

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot
set ANDROID_HOME=R:\Android\sdk
cd /d R:\jarvis-agent
R:\Android\gradle\current\bin\gradle.bat :app:assembleRelease
```

Ключ подписи — `R:\jarvis-keys\jarvis-release.jks`; путь и пароли лежат в `keystore.properties` (в `.gitignore`). Без ключа сборка падает; debug-подпись — только с `-Pjarvis.allowDebugReleaseSigning=true`. Минификация — только с `-Pjarvis.minify=true` (ADR-072).

| Что | Значение |
| --- | --- |
| Путь | R:\jarvis-agent\app\build\outputs\apk\release\app-release.apk |
| Копия в репозитории | releases\jarvis-1.0.0.apk |
| Размер | 21 419 570 байт |
| SHA-256 | 4F55C6890BCD68B62A3FC803045B3FA1599904309A339ED99F85DF15A08C76B6 |
| applicationId | net.jarvis.agent |
| versionCode / versionName | 7 / 1.0.0 |
| minSdk / targetSdk | 30 / 35 |
| Подпись | CN=Jarvis Release, OU=Owner, O=Jarvis, C=RU; SHA-256 сертификата c09d868bd2cd92670119cc5dfd1dd1a1eba8d95babcd379c3e5c96bce97738ae |

Сборка с минификацией (`-Pjarvis.minify=true`) проходит: `minifyReleaseWithR8` и `shrinkReleaseRes` отработали, APK 4 789 539 байт, `BUILD SUCCESSFUL`. На устройстве такая сборка не запускалась, поэтому в релиз не попала.

### Проверка артефакта

```bat
R:\Android\sdk\build-tools\35.0.0\aapt2.exe dump badging R:\jarvis-agent\releases\jarvis-1.0.0.apk
R:\Android\sdk\build-tools\35.0.0\apksigner.bat verify --print-certs R:\jarvis-agent\releases\jarvis-1.0.0.apk
```

Вывод: `package: name='net.jarvis.agent' versionCode='7' versionName='1.0.0'`, `minSdkVersion:'30'`, `targetSdkVersion:'35'`; `apksigner verify` — код 0, подписал CN=Jarvis Release.

### Установка на телефон

Телефон не подключался: `adb devices` пуст. Установка и приёмка — в `docs/DEVICE-ACCEPTANCE.md`:

```bat
R:\Android\sdk\platform-tools\adb.exe install -r R:\jarvis-agent\releases\jarvis-1.0.0.apk
R:\Android\sdk\platform-tools\adb.exe logcat -v brief | findstr /C:"Jarvis."
```
