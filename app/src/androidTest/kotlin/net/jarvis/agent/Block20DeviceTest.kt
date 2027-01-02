package net.jarvis.agent

import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.AddressVerdict
import net.jarvis.agent.core.NetworkAddress
import net.jarvis.agent.settings.AppSettings
import net.jarvis.agent.settings.SharedPreferencesSettingsStore
import net.jarvis.agent.stt.TinyAsrLauncher
import net.jarvis.agent.tools.local.AlarmRules
import net.jarvis.agent.tools.local.NotificationAction
import net.jarvis.agent.tools.local.NotificationActions
import net.jarvis.agent.tools.local.ScheduleResult
import net.jarvis.agent.tools.local.android.AlarmRingService
import net.jarvis.agent.tools.local.android.DeviceProtectedAlarmCache
import net.jarvis.agent.tools.local.android.JarvisAlarmReceiver
import net.jarvis.agent.tools.local.android.NotificationActionReceiver
import net.jarvis.agent.tools.local.android.SystemAlarmScheduler
import net.jarvis.agent.tools.local.db.AlarmEntity
import net.jarvis.agent.tools.local.db.EncryptedDatabaseOpener
import net.jarvis.agent.tools.local.db.RoomLocalStore
import net.jarvis.agent.widget.MicWidgetContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.time.LocalDateTime

/**
 * Блок 20 на устройстве: разовый будильник без дней недели («на 7 утра»)
 * звонит один раз, ежедневный переставляется сам, http:// работает ровно к
 * тем адресам, которые настройки принимают, а захват с виджета, плитки и
 * кнопки питания заканчивается сам и не падает (ADR-109, ADR-111, ADR-112).
 *
 * Признак срабатывания — не таймер, а состояние: запись в базе и копия
 * расписания в защищённом хранилище устройства, которую пишет планировщик.
 */
@RunWith(AndroidJUnit4::class)
class Block20DeviceTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun shell(command: String): String {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor)
            .bufferedReader()
            .use { reader -> reader.readText() }
    }

    /**
     * Ожидание состояния. Запас большой: на эмуляторе приёмник будильника
     * открывает зашифрованную базу через AndroidKeyStore и SQLCipher, и под
     * нагрузкой это занимает десятки секунд — состояние приходит позже, но
     * приходит.
     */
    private fun waitFor(what: String, timeoutMillis: Long = 90_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (runCatching(condition).getOrDefault(false)) return
            Thread.sleep(200L)
        }
        throw AssertionError("не дождались: " + what)
    }

    /**
     * Свои запущенные службы. Замены у `ActivityManager.getRunningServices` нет:
     * широковещание `AlarmRingService.ACTION_RING_STOPPED` приходит только когда
     * звонок действительно запускался (ADR-102).
     */
    @Suppress("DEPRECATION")
    private fun ringServiceIsRunning(): Boolean =
        context.getSystemService(android.app.ActivityManager::class.java)
            .getRunningServices(Int.MAX_VALUE)
            .any { it.service.className.endsWith("AlarmRingService") }

    private fun fire(alarmId: Long, label: String) {
        context.sendBroadcast(
            Intent(context, JarvisAlarmReceiver::class.java).apply {
                action = SystemAlarmScheduler.ACTION_ALARM
                putExtra(SystemAlarmScheduler.EXTRA_ID, alarmId)
                putExtra(SystemAlarmScheduler.EXTRA_TITLE, "Будильник")
                putExtra(SystemAlarmScheduler.EXTRA_TEXT, label)
            },
        )
    }

    private fun stopRing(alarmId: Long) {
        context.sendBroadcast(
            Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationAction.ALARM_DISABLE.wire
                putExtra(NotificationActions.EXTRA_ID, alarmId)
            },
        )
        waitFor("звонок должен быть остановлен") { !ringServiceIsRunning() }
    }

    private fun insertAlarm(daysMask: Int, label: String, oneShot: Boolean = false): Long {
        val opened = EncryptedDatabaseOpener.open(context)
        return try {
            runBlocking {
                opened.database.dao().insertAlarm(
                    AlarmEntity(
                        hour = 7,
                        minute = 0,
                        enabled = true,
                        daysMask = daysMask,
                        label = label,
                        dateEpochDay = null,
                        skipEpochDay = null,
                        createdAtMillis = System.currentTimeMillis(),
                        oneShot = oneShot,
                    ),
                )
            }
        } finally {
            opened.database.close()
        }
    }

    @Test
    fun oneShotAlarmWithoutDaysIsDisabledAfterFiring() {
        // Блок 21 (M7): «на 7 утра» создаётся с явным признаком разового —
        // без него будильник без даты и без дней считается старым ежедневным.
        val alarmId = insertAlarm(daysMask = 0, label = "блок 20: на 7 утра", oneShot = true)
        Log.i(TAG, "oneShotId=" + alarmId)
        val opened = EncryptedDatabaseOpener.open(context)
        try {
            val store = RoomLocalStore(opened.database.dao())
            val scheduler = SystemAlarmScheduler(context)
            val cache = DeviceProtectedAlarmCache(context.applicationContext)
            val alarm = runBlocking { store.alarm(alarmId) }
            assertNotNull("будильник должен быть в базе", alarm)
            assertNull("«на 7 утра» создаётся без даты", alarm!!.dateEpochDay)
            assertEquals("и без дней недели", 0, alarm.daysMask)
            assertTrue("разовый будильник помечен явно", alarm.oneShot)
            assertEquals(
                "разовый будильник должен встать в планировщик",
                ScheduleResult.Scheduled,
                scheduler.scheduleAlarm(alarm),
            )
            assertTrue("копия расписания должна содержать будильник", cache.alarms().any { it.id == alarmId })

            fire(alarmId, "блок 20: на 7 утра")

            waitFor("разовый будильник должен быть выключен и снят с расписания") {
                runBlocking { store.alarm(alarmId)?.enabled == false } &&
                    cache.alarms().none { it.id == alarmId }
            }
            val after = runBlocking { store.alarm(alarmId) }
            assertNotNull(after)
            assertFalse("разовый будильник выключен", after!!.enabled)
            assertNull(
                "следующего срабатывания быть не должно",
                AlarmRules.nextOccurrence(after, LocalDateTime.now()),
            )
            stopRing(alarmId)
        } finally {
            opened.database.close()
        }
    }

    @Test
    fun dailyAlarmIsRescheduledAfterFiring() {
        val alarmId = insertAlarm(daysMask = 0b1111111, label = "блок 20: каждый день")
        Log.i(TAG, "dailyId=" + alarmId)
        val opened = EncryptedDatabaseOpener.open(context)
        try {
            val store = RoomLocalStore(opened.database.dao())
            val cache = DeviceProtectedAlarmCache(context.applicationContext)
            assertTrue(
                "до срабатывания будильник не стоял в расписании",
                cache.alarms().none { it.id == alarmId },
            )

            fire(alarmId, "блок 20: каждый день")

            waitFor("ежедневный будильник должен встать на следующее срабатывание") {
                cache.alarms().any { it.id == alarmId }
            }
            val after = runBlocking { store.alarm(alarmId) }
            assertNotNull(after)
            assertTrue("ежедневный будильник остаётся включённым", after!!.enabled)
            val next = AlarmRules.nextOccurrence(after, LocalDateTime.now())
            assertNotNull("следующее срабатывание должно быть", next)
            assertTrue("следующее срабатывание — в будущем", next!!.isAfter(LocalDateTime.now()))
            // Звонок останавливаем без кнопки «Отключить»: она бы выключила
            // будильник, а проверяем, что ежедневный остался в расписании.
            AlarmRingService.stop(context)
            waitFor("звонок должен быть остановлен") { !ringServiceIsRunning() }
            assertTrue("будильник должен остаться в расписании", cache.alarms().any { it.id == alarmId })
            Log.i(TAG, "dumpsysAlarm=" + shell("dumpsys alarm").lines().filter { it.contains("jarvis") }.joinToString(" | "))
        } finally {
            opened.database.close()
        }
    }

    @Test
    fun cleartextToLocalhostWorksAndPrivateAddressIsRejected() {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val thread = Thread {
            runCatching {
                val socket = server.accept()
                val input = socket.getInputStream().bufferedReader()
                while (true) {
                    val line = input.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val body = "ok"
                socket.getOutputStream().write(
                    (
                        "HTTP/1.1 200 OK\r\nContent-Length: " + body.length +
                            "\r\nConnection: close\r\n\r\n" + body
                        ).toByteArray(),
                )
                socket.getOutputStream().flush()
                socket.close()
            }
        }
        thread.isDaemon = true
        thread.start()
        try {
            assertTrue(NetworkAddress.check("http://127.0.0.1:" + port) is AddressVerdict.Ok)
            assertTrue(NetworkAddress.check("http://localhost:" + port) is AddressVerdict.Ok)
            assertTrue(NetworkAddress.check("http://homeassistant.local:" + port) is AddressVerdict.Ok)
            assertTrue(NetworkAddress.check("https://example.com") is AddressVerdict.Ok)
            assertTrue(NetworkAddress.check("http://192.168.1.10:" + port) is AddressVerdict.Reject)
            assertTrue(NetworkAddress.check("http://10.0.0.5:" + port) is AddressVerdict.Reject)
            assertTrue(NetworkAddress.check("http://homeassistant:" + port) is AddressVerdict.Reject)
            assertTrue(NetworkAddress.check("http://example.com:" + port) is AddressVerdict.Reject)

            val connection = URL("http://127.0.0.1:" + port + "/ping").openConnection() as HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            assertEquals("запрос к localhost по http:// должен пройти", 200, connection.responseCode)
            assertEquals("ok", connection.inputStream.bufferedReader().readText())
            connection.disconnect()
        } finally {
            runCatching { server.close() }
        }
    }

    /**
     * Тот же вход, что у виджета, плитки и кнопки питания. Запись должна
     * закончиться сама: с офлайн-движком — по тишине или по таймауту ожидания
     * речи (ADR-112), без модели — честным отказом. Молча пропасть команда не
     * может: активность закрывается с тостом.
     */
    @Test
    fun captureFromWidgetEndsByItselfWithoutCrash() {
        shell("pm grant " + context.packageName + " android.permission.RECORD_AUDIO")
        val settings = SharedPreferencesSettingsStore(context)
        settings.save(settings.load().copy(sttEngine = AppSettings.STT_TINYASR))
        try {
            val launcher = TinyAsrLauncher(context)
            Log.i(TAG, "tinyAsrStatusBefore=" + launcher.status())
            if (!launcher.ready()) {
                val failure = runBlocking { launcher.download() }
                Log.i(TAG, "tinyAsrDownload=" + (failure ?: "ok"))
            }
            val ready = launcher.ready()
            Log.i(TAG, "tinyAsrReady=" + ready + " status=" + launcher.status())

            context.startActivity(
                Intent("net.jarvis.agent.action.WIDGET_VOICE_CAPTURE")
                    .setClassName(context.packageName, "net.jarvis.agent.widget.VoiceCaptureActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )

            // С офлайн-движком запись кончается сама — по тишине или по предельной
            // длине, а активность дополнительно закрывается своим таймаутом. Без
            // модели — сразу честным отказом. Запас нужен на запуск процесса и
            // загрузку модели: на нагруженном эмуляторе активность создаётся
            // десятки секунд, и таймаут захвата отсчитывается уже после этого.
            val limit = if (ready) MicWidgetContract.CAPTURE_TIMEOUT_MILLIS + 120_000L else 120_000L
            var lastDump = ""
            var finished = false
            val deadline = System.currentTimeMillis() + limit
            while (System.currentTimeMillis() < deadline && !finished) {
                lastDump = runCatching { shell("dumpsys activity activities") }.getOrDefault("")
                finished = !lastDump.contains("VoiceCaptureActivity")
                if (!finished) Thread.sleep(200L)
            }
            if (!finished) {
                // Что именно осталось в списке активностей — запись или только
                // намерение задачи: без этого провал не разобрать.
                Log.i(
                    TAG,
                    "captureStillRunning=true lines=" +
                        lastDump.lines().filter { it.contains("VoiceCaptureActivity") }.joinToString(" | "),
                )
            }
            assertTrue("захват должен завершиться сам", finished)
            Log.i(TAG, "captureFinished=true tinyAsrReady=" + ready)
        } finally {
            // Запись не должна уйти в следующие тесты, если ожидание не дошло.
            runCatching { (context.applicationContext as JarvisApp).container.controller.stopVoice() }
            settings.save(settings.load().copy(sttEngine = AppSettings.STT_SYSTEM))
        }
    }

    private companion object {
        const val TAG = "Jarvis.block20"
    }
}