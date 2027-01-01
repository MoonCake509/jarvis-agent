package net.jarvis.agent.tools.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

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

        const val VERSION = 3
        const val DB_NAME = "jarvis.db"

        /** Блок 2: таблица списков (пустой список существует без пунктов). */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `lists`(" +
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

        /**
         * passphrase != null — база открывается через SQLCipher (блок 18):
         * ключ передаётся в Room через SupportOpenHelperFactory.
         *
         * passphrase == null — только незашифрованная база. Одноаргументной
         * перегрузки больше нет (блок 19): в 1.1.0 фоновые приёмники открывали
         * зашифрованный файл без ключа, Android считал его повреждённым и
         * создавал пустую базу — данные владельца терялись.
         */
        fun build(context: Context, passphrase: ByteArray?): JarvisDatabase {
            val app = context.applicationContext
            if (passphrase == null && DbFilePlan.isEncryptedFile(app.getDatabasePath(DB_NAME))) {
                error("encrypted db opened without key")
            }
            val builder = Room.databaseBuilder(app, JarvisDatabase::class.java, DB_NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            if (passphrase != null) builder.openHelperFactory(SupportOpenHelperFactory(passphrase))
            return builder.build()
        }
    }
}
