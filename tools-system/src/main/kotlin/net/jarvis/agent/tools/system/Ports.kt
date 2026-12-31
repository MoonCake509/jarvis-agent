package net.jarvis.agent.tools.system

/**
 * Что получилось, когда инструмент попросил систему что-то изменить.
 * Инструмент сам решает, как честно об этом сказать.
 */
sealed class SystemResult {
    /** Система применила изменение. */
    object Applied : SystemResult()

    /** Нет нужного разрешения: приложение должно его запросить. */
    data class NeedsPermission(val permission: String) : SystemResult()

    /** Переключатель недоступен агенту: открыта панель, дальше руками. */
    data class Manual(val reason: String) : SystemResult()

    data class Failed(val reason: String) : SystemResult()
}

interface FlashlightController {
    fun setOn(on: Boolean): SystemResult
    fun isOn(): Boolean
}

data class BatteryStatus(val level: Int, val charging: Boolean)

interface BatteryReader {
    /** null — заряд прочитать не удалось. */
    fun read(): BatteryStatus?
}

interface VolumeController {
    fun percent(stream: String): Int
    fun setPercent(stream: String, percent: Int): SystemResult

    /**
     * Какой процент получится после округления системой до её шагов громкости.
     * По умолчанию — ровно запрошенный: двойники и потоки без шагов не искажают.
     */
    fun quantized(stream: String, percent: Int): Int = percent
}

interface WifiController {
    fun setEnabled(on: Boolean): SystemResult
    fun isEnabled(): Boolean
}

interface BrightnessController {
    fun percent(): Int
    fun setPercent(percent: Int): SystemResult
}

interface RotationController {
    fun setEnabled(on: Boolean): SystemResult
    fun isEnabled(): Boolean
}

data class Contact(val name: String, val number: String, val key: String)

sealed class ContactLookup {
    data class Found(val contacts: List<Contact>) : ContactLookup()
    object NoPermission : ContactLookup()
    data class Failed(val reason: String) : ContactLookup()
}

interface ContactDirectory {
    suspend fun find(nameKey: String): ContactLookup
}

sealed class DialResult {
    /** Звонок начат системой. */
    object Placed : DialResult()

    /** Агент открыл набор номера, дальше нажимает владелец. */
    data class Manual(val reason: String) : DialResult()

    data class NeedsPermission(val permission: String) : DialResult()
    data class Failed(val reason: String) : DialResult()
}

interface Dialer {
    suspend fun dial(number: String, video: Boolean): DialResult

    /** Последний набранный номер или null, если доступа нет. */
    suspend fun lastNumber(): String?
}

enum class CallState { IDLE, RINGING, OFFHOOK, UNKNOWN }

interface CallControl {
    fun state(): CallState
    suspend fun answer(): Boolean
    suspend fun reject(): Boolean
}

/** Потоки громкости, которые понимает агент. */
object VolumeStreams {
    const val RING = "ring"
    const val MUSIC = "music"
    const val ALARM = "alarm"
    const val NOTIFICATION = "notification"

    val all: List<String> = listOf(RING, MUSIC, ALARM, NOTIFICATION)

    fun known(stream: String): Boolean = all.contains(stream)

    fun title(stream: String): String = when (stream) {
        MUSIC -> "музыки"
        ALARM -> "будильника"
        NOTIFICATION -> "уведомлений"
        else -> "звонка"
    }
}

internal object Plural {
    fun percent(value: Int): String {
        val mod100 = value % 100
        val mod10 = value % 10
        return when {
            mod100 in 11..14 -> "процентов"
            mod10 == 1 -> "процент"
            mod10 in 2..4 -> "процента"
            else -> "процентов"
        }
    }
}
