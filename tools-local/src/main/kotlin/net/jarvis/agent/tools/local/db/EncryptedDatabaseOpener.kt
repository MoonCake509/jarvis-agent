package net.jarvis.agent.tools.local.db

import android.content.Context
import net.jarvis.agent.core.JarvisLog
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

/** В каком состоянии шифрования база открыта (блок 18). */
sealed class DatabaseSecurity {
    object Encrypted : DatabaseSecurity()
    object MigratedToEncrypted : DatabaseSecurity()
    data class Plaintext(val reason: String) : DatabaseSecurity()
}

class OpenedDatabase(
    val database: JarvisDatabase,
    val security: DatabaseSecurity,
    /** Ключ, которым открыта база; null — база не зашифрована. */
    val key: ByteArray? = null,
)

/**
 * Открытие базы с шифрованием SQLCipher. Существующая незашифрованная база
 * переносится в зашифрованную (sqlcipher_export) с проверкой целостности;
 * если перенос или открытие не удались, база остаётся прежней и приложение
 * честно сообщает, что она не зашифрована.
 *
 * Блок 19: открывать зашифрованный файл можно только с его ключом. Перед тем
 * как отдать ключ Room, ключ проверяется пробой SQLCipher с обработчиком
 * повреждения, который не удаляет файл.
 *
 * Блок 22 (ADR-130): перенос незашифрованной базы 1.0.x сначала доводит её
 * миграциями Room до актуальной схемы и только затем шифрует. Версия из
 * старого файла переносится как есть, а не подменяется версией 4.
 */
object EncryptedDatabaseOpener {

    /** Обработчик повреждения, который не трогает файл базы (блок 19). */
    private val keepFile: DatabaseErrorHandler = DatabaseErrorHandler { _, _ -> }

    /** Приложение: создать, перенести или открыть базу. Бросает, если открыть нельзя. */
    fun open(context: Context): OpenedDatabase {
        val app = context.applicationContext
        loadNative()
        val file = app.getDatabasePath(JarvisDatabase.DB_NAME)
        val header = DbFilePlan.headerOf(file)
        return when (DbFilePlan.plan(file.exists(), header)) {
            DbOpenPlan.CREATE_ENCRYPTED -> {
                // Файла нет — новый ключ можно создать свободно.
                val key = KeystoreDbKey.load(app) ?: KeystoreDbKey.create(app)
                OpenedDatabase(JarvisDatabase.build(app, key), DatabaseSecurity.Encrypted, key)
            }
            DbOpenPlan.OPEN_ENCRYPTED -> {
                // Файл зашифрован: новый ключ создавать нельзя, с чужим ключом
                // база не откроется, а Room принял бы файл за повреждённый.
                val key = KeystoreDbKey.load(app)
                    ?: throw IllegalStateException("нет ключа для зашифрованной базы")
                verifyKey(file, key)
                OpenedDatabase(JarvisDatabase.build(app, key), DatabaseSecurity.Encrypted, key)
            }
            DbOpenPlan.MIGRATE_PLAINTEXT -> openAfterMigration(app, file)
        }
    }

    /**
     * Фоновые приёмники: открыть уже существующую зашифрованную базу.
     * null — файла нет, он не зашифрован, ключ недоступен (до разблокировки)
     * или ключ файл не открывает. База не создаётся и не переносится.
     */
    fun openExisting(context: Context): OpenedDatabase? = try {
        val app = context.applicationContext
        loadNative()
        val file = app.getDatabasePath(JarvisDatabase.DB_NAME)
        val key = if (DbFilePlan.isEncryptedFile(file)) KeystoreDbKey.load(app) else null
        if (key == null) {
            null
        } else {
            verifyKey(file, key)
            OpenedDatabase(JarvisDatabase.build(app, key), DatabaseSecurity.Encrypted, key)
        }
    } catch (e: Exception) {
        // Причина — только класс исключения (H1): содержимое базы в лог не попадает.
        JarvisLog.w("db", "существующая база не открыта: " + e.javaClass.simpleName)
        null
    }

    /**
     * Проверка, что ключ действительно открывает файл. Проба идёт напрямую через
     * SQLCipher, а не через Room: при неверном ключе Room получает «повреждённую»
     * базу и создаёт пустую (блок 19).
     */
    private fun verifyKey(file: File, key: ByteArray) {
        val database = SQLiteDatabase.openDatabase(
            file.absolutePath,
            key,
            null,
            SQLiteDatabase.OPEN_READWRITE,
            keepFile,
            null,
        )
        try {
            database.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
        } finally {
            database.close()
        }
    }

    private fun openAfterMigration(context: Context, file: File): OpenedDatabase {
        val dir = file.parentFile ?: return plaintext(context, "нет папки базы данных")
        // Блок 22 (ADR-130): сначала доводим незашифрованную базу 1.0.x до
        // актуальной схемы (Room выполняет миграции 1→2→3→4), и только потом
        // шифруем. Иначе перенос помечал файл версией 4 без колонки oneShot, и
        // первый запуск откатывался на незашифрованную базу с предупреждением.
        val upgradeFailure = upgradePlaintextSchema(context)
        if (upgradeFailure != null) {
            return plaintext(context, upgradeFailure)
        }
        // Файл не зашифрован: старый ключ не подходит, новый создать можно.
        val key = KeystoreDbKey.load(context) ?: KeystoreDbKey.create(context)
        val failure = migrate(file, dir, key)
        if (failure != null) {
            restorePlaintextBackup(dir, file)
            return plaintext(context, failure)
        }
        val database = JarvisDatabase.build(context, key)
        val opened = runCatching { database.openHelper.writableDatabase }.isSuccess
        if (opened) {
            File(dir, JarvisDatabase.DB_NAME + ".bak").delete()
            return OpenedDatabase(database, DatabaseSecurity.MigratedToEncrypted, key)
        }
        runCatching { database.close() }
        file.delete()
        File(dir, JarvisDatabase.DB_NAME + ".bak").renameTo(file)
        return plaintext(context, "зашифрованная база не открылась, оставлена прежняя")
    }

    /**
     * Доводит незашифрованную базу до [JarvisDatabase.VERSION] штатными
     * миграциями Room до шифрования. null — схема актуальна; иначе причина,
     * по которой базу нельзя переносить (она остаётся незашифрованной).
     */
    private fun upgradePlaintextSchema(context: Context): String? {
        val database = JarvisDatabase.build(context, null)
        return try {
            database.openHelper.writableDatabase
            database.close()
            null
        } catch (e: Exception) {
            runCatching { database.close() }
            e.message ?: e.javaClass.simpleName
        }
    }

    /** Если перенос сорвался после подмены файла — вернуть прежнюю незашифрованную базу. */
    private fun restorePlaintextBackup(dir: File, file: File) {
        val backup = File(dir, JarvisDatabase.DB_NAME + ".bak")
        if (backup.exists() && DbFilePlan.isEncryptedFile(file)) {
            runCatching { file.delete() }
            runCatching { backup.renameTo(file) }
        }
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
            var legacyVersion = 0
            legacy.rawQuery("PRAGMA user_version", null).use { cursor ->
                if (cursor.moveToFirst()) legacyVersion = cursor.getInt(0)
            }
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
            // Версия — как у исходной базы: схема уже доведена Room до 4, а
            // выставлять 4 поверх неполной схемы нельзя (блок 22, ADR-130).
            database.execSQL("PRAGMA user_version = " + legacyVersion)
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
            restorePlaintextBackup(dir, file)
            e.message ?: e.javaClass.simpleName
        }
    }
}
