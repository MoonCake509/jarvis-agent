package net.jarvis.agent.tools.local.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Блок 19: страж от стирания зашифрованной базы. Эти проверки падали бы на
 * коде 1.1.0: там фоновые приёмники открывали jarvis.db без ключа, Android
 * считал файл повреждённым и создавал пустую базу.
 */
class EncryptedDbGuardTest {

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            if (File(dir, "settings.gradle.kts").exists()) return dir
            val parent = dir.parentFile ?: break
            if (parent == dir) break
            dir = parent
        }
        throw AssertionError("не найден корень репозитория")
    }

    /** Исходники main-наборов всех модулей, без сгенерированных и тестовых. */
    private fun mainSources(): List<File> =
        repoRoot().listFiles().orEmpty()
            .filter { it.isDirectory }
            .flatMap { module ->
                val src = File(module, "src/main/kotlin")
                if (!src.isDirectory) emptyList() else src.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            }

    private fun source(rel: String): String = File(repoRoot(), rel).readText()

    private fun relative(file: File): String =
        file.absolutePath.removePrefix(repoRoot().absolutePath + File.separator)

    /**
     * Код без комментариев: страж смотрит на вызовы, а не на документацию
     * (в KDoc приёмников как раз описан вызов из 1.1.0). Строковые и
     * символьные литералы сохраняются, чтобы «//» внутри строки не съедала
     * остаток строки.
     */
    private fun codeOnly(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        var inLineComment = false
        var inBlockComment = false
        var inRawString = false
        var inString = false
        var inChar = false
        while (i < text.length) {
            val c = text[i]
            val next = if (i + 1 < text.length) text[i + 1] else '\u0000'
            val next2 = if (i + 2 < text.length) text[i + 2] else '\u0000'
            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false
                    out.append(c)
                }
                i++
            } else if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false
                    i += 2
                } else {
                    if (c == '\n') out.append(c)
                    i++
                }
            } else if (inRawString) {
                if (c == '"' && next == '"' && next2 == '"') {
                    inRawString = false
                    out.append("\"\"\"")
                    i += 3
                } else {
                    out.append(c)
                    i++
                }
            } else if (inString) {
                if (c == '\\' && i + 1 < text.length) {
                    out.append(c).append(next)
                    i += 2
                } else {
                    if (c == '"') inString = false
                    out.append(c)
                    i++
                }
            } else if (inChar) {
                if (c == '\\' && i + 1 < text.length) {
                    out.append(c).append(next)
                    i += 2
                } else {
                    if (c == '\'') inChar = false
                    out.append(c)
                    i++
                }
            } else if (c == '/' && next == '/') {
                inLineComment = true
                i += 2
            } else if (c == '/' && next == '*') {
                inBlockComment = true
                i += 2
            } else if (c == '"' && next == '"' && next2 == '"') {
                inRawString = true
                out.append("\"\"\"")
                i += 3
            } else if (c == '"') {
                inString = true
                out.append(c)
                i++
            } else if (c == '\'') {
                inChar = true
                out.append(c)
                i++
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    @Test
    fun noSingleArgumentBuildCalls() {
        val single = Regex("""JarvisDatabase\.build\(\s*[A-Za-z_][A-Za-z0-9_.]*\s*\)""")
        val offenders = mainSources().filter { single.containsMatchIn(codeOnly(it.readText())) }.map(::relative)
        assertTrue(
            "зашифрованную базу нельзя открывать без ключа, найдено: " + offenders.joinToString(),
            offenders.isEmpty(),
        )
    }

    @Test
    fun oneArgumentOverloadIsRemoved() {
        val code = codeOnly(source("tools-local/src/main/kotlin/net/jarvis/agent/tools/local/db/JarvisDatabase.kt"))
        assertFalse(
            "одноаргументная перегрузка build(context) должна быть удалена",
            Regex("""fun\s+build\s*\(\s*context\s*:\s*Context\s*\)""").containsMatchIn(code),
        )
        assertTrue(
            "build должен запрещать открытие зашифрованного файла без ключа",
            code.contains("DbFilePlan.isEncryptedFile") && code.contains("encrypted db opened without key"),
        )
    }

    @Test
    fun noDestructiveMigrationAnywhere() {
        val offenders = mainSources()
            .filter { codeOnly(it.readText()).contains("fallbackToDestructiveMigration") }
            .map(::relative)
        assertTrue("разрушающая миграция запрещена: " + offenders.joinToString(), offenders.isEmpty())
    }

    @Test
    fun receiversOpenDatabaseOnlyThroughEncryptedOpener() {
        val code = codeOnly(source("tools-local/src/main/kotlin/net/jarvis/agent/tools/local/android/Receivers.kt"))
        assertFalse("приёмники не должны открывать базу напрямую", code.contains("JarvisDatabase.build"))
        assertEquals(
            "все три приёмника работают через EncryptedDatabaseOpener.openExisting",
            3,
            Regex("""EncryptedDatabaseOpener\.openExisting""").findAll(code).count(),
        )
    }

    @Test
    fun keyIsNeverCreatedNextToEncryptedFile() {
        val opener = codeOnly(source("tools-local/src/main/kotlin/net/jarvis/agent/tools/local/db/EncryptedDatabaseOpener.kt"))
        assertFalse(
            "у зашифрованного файла новый ключ создавать нельзя",
            opener.contains("loadOrCreate"),
        )
        val key = codeOnly(source("tools-local/src/main/kotlin/net/jarvis/agent/tools/local/db/KeystoreDbKey.kt"))
        assertFalse("loadOrCreate больше нет: ключ только читается или создаётся явно", key.contains("loadOrCreate"))
    }

    /** Самопроверка сканера: код он оставляет, комментарии вырезает. */
    @Test
    fun commentStripperKeepsCodeAndDropsComments() {
        val sample = """
            // JarvisDatabase.build(context) в комментарии
            val opened = EncryptedDatabaseOpener.openExisting(context)
            /* JarvisDatabase.build(context)
               JarvisDatabase.build(context) */
            val legacy = JarvisDatabase.build(context)
            val url = "https://example.com/a//b" // JarvisDatabase.build(context)
            val quote = '"'
        """.trimIndent()
        val code = codeOnly(sample)
        assertEquals(
            "в коде остался ровно один вызов build — тот, что вне комментариев",
            1,
            Regex("""JarvisDatabase\.build\(""").findAll(code).count(),
        )
        assertTrue("вызов в коде сохранился", code.contains("val legacy = JarvisDatabase.build(context)"))
        assertTrue("вызов openExisting сохранился", code.contains("EncryptedDatabaseOpener.openExisting(context)"))
        assertTrue("слэши внутри строки не съедены", code.contains("https://example.com/a//b"))
        assertTrue("символьный литерал с кавычкой не сломал сканер", code.contains("val quote = '\"'"))
        assertFalse("комментарии вырезаны", code.contains("в комментарии") || code.contains("/*"))
    }

    @Test
    fun encryptedFileIsDetectedByHeader() {
        val dir = File(System.getProperty("java.io.tmpdir"), "jarvis-guard-" + System.nanoTime())
        dir.mkdirs()
        try {
            val missing = File(dir, "missing.db")
            assertFalse(DbFilePlan.isEncryptedFile(missing))
            val empty = File(dir, "empty.db").apply { createNewFile() }
            assertFalse(DbFilePlan.isEncryptedFile(empty))
            val plain = File(dir, "plain.db")
            plain.writeBytes("SQLite format 3\u0000rest".toByteArray(Charsets.US_ASCII))
            assertFalse(DbFilePlan.isEncryptedFile(plain))
            val encrypted = File(dir, "encrypted.db")
            encrypted.writeBytes(ByteArray(64) { (it * 7 + 3).toByte() })
            assertTrue(DbFilePlan.isEncryptedFile(encrypted))
        } finally {
            dir.deleteRecursively()
        }
    }
}
