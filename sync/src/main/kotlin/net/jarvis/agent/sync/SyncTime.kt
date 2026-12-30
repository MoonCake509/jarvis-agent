package net.jarvis.agent.sync

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Время синхронизации. Сервер (server/jarvis_server/utils.py: parse_dt/iso_dt)
 * хранит и отдаёт ISO-8601 без зоны с точностью до секунды и трактует его как
 * своё локальное время, а время с зоной пересчитывает в свою зону. Поэтому
 * клиент отправляет локальное время устройства без зоны: так строка
 * возвращается с сервера без сдвига, а сравнение LWW идёт по миллисекундам.
 */
object SyncTime {

    private val FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

    /** Миллисекунды в ISO-8601 локального времени устройства (без зоны, до секунд). */
    fun format(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(FORMATTER)

    /** Разбор ISO-8601 в миллисекунды; null — пусто или не дата. */
    fun parseOrNull(text: String?): Long? {
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return try {
            when {
                trimmed.length == 10 ->
                    LocalDate.parse(trimmed).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                trimmed.endsWith("Z") || trimmed.endsWith("z") ->
                    Instant.parse(trimmed.dropLast(1) + "Z").toEpochMilli()
                hasOffset(trimmed) ->
                    OffsetDateTime.parse(trimmed).toInstant().toEpochMilli()
                else ->
                    LocalDateTime.parse(trimmed).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
        } catch (e: RuntimeException) {
            null
        }
    }

    fun parse(text: String): Long =
        parseOrNull(text) ?: throw IllegalArgumentException("некорректная дата: " + text)

    private fun hasOffset(text: String): Boolean {
        val t = text.indexOf('T')
        if (t < 0) return false
        val tail = text.substring(t + 1)
        return tail.any { it == '+' || it == '-' }
    }
}

/** Идентификатор устройства по умолчанию: приложение может передать свой. */
object SyncDevice {
    const val DEFAULT_ID = "android"
}

/** Решение локального LWW по одной входящей записи. */
enum class LwwDecision { APPLY_SERVER, KEEP_LOCAL }

/**
 * Last-write-wins на клиенте: более новый updated_at побеждает; при равном
 * времени выигрывает локальная запись, если она изменена (dirty), — так клиент
 * ведёт себя и на сервере (same_time_client_wins). Если локальных изменений нет,
 * равновременная входящая запись принимается: это либо эхо собственной
 * отправки, либо версия сервера, победившая при stale-ответе на push.
 */
object SyncLww {
    fun decide(localMillis: Long, localDirty: Boolean, incomingMillis: Long): LwwDecision = when {
        incomingMillis > localMillis -> LwwDecision.APPLY_SERVER
        incomingMillis < localMillis -> LwwDecision.KEEP_LOCAL
        localDirty -> LwwDecision.KEEP_LOCAL
        else -> LwwDecision.APPLY_SERVER
    }
}
