package net.jarvis.agent.tools.system

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.io.File
import java.util.Locale

/** «Перезагрузи телефон»: команда уровня adb через Shizuku, уровень 3. */
class RebootTool(private val power: SystemPowerPort) : Tool {

    private var done = false

    override val spec = ToolSpec(
        id = "system.reboot",
        title = "перезагрузить телефон",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "перезагрузить телефон"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        done = false
        return when (val result = power.reboot()) {
            SystemPowerResult.Done -> {
                done = true
                ToolResult(ok = true, message = "Перезагружаю телефон.")
            }
            SystemPowerResult.NoShizuku -> ToolResult(
                ok = false,
                message = "Не могу перезагрузить телефон: нет доступа Shizuku. Запусти Shizuku и выдай приложению разрешение, затем повтори.",
                failure = "no_shizuku",
            )
            is SystemPowerResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось перезагрузить телефон: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = done
}

/** «Закрой все фоновые приложения»: am kill-all через Shizuku, уровень 3. */
class KillBackgroundTool(private val power: SystemPowerPort) : Tool {

    private var done = false

    override val spec = ToolSpec(
        id = "system.kill_background",
        title = "закрыть фоновые приложения",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "закрыть фоновые приложения"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        done = false
        return when (val result = power.killBackground()) {
            SystemPowerResult.Done -> {
                done = true
                ToolResult(ok = true, message = "Закрыл фоновые приложения.")
            }
            SystemPowerResult.NoShizuku -> ToolResult(
                ok = false,
                message = "Не могу закрыть фоновые приложения: нет доступа Shizuku. Запусти Shizuku и выдай приложению разрешение, затем повтори.",
                failure = "no_shizuku",
            )
            is SystemPowerResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось закрыть фоновые приложения: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = done
}

/** «Сколько времени я провёл в приложении X»: статистика за 7 дней, уровень 0. */
class AppTimeTool(private val usage: AppUsageReader) : Tool {

    private var answered = false

    override val spec = ToolSpec(
        id = "usage.app_time",
        title = "время в приложении",
        category = ToolCategory.APPS,
        args = ArgsSchema.of(ArgField("app", ArgType.TEXT)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        "сколько времени в приложении " + (args.text("app")?.trim().orEmpty())

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        answered = false
        val name = args.text("app")?.trim().orEmpty()
        if (name.isEmpty()) {
            return ToolResult(
                ok = false,
                message = "Не понял, в каком приложении посмотреть время.",
                failure = "no_app",
            )
        }
        return when (val result = usage.lastWeek()) {
            AppUsageResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет доступа к статистике приложений. Выдай разрешение «Доступ к данным об использовании» в настройках: Настройки → Приложения → Специальный доступ → Доступ к данным об использовании.",
                failure = "permission:usage_stats",
            )
            is AppUsageResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось прочитать статистику приложений: " + result.reason + ".",
                failure = "failed",
            )
            is AppUsageResult.Apps -> {
                val found = findApp(result.apps, name)
                    ?: return ToolResult(
                        ok = false,
                        message = "Не нашёл приложение «" + name + "» в статистике за последнюю неделю.",
                        failure = "app_not_found",
                    )
                answered = true
                ToolResult(
                    ok = true,
                    message = "В приложении «" + found.label + "» за последние 7 дней: " + duration(found.totalMillis) + ".",
                    data = mapOf(
                        "app" to found.label,
                        "package" to found.packageName,
                        "millis" to found.totalMillis.toString(),
                    ),
                )
            }
        }
    }

    override suspend fun verify(args: Args): Boolean = answered

    private fun findApp(apps: List<AppUsage>, raw: String): AppUsage? {
        val query = normalize(raw)
        if (query.isEmpty()) return null
        return apps.firstOrNull { normalize(it.label) == query }
            ?: apps.filter { normalize(it.label).contains(query) || it.packageName.lowercase(Locale.ROOT).contains(query) }
                .sortedByDescending { it.totalMillis }
                .firstOrNull()
    }

    private fun normalize(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace('ё', 'е')

    private fun duration(millis: Long): String {
        val totalMinutes = millis / 60_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0L && minutes > 0L -> hours.toString() + " ч " + minutes + " мин"
            hours > 0L -> hours.toString() + " ч"
            minutes > 0L -> minutes.toString() + " мин"
            else -> "меньше минуты"
        }
    }
}

/** «Включи музыку X»: поиск в медиатеке и воспроизведение, уровень 1. */
class MediaPlaySearchTool(
    private val library: MusicLibrary,
    private val media: MediaController,
) : Tool {

    private var playing: String? = null

    override val spec = ToolSpec(
        id = "media.play_search",
        title = "включить музыку по запросу",
        category = ToolCategory.MEDIA,
        args = ArgsSchema.of(ArgField("query", ArgType.TEXT)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        "включить музыку: " + (args.text("query")?.trim().orEmpty())

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        playing = null
        val query = args.text("query")?.trim().orEmpty()
        if (query.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, какую музыку включить.", failure = "no_query")
        }
        return when (val result = library.search(query)) {
            is MusicSearchResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет доступа к музыке на телефоне. Выдай разрешение на чтение аудио в настройках приложения.",
                failure = "permission:" + result.permission,
            )
            is MusicSearchResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось найти музыку: " + result.reason + ".",
                failure = "failed",
            )
            is MusicSearchResult.Found -> {
                val track = result.tracks.firstOrNull()
                    ?: return ToolResult(
                        ok = false,
                        message = "Не нашёл в медиатеке: " + query + ".",
                        failure = "not_found",
                    )
                when (val play = media.playTrack(track.uri)) {
                    is MediaResult.Applied -> {
                        playing = track.title
                        ToolResult(
                            ok = true,
                            message = "Включаю: " + trackLine(track) + ".",
                            data = mapOf(
                                "title" to track.title,
                                "artist" to track.artist,
                                "album" to track.album,
                                "uri" to track.uri,
                            ),
                        )
                    }
                    is MediaResult.NothingPlaying -> ToolResult(
                        ok = false,
                        message = "Плеер не принял трек " + trackLine(track) + ".",
                        failure = "failed",
                    )
                    is MediaResult.Failed -> ToolResult(
                        ok = false,
                        message = "Не получилось включить музыку: " + play.reason + ".",
                        failure = "failed",
                    )
                }
            }
        }
    }

    override suspend fun verify(args: Args): Boolean = playing != null

    private fun trackLine(track: MusicTrack): String =
        if (track.artist.isBlank()) track.title else track.title + " — " + track.artist
}

/** «Запиши видео 10 секунд»: Camera2 + MediaRecorder, уровень 1. */
class CameraRecordTool(private val camera: CameraPort) : Tool {

    private var lastPath: String? = null

    override val spec = ToolSpec(
        id = "camera.record",
        title = "записать видео",
        category = ToolCategory.MEDIA,
        args = ArgsSchema.of(ArgField("seconds", ArgType.NUMBER)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val seconds = args.number("seconds")
        return if (seconds == null) "записать видео" else "записать видео на " + seconds + " секунд"
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        lastPath = null
        val seconds = args.number("seconds")
            ?: return ToolResult(
                ok = false,
                message = "Не понял, сколько секунд записывать видео.",
                failure = "no_seconds",
            )
        if (seconds !in MIN_SECONDS..MAX_SECONDS) {
            return ToolResult(
                ok = false,
                message = "Не могу записать видео на " + seconds + " секунд: можно от 1 до 60 секунд.",
                failure = "bad_seconds",
            )
        }
        return when (val result = camera.record(seconds.toInt())) {
            is VideoResult.Recorded -> {
                lastPath = result.path
                ToolResult(
                    ok = true,
                    message = "Видео записано: " + seconds + " сек.",
                    data = mapOf(
                        "path" to result.path,
                        "bytes" to result.bytes.toString(),
                        "seconds" to seconds.toString(),
                    ),
                )
            }
            is VideoResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на камеру. Выдай его в настройках приложения.",
                failure = "permission:" + result.permission,
            )
            is VideoResult.CameraBusy -> ToolResult(
                ok = false,
                message = "Камера занята другим приложением. Закрой его и повтори.",
                failure = "busy",
            )
            is VideoResult.NoCamera -> ToolResult(
                ok = false,
                message = "Камера на этом устройстве не найдена.",
                failure = "no_camera",
            )
            is VideoResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось записать видео: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val path = lastPath ?: return false
        val file = File(path)
        return file.exists() && file.length() > 0L
    }

    private companion object {
        const val MIN_SECONDS = 1L
        const val MAX_SECONDS = 60L
    }
}

/** «Как доехать до работы»: координаты из запомненного места и маршрут, уровень 1. */
class RoutePlaceTool(
    private val store: GeofenceStore,
    private val navigator: Navigator,
) : Tool {

    private var opened = false

    override val spec = ToolSpec(
        id = "route.place",
        title = "маршрут до места",
        category = ToolCategory.NAVIGATION,
        args = ArgsSchema.of(
            ArgField("place", ArgType.TEXT),
            ArgField("placeKey", ArgType.TEXT),
            ArgField("mode", ArgType.TEXT),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val place = args.text("place")?.trim().orEmpty()
        val base = if (place.isEmpty()) "построить маршрут" else "построить маршрут до " + place
        return if (args.text("mode") == MODE_TRANSIT) base + " на общественном транспорте" else base
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        opened = false
        val place = args.text("place")?.trim().orEmpty()
        val key = args.text("placeKey")?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val mode = args.text("mode")?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (mode != MODE_CAR && mode != MODE_TRANSIT) {
            return ToolResult(
                ok = false,
                message = "Не понял, как ехать: на машине или на общественном транспорте.",
                failure = "unknown_mode",
            )
        }
        val target = placeOf(key)
            ?: return ToolResult(
                ok = false,
                message = "Не знаю, где «" + place.ifEmpty { key } + "». Запомнить можно дом или работу: скажи «запомни, что это мой дом» или «запомни, что это моя работа», когда будешь там.",
                failure = "no_place",
            )
        val saved = try {
            store.place(target.key)
        } catch (e: Exception) {
            return ToolResult(
                ok = false,
                message = "Не получилось проверить место: " + (e.message ?: e.javaClass.simpleName) + ".",
                failure = "failed",
            )
        } ?: return ToolResult(ok = false, message = target.unknownMessage, failure = "no_place")
        return when (val result = navigator.route(saved.latitude, saved.longitude, mode)) {
            is LaunchResult.Opened -> {
                opened = true
                val tail = if (mode == MODE_TRANSIT) " на общественном транспорте" else ""
                ToolResult(
                    ok = true,
                    message = "Открыл маршрут до места «" + target.label + "»" + tail + ".",
                    data = mapOf(
                        "place" to target.label,
                        "latitude" to saved.latitude.toString(),
                        "longitude" to saved.longitude.toString(),
                        "mode" to mode,
                    ),
                )
            }
            is LaunchResult.Manual -> ToolResult(
                ok = false,
                message = "Сам маршрут не строю: " + result.reason + ". Открыл карты — выбери маршрут.",
                failure = "manual",
            )
            is LaunchResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось открыть навигатор: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = opened

    private fun placeOf(key: String): GeofencePlace? = when (key) {
        "дом", "дома", "домой" -> GeofencePlace.HOME
        "работа", "работы", "работу", "работе" -> GeofencePlace.WORK
        else -> GeofencePlace.byKey(key)
    }

    private companion object {
        const val MODE_CAR = "car"
        const val MODE_TRANSIT = "transit"
    }
}

/** «Найди кофейню рядом»: ближайшее место по виду, уровень 0, нужна сеть. */
class NearbyPlacesTool(private val places: PlacesService) : Tool {

    private var answered = false

    override val spec = ToolSpec(
        id = "places.nearby",
        title = "места рядом",
        category = ToolCategory.NAVIGATION,
        args = ArgsSchema.of(ArgField("kind", ArgType.TEXT)),
        level = { _, _ -> 0 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "найти рядом: " + kindTitle(args.text("kind"))

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        answered = false
        val kind = args.text("kind")?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (!kindKnown(kind)) {
            return ToolResult(
                ok = false,
                message = "Не понял, какие места искать. Скажи «кафе», «заправку» или «зарядную станцию».",
                failure = "unknown_kind",
            )
        }
        return when (val result = places.nearest(kind, 1)) {
            is PlacesResult.Found -> {
                answered = true
                val place = result.places.firstOrNull()
                if (place == null) {
                    ToolResult(ok = true, message = "Рядом " + kindGenitive(kind) + " не нашёл.")
                } else {
                    ToolResult(
                        ok = true,
                        message = nearestTitle(kind) + ": " + place.name + " — " + distance(place.distanceMeters) + ".",
                        data = mapOf(
                            "kind" to kind,
                            "name" to place.name,
                            "distance" to place.distanceMeters.toString(),
                            "latitude" to place.latitude.toString(),
                            "longitude" to place.longitude.toString(),
                        ),
                    )
                }
            }
            PlacesResult.NothingFound -> {
                answered = true
                ToolResult(ok = true, message = "Рядом " + kindGenitive(kind) + " не нашёл.")
            }
            PlacesResult.NoLocation -> ToolResult(
                ok = false,
                message = "Не знаю, где ты: нет координат.",
                failure = "no_location",
            )
            PlacesResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на геолокацию. Выдай его в настройках приложения.",
                failure = "permission:location",
            )
            PlacesResult.Offline -> ToolResult(
                ok = false,
                message = "Без сети места не найти.",
                failure = "offline",
            )
            is PlacesResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось найти места: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = answered

    private fun kindKnown(kind: String): Boolean = kind == "cafe" || kind == "fuel" || kind == "charging"

    private fun kindTitle(raw: String?): String = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        "cafe" -> "кафе"
        "fuel" -> "заправку"
        "charging" -> "зарядную станцию"
        else -> "места"
    }

    private fun nearestTitle(kind: String): String = when (kind) {
        "cafe" -> "Ближайшее кафе"
        "fuel" -> "Ближайшая заправка"
        else -> "Ближайшая зарядная станция"
    }

    private fun kindGenitive(kind: String): String = when (kind) {
        "cafe" -> "кафе"
        "fuel" -> "заправок"
        else -> "зарядных станций"
    }

    private fun distance(meters: Int): String =
        if (meters < 1_000) {
            meters.toString() + " м"
        } else {
            String.format(Locale.forLanguageTag("ru"), "%.1f км", meters / 1_000.0)
        }
}

/** «Кто поёт эту песню»: механизма распознавания нет — честный отказ. */
class MediaIdentifyTool : Tool {

    override val spec = ToolSpec(
        id = "media.identify",
        title = "распознать песню",
        category = ToolCategory.MEDIA,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "распознать песню"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = ToolResult(
        ok = false,
        message = "Распознавание песни не подключено: назвать трек не могу.",
        failure = "not_connected",
    )

    override suspend fun verify(args: Args): Boolean = false
}

/** «Добавь эту песню в плейлист»: управления плейлистами нет — честный отказ. */
class MediaPlaylistAddTool : Tool {

    override val spec = ToolSpec(
        id = "media.playlist_add",
        title = "добавить песню в плейлист",
        category = ToolCategory.MEDIA,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "добавить песню в плейлист"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = ToolResult(
        ok = false,
        message = "Управление плейлистами не подключено: добавить песню в плейлист не могу. Сделай это в музыкальном приложении.",
        failure = "not_connected",
    )

    override suspend fun verify(args: Args): Boolean = false
}

/** «Покажи пробки»: источника данных о пробках нет — честный отказ. */
class TrafficShowTool : Tool {

    override val spec = ToolSpec(
        id = "traffic.show",
        title = "пробки",
        category = ToolCategory.NAVIGATION,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "показать пробки"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = ToolResult(
        ok = false,
        message = "Данных о пробках нет: источник пробок не подключён. Открой карты сам — там пробки показывают.",
        failure = "not_connected",
    )

    override suspend fun verify(args: Args): Boolean = false
}

/** «Найди фото с моря»: поиск по содержимому фото не подключён — честный отказ. */
class PhotosSearchContentTool : Tool {

    override val spec = ToolSpec(
        id = "photos.search_content",
        title = "поиск фото по содержимому",
        category = ToolCategory.MEDIA,
        args = ArgsSchema.of(ArgField("query", ArgType.TEXT)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        "найти фото по содержимому: " + (args.text("query")?.trim().orEmpty())

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val query = args.text("query")?.trim().orEmpty()
        val message = if (query.isEmpty()) {
            "Поиск по содержимому фото не подключён: найти фото по описанию не могу."
        } else {
            "Поиск по содержимому фото не подключён: найти фото по запросу «" + query + "» не могу."
        }
        return ToolResult(ok = false, message = message, failure = "not_connected")
    }

    override suspend fun verify(args: Args): Boolean = false
}

/** «Запусти тренировку языка на 10 минут»: тренажёра нет — честный отказ. */
class LearningTrainTool : Tool {

    override val spec = ToolSpec(
        id = "learning.train",
        title = "тренировка языка",
        category = ToolCategory.OTHER,
        args = ArgsSchema.of(ArgField("minutes", ArgType.NUMBER)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val minutes = args.number("minutes")
        return if (minutes == null) "тренировка языка" else "тренировка языка на " + minutes + " минут"
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val minutes = args.number("minutes")
        val tail = if (minutes == null) "" else " на " + minutes + " минут"
        return ToolResult(
            ok = false,
            message = "Тренировка языка не подключена: запустить занятие" + tail + " не могу.",
            failure = "not_connected",
        )
    }

    override suspend fun verify(args: Args): Boolean = false
}

/** «Запиши новое слово в словарь»: словаря нет — честный отказ. */
class LearningDictionaryTool : Tool {

    override val spec = ToolSpec(
        id = "learning.dictionary",
        title = "словарь",
        category = ToolCategory.OTHER,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "записать слово в словарь"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = ToolResult(
        ok = false,
        message = "Словарь не подключён: записать новое слово не могу.",
        failure = "not_connected",
    )

    override suspend fun verify(args: Args): Boolean = false
}
