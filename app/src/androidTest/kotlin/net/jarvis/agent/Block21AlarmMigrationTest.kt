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
import net.jarvis.agent.tools.local.db.JarvisDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Блок 21 (M7): миграция базы 3 → 4 на устройстве. База версии 3 собирается
 * вручную из схемы, которую создаёт Room, но без колонки `oneShot`; затем её
 * открывает Room с зарегистрированной миграцией. Старые будильники без даты и
 * без дней недели становятся «каждый день», новые разовые получают признак,
 * изменённые строки помечаются к отправке.
 */
@RunWith(AndroidJUnit4::class)
class Block21AlarmMigrationTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** SQL схемы версии 4, как её создаёт Room: эталон, из которого получается версия 3. */
    private fun v4Schema(): List<String> {
        val probe = "block21-probe.db"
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

    /** Схема версии 3: та же, но без колонки `oneShot` в таблице будильников. */
    private fun v3Statement(sql: String): String {
        if (!sql.contains("`oneShot`")) return sql
        val withoutColumn = sql
            .replace(", `oneShot` INTEGER NOT NULL DEFAULT 0", "")
            .replace("`oneShot` INTEGER NOT NULL DEFAULT 0, ", "")
        assertFalse("колонка oneShot должна быть убрана: " + sql, withoutColumn.contains("oneShot"))
        return withoutColumn
    }

    private fun createV3(name: String, schema: List<String>) {
        context.deleteDatabase(name)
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
            insertAlarm(db, 1L, daysMask = 0, dateEpochDay = null, createdAtMillis = AlarmLegacyMigration.CUTOFF_MILLIS - 1_000L)
            insertAlarm(db, 2L, daysMask = 0, dateEpochDay = null, createdAtMillis = AlarmLegacyMigration.CUTOFF_MILLIS + 1_000L)
            insertAlarm(db, 3L, daysMask = 0, dateEpochDay = 20_000L, createdAtMillis = AlarmLegacyMigration.CUTOFF_MILLIS - 1_000L)
            insertAlarm(db, 4L, daysMask = 0b0011111, dateEpochDay = null, createdAtMillis = AlarmLegacyMigration.CUTOFF_MILLIS - 1_000L)
            for (id in 1L..4L) {
                db.execSQL(
                    "INSERT INTO `sync_meta` (`type`, `localId`, `remoteId`, `localUpdatedAtMillis`, " +
                        "`version`, `baseVersion`, `dirty`, `deleted`, `lastPushedHash`) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any?>("alarm", id, "test-dev:alarm:" + id, 1_000L, 1L, 1L, 0, 0, ""),
                )
            }
        } finally {
            helper.close()
        }
    }

    private fun insertAlarm(
        db: SupportSQLiteDatabase,
        id: Long,
        daysMask: Int,
        dateEpochDay: Long?,
        createdAtMillis: Long,
    ) {
        db.execSQL(
            "INSERT INTO `alarms` (`id`, `hour`, `minute`, `enabled`, `daysMask`, `label`, " +
                "`dateEpochDay`, `skipEpochDay`, `createdAtMillis`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf<Any?>(id, 7, 0, 1, daysMask, "будильник " + id, dateEpochDay, null, createdAtMillis),
        )
    }

    @Test
    fun migration3To4MarksLegacyAlarmsDailyAndNewOnesOneShot() {
        val name = "block21-migration.db"
        createV3(name, v4Schema())

        val db = Room.databaseBuilder(context, JarvisDatabase::class.java, name)
            .addMigrations(JarvisDatabase.MIGRATION_1_2, JarvisDatabase.MIGRATION_2_3, JarvisDatabase.MIGRATION_3_4)
            .build()
        try {
            val dao = db.dao()
            val alarms = runBlocking { dao.alarms() }.associateBy { it.id }

            val legacy = alarms.getValue(1L)
            assertEquals("старый будильник становится ежедневным", AlarmLegacyMigration.EVERY_DAY_MASK, legacy.daysMask)
            assertFalse(legacy.oneShot)

            val oneShot = alarms.getValue(2L)
            assertEquals(0, oneShot.daysMask)
            assertTrue("новый разовый получает признак", oneShot.oneShot)

            val withDate = alarms.getValue(3L)
            assertEquals(0, withDate.daysMask)
            assertFalse(withDate.oneShot)
            assertEquals(20_000L, withDate.dateEpochDay)

            val withDays = alarms.getValue(4L)
            assertEquals(0b0011111, withDays.daysMask)
            assertFalse(withDays.oneShot)

            val meta = runBlocking { dao.syncMetaByType("alarm") }.associateBy { it.localId }
            assertTrue("изменённые строки помечены к отправке", meta.getValue(1L).dirty)
            assertTrue(meta.getValue(2L).dirty)
            assertFalse("остальные строки миграция не трогает", meta.getValue(3L).dirty)
            assertFalse(meta.getValue(4L).dirty)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}