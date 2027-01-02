package net.jarvis.agent

import android.content.Context
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.tools.local.NotificationAction
import net.jarvis.agent.tools.local.NotificationActions
import net.jarvis.agent.tools.local.android.JarvisAlarmReceiver
import net.jarvis.agent.tools.local.android.NotificationActionReceiver
import net.jarvis.agent.tools.local.android.SystemAlarmScheduler
import net.jarvis.agent.tools.local.db.AlarmEntity
import net.jarvis.agent.tools.local.db.DatabaseSecurity
import net.jarvis.agent.tools.local.db.DbFilePlan
import net.jarvis.agent.tools.local.db.EncryptedDatabaseOpener
import net.jarvis.agent.tools.local.db.JarvisDatabase
import net.jarvis.agent.tools.local.db.NoteEntity
import net.jarvis.agent.tools.local.db.ReminderEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.time.LocalDate

/**
 * Блок 19: сценарий аудитора на устройстве. Зашифрованная база с данными,
 * срабатывание будильника и кнопка в уведомлении — данные на месте, файл
 * остаётся зашифрованным. На коде 1.1.0 эти проверки падали: приёмники
 * открывали базу без ключа, и Android создавал пустую.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class DbWipeRegressionTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dbFile(): File = context.getDatabasePath(JarvisDatabase.DB_NAME)

    /**
     * Ожидание состояния. Запас большой: приёмник открывает зашифрованную базу
     * через AndroidKeyStore и SQLCipher, и под нагрузкой эмулятора это занимает
     * десятки секунд.
     */
    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 90_000L
        while (System.currentTimeMillis() < deadline) {
            if (runCatching(condition).getOrDefault(false)) return
            Thread.sleep(200L)
        }
        throw AssertionError("не дождались: " + what)
    }

    /**
     * Свои запущенные службы. Замены у `ActivityManager.getRunningServices` нет:
     * широковещание `AlarmRingService.ACTION_RING_STOPPED` приходит только когда
     * звонок действительно запускался, и не отличает «остановлен» от «не запущен».
     * Причина предупреждения компилятора записана в ADR-102.
     */
    @Suppress("DEPRECATION")
    private fun ringServiceIsRunning(): Boolean =
        context.getSystemService(android.app.ActivityManager::class.java)
            .getRunningServices(Int.MAX_VALUE)
            .any { it.service.className.endsWith("AlarmRingService") }

    private fun assertStillEncryptedAndIntact(marker: String) {
        assertTrue("файл базы должен существовать", dbFile().exists())
        assertTrue("файл базы должен остаться зашифрованным", DbFilePlan.isEncryptedFile(dbFile()))
        val opened = EncryptedDatabaseOpener.openExisting(context)
        assertNotNull("база должна открываться с ключом", opened)
        assertTrue("статус шифрования — Encrypted", opened!!.security is DatabaseSecurity.Encrypted)
        try {
            val notes = runBlocking { opened.database.dao().notes() }
            assertTrue("данные должны быть на месте: " + marker, notes.any { it.text == marker })
        } finally {
            opened.database.close()
        }
    }

    @Test
    fun alarmFiringKeepsEncryptedDatabase() {
        val marker = "страж-будильник-" + System.currentTimeMillis()
        val opened = EncryptedDatabaseOpener.open(context)
        assertTrue("база должна быть зашифрована", opened.security is DatabaseSecurity.Encrypted)
        val dao = opened.database.dao()
        val alarmId = runBlocking {
            dao.insertNote(NoteEntity(text = marker, createdAtMillis = System.currentTimeMillis()))
            dao.insertAlarm(
                AlarmEntity(
                    hour = 7,
                    minute = 0,
                    enabled = true,
                    daysMask = 0,
                    label = "тест блока 19",
                    dateEpochDay = LocalDate.now().toEpochDay(),
                    skipEpochDay = null,
                    createdAtMillis = System.currentTimeMillis(),
                    oneShot = false,
                ),
            )
        }
        assertTrue("файл базы должен быть зашифрован до срабатывания", DbFilePlan.isEncryptedFile(dbFile()))

        context.sendBroadcast(
            Intent(context, JarvisAlarmReceiver::class.java).apply {
                action = SystemAlarmScheduler.ACTION_ALARM
                putExtra(SystemAlarmScheduler.EXTRA_ID, alarmId)
                putExtra(SystemAlarmScheduler.EXTRA_TITLE, "Будильник")
                putExtra(SystemAlarmScheduler.EXTRA_TEXT, "тест блока 19")
            },
        )
        waitFor("разовый будильник должен быть выключен после срабатывания") {
            runBlocking { dao.alarm(alarmId)?.enabled == false }
        }
        opened.database.close()

        assertStillEncryptedAndIntact(marker)
        // Звонок останавливаем кнопкой «Отключить» — она тоже не должна стирать базу.
        context.sendBroadcast(
            Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationAction.ALARM_DISABLE.wire
                putExtra(NotificationActions.EXTRA_ID, alarmId)
            },
        )
        waitFor("звонок должен быть остановлен") { !ringServiceIsRunning() }
        assertStillEncryptedAndIntact(marker)
    }

    @Test
    fun notificationActionKeepsEncryptedDatabase() {
        val marker = "страж-кнопка-" + System.currentTimeMillis()
        val opened = EncryptedDatabaseOpener.open(context)
        val dao = opened.database.dao()
        val reminderId = runBlocking {
            dao.insertNote(NoteEntity(text = marker, createdAtMillis = System.currentTimeMillis()))
            dao.insertReminder(
                ReminderEntity(
                    triggerAtMillis = System.currentTimeMillis() - 60_000L,
                    text = "тест блока 19",
                    done = false,
                    createdAtMillis = System.currentTimeMillis(),
                ),
            )
        }

        context.sendBroadcast(
            Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationAction.REMINDER_DONE.wire
                putExtra(NotificationActions.EXTRA_ID, reminderId)
            },
        )
        waitFor("напоминание должно быть отмечено выполненным") {
            runBlocking { dao.reminder(reminderId)?.done == true }
        }
        opened.database.close()

        assertStillEncryptedAndIntact(marker)
    }

    @Test
    fun encryptedDatabaseCannotBeOpenedWithoutKey() {
        val marker = "страж-ключ-" + System.currentTimeMillis()
        val opened = EncryptedDatabaseOpener.open(context)
        runBlocking { opened.database.dao().insertNote(NoteEntity(text = marker, createdAtMillis = System.currentTimeMillis())) }
        opened.database.close()
        assertTrue(DbFilePlan.isEncryptedFile(dbFile()))

        val error = assertThrows(IllegalStateException::class.java) {
            JarvisDatabase.build(context, null)
        }
        assertTrue(
            "ожидается запрет открытия без ключа, получено: " + error.message,
            error.message?.contains("encrypted db opened without key") == true,
        )
        assertTrue("файл базы должен остаться на месте", dbFile().exists())
        assertFalse(
            "файл не должен стать обычной базой SQLite",
            DbFilePlan.isPlaintextHeader(dbFile().inputStream().use { it.readBytes() }),
        )
        assertStillEncryptedAndIntact(marker)
    }

    /**
     * Сценарий перезагрузки разбит на два запуска: BOOT_COMPLETED — защищённая
     * рассылка, из приложения её отправить нельзя, поэтому её шлёт adb
     * (проверка на эмуляторе описана в REPORT-19). Первый запуск ставит маркер,
     * второй — проверяет, что маркер и шифрование на месте.
     *
     * Порядок методов задан по имени (блок 21): на чистой установке маркера ещё
     * нет, и проверка «пережил» обязана идти после вставки. Внутри одного прогона
     * она всё равно проверяет главное — база цела после срабатывания будильника
     * и открытия приёмником.
     */
    @Test
    fun bootScenarioMarkerIsInserted() {
        val opened = EncryptedDatabaseOpener.open(context)
        try {
            val dao = opened.database.dao()
            runBlocking {
                if (dao.notes().none { it.text == BOOT_MARKER }) {
                    dao.insertNote(NoteEntity(text = BOOT_MARKER, createdAtMillis = System.currentTimeMillis()))
                }
            }
        } finally {
            opened.database.close()
        }
        assertStillEncryptedAndIntact(BOOT_MARKER)
    }

    @Test
    fun bootScenarioMarkerSurvived() {
        assertStillEncryptedAndIntact(BOOT_MARKER)
    }

    /** Срабатывание таймера и напоминания базу не трогает — и не должно. */
    @Test
    fun timerAndReminderFiringKeepEncryptedDatabase() {
        val marker = "страж-таймер-" + System.currentTimeMillis()
        val opened = EncryptedDatabaseOpener.open(context)
        runBlocking {
            opened.database.dao().insertNote(
                NoteEntity(text = marker, createdAtMillis = System.currentTimeMillis()),
            )
        }
        opened.database.close()

        for (action in listOf(SystemAlarmScheduler.ACTION_TIMER, SystemAlarmScheduler.ACTION_REMINDER)) {
            context.sendBroadcast(
                Intent(context, JarvisAlarmReceiver::class.java).apply {
                    this.action = action
                    putExtra(SystemAlarmScheduler.EXTRA_ID, 1L)
                    putExtra(SystemAlarmScheduler.EXTRA_TITLE, "Тест блока 19")
                    putExtra(SystemAlarmScheduler.EXTRA_TEXT, "тест блока 19")
                },
            )
        }
        Thread.sleep(3_000L)
        assertStillEncryptedAndIntact(marker)
    }

    private companion object {
        const val BOOT_MARKER = "блок-19-маркер-перезагрузки"
    }
}
