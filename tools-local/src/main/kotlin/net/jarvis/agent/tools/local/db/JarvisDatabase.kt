package net.jarvis.agent.tools.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AlarmEntity::class,
        TimerEntity::class,
        ReminderEntity::class,
        NoteEntity::class,
        TaskEntity::class,
        ListItemEntity::class,
        ListEntity::class,
        JournalEntity::class,
        SyncMetaEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class JarvisDatabase : RoomDatabase() {

    abstract fun dao(): JarvisDao

    companion object {

        /** Блок 2: таблица списков (пустой список существует без пунктов). */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `lists` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`createdAtMillis` INTEGER NOT NULL)",
                )
            }
        }

        /** Блок 6: метки синхронизации; существующие строки получают метки при первом pending. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(JarvisSchema.CREATE_SYNC_META)
                db.execSQL(JarvisSchema.CREATE_SYNC_META_INDEX)
            }
        }

        fun build(context: Context): JarvisDatabase =
            Room.databaseBuilder(context.applicationContext, JarvisDatabase::class.java, "jarvis.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
    }
}
