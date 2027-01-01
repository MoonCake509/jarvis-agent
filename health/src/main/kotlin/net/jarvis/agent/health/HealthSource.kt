package net.jarvis.agent.health

/** Ответ источника данных о здоровье: данные или честный отказ. */
sealed class HealthResult<out T> {
    data class Ok<T>(val value: T) : HealthResult<T>()

    /** Health Connect не установлен или требует обновления. */
    object Unavailable : HealthResult<Nothing>()

    /** Разрешение на чтение не выдано. */
    data class NotPermitted(val permission: String) : HealthResult<Nothing>()

    data class Failed(val reason: String) : HealthResult<Nothing>()
}

/** Что с Health Connect на телефоне. */
enum class HealthStatus { READY, NO_PERMISSIONS, UPDATE_REQUIRED, NOT_INSTALLED }

/** Сон за ночь: начало, конец и подпись. */
data class SleepNight(val startMillis: Long, val endMillis: Long, val title: String = "")

/** Пульс за период: средний, минимальный, максимальный и число измерений. */
data class HeartRateSummary(val average: Long, val min: Long, val max: Long, val samples: Int)

/**
 * Источник данных о здоровье: на телефоне — Health Connect, в тестах — двойник.
 * Пока Health Connect не установлен или разрешения не выданы, отвечает честным
 * отказом и ничего не выдумывает (блок 18, пункт 6).
 */
interface HealthSource {
    suspend fun status(): HealthStatus

    suspend fun stepsToday(): HealthResult<Long>

    suspend fun caloriesToday(): HealthResult<Double>

    suspend fun lastSleep(): HealthResult<SleepNight>

    suspend fun heartRateToday(): HealthResult<HeartRateSummary>
}
