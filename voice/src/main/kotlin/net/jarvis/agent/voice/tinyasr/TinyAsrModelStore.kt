package net.jarvis.agent.voice.tinyasr

import android.content.Context
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/** Файлы, готовые к загрузке: модель речи и silero-vad. */
data class TinyAsrFiles(val speech: File, val vad: File)

/**
 * Модели tinyasr: список с HuggingFace, скачивание и распаковка в папку
 * приложения. В APK моделей нет: речевая модель занимает около 33 МиБ.
 *
 * Рядом с файлами лежит models.properties: для каждого файла — ссылка, версия и
 * SHA-256 распакованного файла, для каждого кода языка — имя файла. Ссылка нужна,
 * чтобы обновление модели не ломало работающую, версия — чтобы после отката
 * библиотеки файл новее библиотеки не загружался.
 *
 * Блок 21 (M3): хэш обязателен. Скачиваемый архив сверяется с SHA-256 из релиза
 * модели (идентификатор LFS в листинге HuggingFace или поле `sha256` в
 * models.json), хэш распакованного файла записывается в models.properties и
 * сверяется при каждой загрузке. Несовпадение — модель не запускается, файл не
 * удаляется, причина лежит в [lastError].
 */
class TinyAsrModelStore(context: Context) {

    private val dir = File(context.applicationContext.filesDir, "tinyasr")
    private val metaFile = File(dir, "models.properties")

    /** Причина последнего отказа [readyFiles]; пусто — отказа не было. */
    @Volatile
    var lastError: String = ""
        private set

    /** Уже посчитанные хэши файлов: повторная проверка не читает 33 МиБ заново. */
    private val verified = ConcurrentHashMap<String, Verified>()

    private data class Verified(val length: Long, val modified: Long, val hash: String)

    /** Скачать и разобрать models.json; пустой список — сети нет или формат чужой. */
    fun fetchIndex(): List<TinyAsrModelEntry> {
        val text = readText(TinyAsrModels.INDEX_URL) ?: return emptyList()
        return TinyAsrModels.parse(text)
    }

    /** Готовые файлы для кода языка; null — модель не скачана, не подходит версии или не прошла проверку хэша. */
    fun readyFiles(code: String, libVersion: Int): TinyAsrFiles? {
        lastError = ""
        val props = loadMeta()
        val key = TinyAsrModels.normalize(code)
        val speechName = props.getProperty(CODE_PREFIX + key)
            ?: return refuse("модель для " + key + " не скачана")
        val vadName = props.getProperty(CODE_PREFIX + VAD_CODE)
            ?: return refuse("модель silero-vad не скачана")
        val speech = File(dir, speechName)
        val vad = File(dir, vadName)
        if (!speech.isFile || speech.length() <= 0L) return refuse("файл модели не найден: " + speechName)
        if (!vad.isFile || vad.length() <= 0L) return refuse("файл модели не найден: " + vadName)
        if (!versionFits(props, speechName, libVersion)) return refuse("файл модели новее библиотеки: " + speechName)
        if (!versionFits(props, vadName, libVersion)) return refuse("файл модели новее библиотеки: " + vadName)
        for (file in listOf(speech, vad)) {
            val expected = props.getProperty(SHA_PREFIX + file.name)
            if (expected.isNullOrBlank()) {
                return refuse("у файла " + file.name + " нет записанного хэша: скачай модель заново")
            }
            if (!verifyFile(file, expected)) {
                return refuse(
                    "файл " + file.name + " не совпадает с записанным хэшем: он подменён или повреждён. " +
                        "Файл не удалён — скачай модель заново",
                )
            }
        }
        return TinyAsrFiles(speech, vad)
    }

    /** Что показать человеку о модели для кода. */
    fun statusText(code: String, libVersion: Int): String {
        val files = readyFiles(code, libVersion)
            ?: return lastError.ifBlank { "Модель для " + code + " не скачана." }
        return "Модель на месте: " + files.speech.name + ", " + megabytes(files.speech.length()) + " МиБ."
    }

    /**
     * Скачать модель речи для кода и silero-vad. Возвращает null при успехе
     * или причину отказа. Прогресс — текстом, не чаще раза на мегабайт.
     */
    fun download(code: String, libVersion: Int, onProgress: (String) -> Unit): String? {
        val entries = fetchIndex()
        if (entries.isEmpty()) return "не удалось получить список моделей: нет сети или чужой формат"
        val resolved = TinyAsrModels.resolve(entries, libVersion)
        val key = TinyAsrModels.normalize(code)
        val speech = resolved[key]
            ?: return "для языка " + key + " нет модели под версию библиотеки " + libVersion
        val vad = resolved[VAD_CODE] ?: return "в списке моделей нет silero-vad"
        dir.mkdirs()
        val props = loadMeta()
        // Ожидаемый хэш архива: из models.json, если он там есть, иначе из листинга релиза.
        val withoutHash = listOf(speech, vad).filter { it.sha256.isNullOrBlank() }
        val releaseHashes = if (withoutHash.isEmpty()) emptyMap() else fetchReleaseHashes(withoutHash)
        for ((codeKey, entry) in listOf(key to speech, VAD_CODE to vad)) {
            val target = File(dir, entry.fileName)
            val expected = entry.sha256?.takeIf { it.isNotBlank() }
                ?: releaseHashes[archiveName(entry.model)]
                ?: return "не удалось получить ожидаемый SHA-256 для " + entry.fileName +
                    " из релиза модели: скачивание отменено"
            val savedLink = props.getProperty(LINK_PREFIX + entry.fileName)
            val savedVersion = props.getProperty(VERSION_PREFIX + entry.fileName)?.toIntOrNull()
            val savedHash = props.getProperty(SHA_PREFIX + entry.fileName)
            val fresh = target.isFile && target.length() > 0L &&
                savedLink == entry.model && savedVersion == entry.version &&
                !savedHash.isNullOrBlank() && verifyFile(target, savedHash)
            if (fresh) {
                props.setProperty(CODE_PREFIX + codeKey, entry.fileName)
                continue
            }
            onProgress("Скачиваю " + entry.fileName + ".gz")
            val failure = downloadGzipped(entry.model, target, expected) { written ->
                onProgress("Скачиваю " + entry.fileName + ": " + megabytes(written) + " МиБ")
            }
            if (failure != null) return "не удалось скачать " + entry.fileName + ": " + failure
            val unpackedHash = TinyAsrDigest.sha256Hex(target)
                ?: return "не удалось посчитать хэш скачанного файла " + entry.fileName
            verified.remove(target.absolutePath)
            props.setProperty(CODE_PREFIX + codeKey, entry.fileName)
            props.setProperty(LINK_PREFIX + entry.fileName, entry.model)
            props.setProperty(VERSION_PREFIX + entry.fileName, entry.version.toString())
            props.setProperty(SHA_PREFIX + entry.fileName, unpackedHash)
            saveMeta(props)
        }
        saveMeta(props)
        return null
    }

    private fun refuse(reason: String): TinyAsrFiles? {
        lastError = reason
        return null
    }

    /** Хэш файла с кэшем по длине и времени изменения. */
    private fun verifyFile(file: File, expected: String): Boolean {
        val cached = verified[file.absolutePath]
        val actual = if (cached != null && cached.length == file.length() && cached.modified == file.lastModified()) {
            cached.hash
        } else {
            val computed = TinyAsrDigest.sha256Hex(file) ?: return false
            verified[file.absolutePath] = Verified(file.length(), file.lastModified(), computed)
            computed
        }
        return TinyAsrDigest.matches(actual, expected)
    }

    private fun versionFits(props: Properties, fileName: String, libVersion: Int): Boolean {
        val saved = props.getProperty(VERSION_PREFIX + fileName)?.toIntOrNull() ?: return false
        return saved <= libVersion
    }

    private fun loadMeta(): Properties {
        val props = Properties()
        if (metaFile.isFile) runCatching { metaFile.inputStream().use { props.load(it) } }
        return props
    }

    private fun saveMeta(props: Properties) {
        dir.mkdirs()
        runCatching { metaFile.outputStream().use { props.store(it, "tinyasr models") } }
    }

    private fun readText(link: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = open(link)
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** Имя архива в ссылке: «en-ru-uk.tzf.gz». */
    private fun archiveName(link: String): String = link.substringAfterLast('/')

    /**
     * Ожидаемые SHA-256 архивов из релиза модели: листинг HuggingFace отдаёт
     * идентификатор LFS (SHA-256 содержимого файла) для каждого файла.
     */
    private fun fetchReleaseHashes(entries: List<TinyAsrModelEntry>): Map<String, String> {
        val result = HashMap<String, String>()
        val directories = entries.mapNotNull { releaseListingUrl(it.model) }.distinct()
        for (url in directories) {
            val text = readText(url) ?: continue
            result.putAll(parseReleaseHashes(text))
        }
        return result
    }

    /** Листинг каталога релиза по ссылке на файл; null — ссылка не похожа на HuggingFace. */
    private fun releaseListingUrl(link: String): String? {
        val prefix = "https://huggingface.co/"
        val marker = "/resolve/"
        if (!link.startsWith(prefix)) return null
        val index = link.indexOf(marker, prefix.length)
        if (index < 0) return null
        val repo = link.substring(prefix.length, index)
        val rest = link.substring(index + marker.length)
        val slash = rest.indexOf('/')
        if (slash < 0) return null
        val revision = rest.substring(0, slash)
        val path = rest.substring(slash + 1)
        val directory = path.substringBeforeLast('/', "")
        if (repo.isBlank() || revision.isBlank() || path.isBlank()) return null
        return "https://huggingface.co/api/models/" + repo + "/tree/" + revision +
            (if (directory.isEmpty()) "" else "/" + directory)
    }

    private fun parseReleaseHashes(text: String): Map<String, String> {
        val root = Json.parseOrNull(text) ?: return emptyMap()
        val items = (root as? JsonValue.Arr)?.items ?: return emptyMap()
        val result = HashMap<String, String>()
        for (item in items) {
            val path = item.getString("path") ?: continue
            val oid = item.get("lfs")?.getString("oid") ?: continue
            result[archiveName(path)] = oid
        }
        return result
    }

    /**
     * Скачать архив, сверить его с ожидаемым SHA-256 и распаковать в файл;
     * null — готово, иначе причина. При несовпадении файл модели не трогается.
     */
    private fun downloadGzipped(
        link: String,
        target: File,
        expectedSha256: String,
        onProgress: (Long) -> Unit,
    ): String? {
        var connection: HttpURLConnection? = null
        val archive = File(target.parentFile, target.name + ".gz.part")
        val temp = File(target.parentFile, target.name + ".part")
        return try {
            connection = open(link)
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) return "сервер ответил кодом " + status
            val digest = MessageDigest.getInstance(TinyAsrDigest.ALGORITHM)
            var written = 0L
            var reported = -1L
            connection.inputStream.use { raw ->
                archive.outputStream().use { out ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val read = raw.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        written += read
                        val megabytes = written / MEGABYTE
                        if (megabytes != reported) {
                            reported = megabytes
                            onProgress(written)
                        }
                    }
                }
            }
            if (written <= 0L) return "файл пришёл пустым"
            val actual = TinyAsrDigest.hex(digest.digest())
            if (!TinyAsrDigest.matches(actual, expectedSha256)) {
                return "архив не совпадает с релизом модели: SHA-256 " + actual.take(12) + "… вместо " +
                    expectedSha256.take(12) + "…"
            }
            var unpacked = 0L
            archive.inputStream().use { raw ->
                GZIPInputStream(raw).use { gzip ->
                    temp.outputStream().use { out ->
                        val buffer = ByteArray(BUFFER_BYTES)
                        while (true) {
                            val read = gzip.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            unpacked += read
                        }
                    }
                }
            }
            if (unpacked <= 0L) return "файл пришёл пустым"
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            null
        } catch (e: Exception) {
            temp.delete()
            e.message ?: e.javaClass.simpleName
        } finally {
            archive.delete()
            connection?.disconnect()
        }
    }

    private fun open(link: String): HttpURLConnection =
        (URL(link).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
        }

    private fun megabytes(bytes: Long): Long = bytes / MEGABYTE

    private companion object {
        const val VAD_CODE = "silero-vad"
        const val CODE_PREFIX = "code."
        const val LINK_PREFIX = "link."
        const val VERSION_PREFIX = "version."
        const val SHA_PREFIX = "sha256."
        const val BUFFER_BYTES = 64 * 1024
        const val MEGABYTE = 1024L * 1024L
        const val CONNECT_TIMEOUT_MS = 20_000
        const val READ_TIMEOUT_MS = 60_000
    }
}