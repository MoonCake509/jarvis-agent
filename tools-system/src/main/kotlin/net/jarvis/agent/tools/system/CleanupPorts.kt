package net.jarvis.agent.tools.system

/**
 * Порты блока 6: привилегированные действия через Shizuku, статистика
 * использования приложений и локальная медиатека. Android здесь нет:
 * на телефоне порты реализуют адаптеры модуля, в тестах — двойники.
 */

/** Чем закончилось привилегированное действие через Shizuku. */
sealed class SystemPowerResult {
    object Done : SystemPowerResult()
    object NoShizuku : SystemPowerResult()
    data class Failed(val reason: String) : SystemPowerResult()
}

/** Перезагрузка и закрытие фоновых приложений: команды уровня adb. */
interface SystemPowerPort {
    fun reboot(): SystemPowerResult
    fun killBackground(): SystemPowerResult
}

/** Время в одном приложении за окно статистики. */
data class AppUsage(
    val packageName: String,
    val label: String,
    val totalMillis: Long,
)

sealed class AppUsageResult {
    data class Apps(val apps: List<AppUsage>) : AppUsageResult()
    object NoPermission : AppUsageResult()
    data class Failed(val reason: String) : AppUsageResult()
}

/** Статистика использования приложений за последние 7 дней. */
interface AppUsageReader {
    suspend fun lastWeek(): AppUsageResult
}

/** Трек из локальной медиатеки. */
data class MusicTrack(
    val title: String,
    val artist: String,
    val album: String,
    val uri: String,
)

sealed class MusicSearchResult {
    data class Found(val tracks: List<MusicTrack>) : MusicSearchResult()
    data class NeedsPermission(val permission: String) : MusicSearchResult()
    data class Failed(val reason: String) : MusicSearchResult()
}

/** Поиск в локальной медиатеке по названию, исполнителю или альбому. */
interface MusicLibrary {
    suspend fun search(query: String): MusicSearchResult
}
