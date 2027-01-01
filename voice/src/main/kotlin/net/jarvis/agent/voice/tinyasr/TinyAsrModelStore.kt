package net.jarvis.agent.voice.tinyasr

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Properties
import java.util.zip.GZIPInputStream

/** Файлы, готовые к загрузке: модель речи и silero-vad. */
data class TinyAsrFiles(val speech: File, val vad: File)

/**
 * Модели tinyasr: список с HuggingFace, скачивание и распаковка в папку
 * приложения. В APK моделей нет: речевая модель занимает около 33 МиБ.
 *
 * Рядом с файлами лежит models.properties: для каждого файла — ссылка и
 * версия, для каждого кода языка — имя файла. Ссылка нужна, чтобы обновление
 * модели не ломало работающую, а версия — чтобы после отката библиотеки
 * файл новее библиотеки не загружался.
 */
class TinyAsrModelStore(context: Context) {

    private val dir = File(context.applicationContext.filesDir, "tinyasr")
    private val metaFile = File(dir, "models.properties")

    /** Скачать и разобрать models.json; пустой список — сети нет или формат чужой. */
    fun fetchIndex(): List<TinyAsrModelEntry> {
        val text = readText(TinyAsrModels.INDEX_URL) ?: return emptyList()
        return TinyAsrModels.parse(text)
    }

    /** Готовые файлы для кода языка; null — модель не скачана или не подходит версии. */
    fun readyFiles(code: String, libVersion: Int): TinyAsrFiles? {
        val props = loadMeta()
        val speechName = props.getProperty(CODE_PREFIX + TinyAsrModels.normalize(code)) ?: return null
        val vadName = props.getProperty(CODE_PREFIX + VAD_CODE) ?: return null
        val speech = File(dir, speechName)
        val vad = File(dir, vadName)
        if (!speech.isFile || speech.length() <= 0L) return null
        if (!vad.isFile || vad.length() <= 0L) return null
        if (!versionFits(props, speechName, libVersion)) return null
        if (!versionFits(props, vadName, libVersion)) return null
        return TinyAsrFiles(speech, vad)
    }

    /** Что показать человеку о модели для кода. */
    fun statusText(code: String, libVersion: Int): String {
        val files = readyFiles(code, libVersion) ?: return "Модель для " + code + " не скачана."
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
        for ((codeKey, entry) in listOf(key to speech, VAD_CODE to vad)) {
            val target = File(dir, entry.fileName)
            val savedLink = props.getProperty(LINK_PREFIX + entry.fileName)
            val savedVersion = props.getProperty(VERSION_PREFIX + entry.fileName)?.toIntOrNull()
            val fresh = target.isFile && target.length() > 0L &&
                savedLink == entry.model && savedVersion == entry.version
            if (fresh) {
                props.setProperty(CODE_PREFIX + codeKey, entry.fileName)
                continue
            }
            onProgress("Скачиваю " + entry.fileName + ".gz")
            val failure = downloadGzipped(entry.model, target) { written ->
                onProgress("Скачиваю " + entry.fileName + ": " + megabytes(written) + " МиБ")
            }
            if (failure != null) return "не удалось скачать " + entry.fileName + ": " + failure
            props.setProperty(CODE_PREFIX + codeKey, entry.fileName)
            props.setProperty(LINK_PREFIX + entry.fileName, entry.model)
            props.setProperty(VERSION_PREFIX + entry.fileName, entry.version.toString())
            saveMeta(props)
        }
        saveMeta(props)
        return null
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

    /** Распаковать gzip в файл; null — готово, иначе причина. */
    private fun downloadGzipped(link: String, target: File, onProgress: (Long) -> Unit): String? {
        var connection: HttpURLConnection? = null
        val temp = File(target.parentFile, target.name + ".part")
        return try {
            connection = open(link)
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) return "сервер ответил кодом " + status
            var written = 0L
            var reported = -1L
            connection.inputStream.use { raw ->
                GZIPInputStream(raw).use { gzip ->
                    temp.outputStream().use { out ->
                        val buffer = ByteArray(BUFFER_BYTES)
                        while (true) {
                            val read = gzip.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            written += read
                            val megabytes = written / MEGABYTE
                            if (megabytes != reported) {
                                reported = megabytes
                                onProgress(written)
                            }
                        }
                    }
                }
            }
            if (written <= 0L) return "файл пришёл пустым"
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            null
        } catch (e: Exception) {
            temp.delete()
            e.message ?: e.javaClass.simpleName
        } finally {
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
        const val BUFFER_BYTES = 64 * 1024
        const val MEGABYTE = 1024L * 1024L
        const val CONNECT_TIMEOUT_MS = 20_000
        const val READ_TIMEOUT_MS = 60_000
    }
}
