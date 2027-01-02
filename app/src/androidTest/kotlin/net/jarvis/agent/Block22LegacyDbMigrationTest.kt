package net.jarvis.agent

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.tools.local.AlarmLegacyMigration
import net.jarvis.agent.tools.local.db.DatabaseSecurity
import net.jarvis.agent.tools.local.db.DbFilePlan
import net.jarvis.agent.tools.local.db.EncryptedDatabaseOpener
import net.jarvis.agent.tools.local.db.JarvisDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Блок 22 (ADR-130): обновление с 1.0.x. База версии 3 (как у 1.0.8) без
 * колонки oneShot лежит незашифрованной; первый же вызов
 * [EncryptedDatabaseOpener.open] должен довести схему до 4, зашифровать файл,
 * сохранить данные и не откатиться на незашифрованную базу с предупреждением.
 */
@RunWith(AndroidJUnit4::class)
class Block22LegacyDbMigrationTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dbFile(): File = context.getDatabasePath(JarvisDatabase.DB_NAME)

    /** SQL схемы версии 4, как её создаёт Room: из неё получается версия 3. */
    private fun v4Schema(): List<String> {
        val probe = "block22-probe.db"
        context.deleteDatabase(probe)
        val db = Room.databaseBuilder(context, JarvisDatabase::class.java, probe).build()
        val statements = mutableListOf<String>()
        try {
            db.openHelper.writableDatabase
                .query(
                    "SELECT sql FROM sqlite_master WHERE sql IS NOT NULL " +
                        "AND name NOT IN ('room_master_table', 'sqlite_sequence', 'android_metadata')",
                )
                .use { cursor ->
                    while (cursor.moveToNext()) statements += cursor.getString(0)
                }
        } finally {
            db.close()
            context.deleteDatabase(probe)
        }
        return statements
    }

    /** Схема 1.0.x: та же, но без колонки oneShot в таблице будильников. */
    private fun v3Statement(sql: String): String {
        if (!sql.contains("`oneShot`")) return sql
        val withoutColumn = sql
            .replace(", `oneShot` INTEGER NOT NULL DEFAULT 0", "")
            .replace("`oneShot` INTEGER NOT NULL DEFAULT 0, ", "")
        assertFalse("колонка oneShot должна быть убрана: " + sql, withoutColumn.contains("oneShot"))
        return withoutColumn
    }

    private fun createLegacyPlaintext(name: String, schema: List<String>) {
        context.deleteDatabase(name)
        val dir = dbFile().parentFile!!
        for (suffix in listOf(".bak", ".plain", ".new", ".new-wal", ".new-shm")) {
            File(dir, name + suffix).delete()
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(3) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            for (statement in schema) db.execSQL(v3Statement(statement))
                        }

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    },
                )
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO `notes` (`text`, `createdAtMillis`) VALUES (?, ?)",
                arrayOf<Any?>("заметка из 1.0.8", 111L),
            )
            db.execSQL(
                "INSERT INTO `reminders` (`triggerAtMillis`, `text`, `done`, `createdAtMillis`) " +
                    "VALUES (?, ?, ?, ?)",
                arrayOf<Any?>(123456L, "напоминание из 1.0.8", 0, 111L),
            )
            db.execSQL(
                "INSERT INTO `alarms` (`hour`, `minute`, `enabled`, `daysMask`, `label`, " +
                    "`dateEpochDay`, `skipEpochDay`, `createdAtMillis`) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any?>(
                    7,
                    30,
                    1,
                    0,
                    "старый будильник",
                    null,
                    null,
                    AlarmLegacyMigration.CUTOFF_MILLIS - 1_000L,
                ),
            )
            db.execSQL(
                "INSERT INTO `sync_meta` (`type`, `localId`, `remoteId`, `localUpdatedAtMillis`, " +
                    "`version`, `baseVersion`, `dirty`, `deleted`, `lastPushedHash`) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any?>("alarm", 1L, "test-dev:alarm:1", 1_000L, 1L, 1L, 0, 0, ""),
            )
        } finally {
            helper.close()
        }
    }

    private fun pragmaInt(db: SupportSQLiteDatabase, pragma: String): Int =
        db.query(pragma).use { cursor ->
            assertTrue("нет строки " + pragma, cursor.moveToFirst())
            cursor.getInt(0)
        }

    @Test
    fun legacyPlaintextDatabaseIsEncryptedAndMigratedOnFirstOpen() {
        val name = JarvisDatabase.DB_NAME
        createLegacyPlaintext(name, v4Schema())

        // До миграции: обычный SQLite, версия 3, колонки oneShot нет.
        val file = dbFile()
        assertTrue("база 1.0.x должна быть незашифрованной", DbFilePlan.isPlaintextHeader(file.readBytes()))
        val legacy = android.database.sqlite.SQLiteDatabase.openDatabase(
            file.absolutePath,
            null,
            android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
        )
        try {
            assertEquals(3, legacy.rawQuery("PRAGMA user_version", null).use { c -> c.moveToFirst(); c.getInt(0) })
            val legacyColumns = legacy.rawQuery("PRAGMA table_info(`alarms`)", null).use { c ->
                val names = mutableListOf<String>()
                while (c.moveToNext()) names += c.getString(1)
                names
            }
            assertFalse("в схеме 1.0.x нет oneShot", legacyColumns.contains("oneShot"))
        } finally {
            legacy.close()
        }

        // Первый запуск после обновления: сразу зашифрованная база без предупреждения.
        val first = EncryptedDatabaseOpener.open(context)
        try {
            assertTrue(
                "первый запуск должен сразу перенести базу в зашифрованную, получено: " + first.security,
                first.security is DatabaseSecurity.MigratedToEncrypted,
            )
            assertTrue("файл базы должен быть зашифрован", DbFilePlan.isEncryptedFile(file))
            assertFalse(
                "файл не должен начинаться с заголовка SQLite",
                DbFilePlan.isPlaintextHeader(file.readBytes()),
            )
            val db = first.database.openHelper.writableDatabase
            assertEquals("версия схемы после миграции", 4, pragmaInt(db, "PRAGMA user_version"))
            val columns = db.query("PRAGMA table_info(`alarms`)").use { cursor ->
                val names = mutableListOf<String>()
                while (cursor.moveToNext()) names += cursor.getString(1)
                names
            }
            assertTrue("колонка oneShot должна быть создана", columns.contains("oneShot"))

            val dao = first.database.dao()
            val notes = runBlocking { dao.notes() }
            assertEquals("заметка из 1.0.8", listOf("заметка из 1.0.8"), notes.map { it.text })
            val reminders = runBlocking { dao.reminders() }
            assertEquals(1, reminders.size)
            assertEquals("напоминание из 1.0.8", reminders.single().text)
            val alarms = runBlocking { dao.alarms() }
            val alarm = alarms.single()
            assertEquals("старый будильник", alarm.label)
            assertEquals("старый будильник без даты и дней становится ежедневным", AlarmLegacyMigration.EVERY_DAY_MASK, alarm.daysMask)
            assertFalse("старый будильник не разовый", alarm.oneShot)
            val meta = runBlocking { dao.syncMeta("alarm", alarm.id) }
            assertNotNull(meta)
            assertTrue("миграция помечает изменённый будильник к отправке", meta!!.dirty)
        } finally {
            first.database.close()
        }

        // Второй запуск: база уже зашифрована, ключ и данные на месте.
        val second = EncryptedDatabaseOpener.open(context)
        try {
            assertTrue("повторный запуск — Encrypted", second.security is DatabaseSecurity.Encrypted)
            assertNotNull("ключ должен остаться доступен", second.key)
            assertEquals(1, runBlocking { second.database.dao().notes().size })
        } finally {
            second.database.close()
        }
        assertFalse("временный .bak должен быть удалён", File(file.parentFile, name + ".bak").exists())
        assertFalse("временный .plain должен быть удалён", File(file.parentFile, name + ".plain").exists())
        assertFalse("временный .new должен быть удалён", File(file.parentFile, name + ".new").exists())
    }
}
