package net.jarvis.agent.tools.local.db

import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

/** В каком состоянии шифрования база открыта (блок 18). */
sealed class DatabaseSecurity {
    object Encrypted : DatabaseSecurity()
    object MigratedToEncrypted : DatabaseSecurity()
    data class Plaintext(val reason: String) : DatabaseSecurity()
}

class OpenedDatabase(val database: JarvisDatabase, val security: DatabaseSecurity)

/**
 * Открытие базы с шифрованием SQLCipher. Существующая незашифрованная база
 * переносится в зашифрованную (sqlcipher_export) с проверкой целостности;
 * если перенос или открытие не удались, база остаётся прежней и приложение
 * честно сообщает, что она не зашифрована.
 */
object EncryptedDatabaseOpener {

    fun open(context: Context): OpenedDatabase {
        val app = context.applicationContext
        loadNative()
        val file = app.getDatabasePath(JarvisDatabase.DB_NAME)
        val header = if (file.exists()) {
            file.inputStream().use { stream -> ByteArray(16).also { stream.read(it) } }
        } else {
            null
        }
        return when (DbFilePlan.plan(file.exists(), header)) {
            DbOpenPlan.CREATE_ENCRYPTED, DbOpenPlan.OPEN_ENCRYPTED -> {
                val key = KeystoreDbKey.loadOrCreate(app)
                OpenedDatabase(JarvisDatabase.build(app, key), DatabaseSecurity.Encrypted)
            }
            DbOpenPlan.MIGRATE_PLAINTEXT -> openAfterMigration(app, file)
        }
    }

    private fun openAfterMigration(context: Context, file: File): OpenedDatabase {
        val dir = file.parentFile ?: return plaintext(context, "нет папки базы данных")
        val key = KeystoreDbKey.loadOrCreate(context)
        val failure = migrate(file, dir, key)
        if (failure != null) return plaintext(context, failure)
        val database = JarvisDatabase.build(context, key)
        val opened = runCatching { database.openHelper.writableDatabase }.isSuccess
        if (opened) {
            File(dir, JarvisDatabase.DB_NAME + ".bak").delete()
            return OpenedDatabase(database, DatabaseSecurity.MigratedToEncrypted)
        }
        runCatching { database.close() }
        file.delete()
        File(dir, JarvisDatabase.DB_NAME + ".bak").renameTo(file)
        return plaintext(context, "зашифрованная база не открылась, оставлена прежняя")
    }

    private fun plaintext(context: Context, reason: String): OpenedDatabase =
        OpenedDatabase(JarvisDatabase.build(context, null), DatabaseSecurity.Plaintext(reason))

    private fun loadNative() {
        runCatching { System.loadLibrary("sqlcipher") }
    }

    /** null — перенос выполнен и файл базы уже зашифрован. */
    private fun migrate(file: File, dir: File, key: ByteArray): String? {
        val name = JarvisDatabase.DB_NAME
        val plain = File(dir, name + ".plain")
        val fresh = File(dir, name + ".new")
        val backup = File(dir, name + ".bak")
        return try {
            listOf(plain, fresh, File(dir, name + ".new-wal"), File(dir, name + ".new-shm")).forEach { it.delete() }
            // Старая база могла быть в режиме WAL: сначала слить журнал в основной файл.
            val legacy = android.database.sqlite.SQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READWRITE,
            )
            legacy.rawQuery("PRAGMA wal_checkpoint(FULL)", null).close()
            legacy.close()
            file.copyTo(plain, overwrite = true)
            fresh.createNewFile()
            val database = SQLiteDatabase.openDatabase(
                fresh.absolutePath,
                key,
                null,
                SQLiteDatabase.OPEN_READWRITE,
                null,
            )
            database.execSQL("ATTACH DATABASE '" + plain.absolutePath + "' AS plaintext KEY ''")
            database.rawQuery("SELECT sqlcipher_export('main', 'plaintext')", null).use { it.moveToFirst() }
            database.execSQL("DETACH DATABASE plaintext")
            database.execSQL("PRAGMA user_version = " + JarvisDatabase.VERSION)
            database.close()
            val header = fresh.inputStream().use { stream -> ByteArray(16).also { stream.read(it) } }
            if (DbFilePlan.isPlaintextHeader(header)) return "перенос не дал зашифрованный файл"
            val check = SQLiteDatabase.openDatabase(
                fresh.absolutePath,
                key,
                null,
                SQLiteDatabase.OPEN_READONLY,
                null,
            )
            val intact = check.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                cursor.moveToFirst() && cursor.getString(0) == "ok"
            }
            check.close()
            if (!intact) return "проверка целостности перенесённой базы не прошла"
            File(dir, name + "-wal").delete()
            File(dir, name + "-shm").delete()
            File(dir, name + "-journal").delete()
            backup.delete()
            if (!file.renameTo(backup)) return "не удалось сохранить прежнюю базу"
            if (!fresh.renameTo(file)) {
                backup.renameTo(file)
                return "не удалось подменить файл базы"
            }
            plain.delete()
            null
        } catch (e: Exception) {
            runCatching { plain.delete() }
            runCatching { fresh.delete() }
            e.message ?: e.javaClass.simpleName
        }
    }
}
