# Этап 0: что проверено и что требует телефона

Дорожная карта spec §7 требует на этапе 0 проверить рабочие допущения до основного кода. Ниже — факты, полученные без телефона, и чек-лист того, что без телефона не проверить.

## Часть A. Проверено без телефона

### Тулчейн и сборка

| Проверка | Команда | Результат |
| --- | --- | --- |
| Gradle | `gradle.bat --version` | Gradle 8.11.1, Launcher JVM 21.0.12.1 |
| Платформа SDK | `dir /b R:\Android\sdk\platforms` | android-35 |
| Build-tools | `dir /b R:\Android\sdk\build-tools` | 34.0.0, 35.0.0 |
| Сборка | `gradle.bat :app:assembleDebug` | BUILD SUCCESSFUL, 2 мин 4 с |
| Повторная сборка | то же | BUILD SUCCESSFUL, 4,3 с, всё UP-TO-DATE |
| Тесты | `gradle.bat test` | BUILD SUCCESSFUL, 32,3 с, тестов пока нет |
| APK | `aapt2 dump badging` | versionCode 1, minSdk 30, targetSdk 35, label «Джарвис» |
| Подпись | `apksigner verify --print-certs` | код 0, CN=Android Debug |
| Телефон | `adb devices` | список пуст |

Подробности сборки — в [BUILD.md](BUILD.md).

### Зависимости и доступность

| Что | Как проверялось | Результат |
| --- | --- | --- |
| Репозиторий Google | `GET https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/8.7.3/gradle-8.7.3.pom` | 200 |
| Maven Central | `GET .../org/jetbrains/kotlin/kotlin-stdlib/2.0.21/kotlin-stdlib-2.0.21.pom` | 200 |
| Shizuku API | `GET .../dev/rikka/shizuku/api/maven-metadata.xml` | 200 |
| Shizuku provider | `GET .../dev/rikka/shizuku/provider/maven-metadata.xml` | 200 |
| Shizuku releases | `GET https://github.com/RikkaApps/Shizuku/releases` | 200 |
| TinyASR | `GET https://huggingface.co/TelegramMessenger/TinyASR` | 200 |
| Модель en/ru/uk | `GET /api/models/TelegramMessenger/TinyASR/tree/main/models` | `models/en-ru-uk.tzf.gz`, 35 815 690 байт |
| Модель VAD | то же | `models/silero_vad.onnx.gz`, 38 749 394 байт |
| Лицензия TinyASR | `GET .../raw/main/LICENSE` | Apache License 2.0 (в spec указана GPL-3.0+, см. ADR-007) |
| TDLib на Maven Central | `GET .../org/drinkless/tdlib/maven-metadata.xml` | 404 (см. ADR-008) |

Итог: всё, что нужно для этапа 1, доступно; расхождения зафиксированы в ADR.

## Часть B. Требует телефона

Телефон: Honor 200 Pro (Snapdragon 8s Gen 3), MagicOS 9/10. Перед началом: включить «Отладку по USB», подключить кабелем, на телефоне подтвердить отпечаток ключа.

`adb` ниже — это `R:\Android\sdk\platform-tools\adb.exe`. Команды даны для cmd на сервере.

### 1. Подключение и версия системы

```bat
adb devices
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
```

Записать: модель, версию Android, уровень API. Ожидаемо: Honor 200 Pro, Android 15 или 16.

### 2. Установка и запуск

```bat
adb install -r R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
adb shell pm list packages | findstr jarvis
adb shell dumpsys package net.jarvis.agent | findstr versionCode
adb shell am start -n net.jarvis.agent/.MainActivity
```

Записать: установился ли APK, открывается ли экран-заглушка, совпадает ли versionCode с 1.

### 3. Accessibility Service

Сервиса в сборке блока 0 ещё нет — он появится на этапе 1. Сейчас проверяется среда: включается ли сервис для sideload-приложения и не мешает ли restricted settings.

```bat
adb shell settings get secure enabled_accessibility_services
adb shell dumpsys accessibility
```

Вручную: Настройки → Специальные возможности → Установленные службы → включить службу Джарвиса. Если пункт заблокирован, сначала Настройки → Приложения → Джарвис → «Разрешить ограниченные настройки».

Записать: включилась ли служба, какие предупреждения показывает система.

### 4. Shizuku

```bat
adb shell dumpsys package moe.shizuku.privileged.api | findstr versionName
adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh
adb shell ps -A | findstr shizuku
```

Записать: запустился ли Shizuku через adb, переживает ли перезагрузку (см. пункт 8), работает ли переключение Wi-Fi из приложения.

### 5. Ассистент по умолчанию

```bat
adb shell settings get secure assistant
adb shell cmd role add-role-holder android.app.role.ASSISTANT net.jarvis.agent
adb shell settings get secure assistant
```

Если `cmd role` недоступен на этой прошивке — назначить вручную: Настройки → Приложения → Приложения по умолчанию → Цифровой помощник.

Записать: открывается ли Джарвис по долгому нажатию кнопки питания, с заблокированного ли экрана, с какой задержкой.

### 6. TinyASR на голосе

Замер возможен только с кодом модуля voice (этап 1). Сейчас готовим окружение:

```bat
adb shell pm list features | findstr microphone
adb push models\en-ru-uk.tzf.gz /sdcard/Download/
adb push models\silero_vad.onnx.gz /sdcard/Download/
adb shell ls -l /sdcard/Download/
```

Записать на этапе 1: задержка от конца фразы до ответа, качество на русском в тишине и в шуме, словарь имён.

### 7. Системный синтез речи

```bat
adb shell settings get secure tts_default_synth
adb shell dumpsys package com.google.android.tts | findstr versionName
```

Вручную: Настройки → Специальные возможности → Синтез речи → проверить, что выбран русский голос и что он работает в режиме полёта.

Записать: какой движок установлен, есть ли русский офлайн-голос, устраивает ли качество.

### 8. Будильник после перезагрузки

```bat
adb shell dumpsys alarm | findstr jarvis
adb reboot
adb shell dumpsys alarm | findstr jarvis
adb shell dumpsys deviceidle
```

Записать: восстановился ли будильник после перезагрузки, работает ли он до первой разблокировки, выживает ли при экономии батареи.

### 9. Фоновые ограничения оболочки

```bat
adb shell dumpsys battery
adb shell cmd deviceidle force-idle
adb shell dumpsys deviceidle
```

Вручную: Настройки → Батарея → Запуск приложений → Джарвис → разрешить автозапуск и работу в фоне.

Записать: выгружает ли оболочка фоновую службу, через сколько минут.

### 10. Защитные механизмы

Вручную, без adb:

- Play Protect: не блокирует ли установку, какие предупреждения показывает.
- Advanced Protection: должен быть выключен (иначе Accessibility ограничивается проверенными инструментами).
- Установка из неизвестных источников: разрешена ли для adb и для файлового менеджера.

Записать: что именно мешает, если мешает.

## Критерий готовности этапа 0

Все десять пунктов заполнены фактами, расхождения записаны в ADR, а решение по спорным местам (Shizuku против Accessibility, TinyASR против системного распознавателя) принято до начала этапа 1.
