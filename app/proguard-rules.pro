# Блок 18, пункт 5: правила R8 для релизной сборки.

# Нативный мост tinyasr: класс и методы регистрируются в JNI_OnLoad по именам.
-keep class net.jarvis.agent.voice.tinyasr.TinyAsrNative { *; }

# TDLib: объекты TdApi создаёт и читает нативная часть (libtdjni.so).
-keep class org.drinkless.tdlib.** { *; }
-dontwarn org.drinkless.tdlib.**

# SQLCipher: имена классов обёртки нужны нативной библиотеке.
-keep class net.zetetic.database.** { *; }
-dontwarn net.zetetic.**

# Room: база, сущности и DAO создаются по аннотациям.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

# Health Connect: классы клиента читает системный слой.
-keep class androidx.health.connect.client.** { *; }

# Виджет, плитка и сервисы объявлены в манифесте: их правила добавляет AGP.
# Номера строк оставляем: по ним читаются отчёты о падениях.
-keepattributes SourceFile,LineNumberTable
