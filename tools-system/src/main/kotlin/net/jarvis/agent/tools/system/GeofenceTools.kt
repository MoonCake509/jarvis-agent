package net.jarvis.agent.tools.system

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.util.Locale
import kotlin.math.roundToInt

/** Место, для которого агент запоминает координаты и ставит напоминание. */
enum class GeofencePlace(val key: String, val title: String) {
    HOME("home", "домой"),
    WORK("work", "на работу");

    /** Название места в именительном падеже: «дом», «работа». */
    val label: String
        get() = when (this) {
            HOME -> "дом"
            WORK -> "работа"
        }

    /** «твой дом», «твоя работа». */
    val possessive: String
        get() = when (this) {
            HOME -> "твой дом"
            WORK -> "твоя работа"
        }

    /** «прихожу домой», «прихожу на работу». */
    val arriving: String
        get() = "прихожу " + title

    /** «ухожу из дома», «ухожу с работы». */
    val leaving: String
        get() = when (this) {
            HOME -> "ухожу из дома"
            WORK -> "ухожу с работы"
        }

    /** Честный отказ, когда координаты места ещё не сохранены. */
    val unknownMessage: String
        get() = when (this) {
            HOME -> "Не знаю, где твой дом. Скажи «запомни, что это мой дом», когда будешь там."
            WORK -> "Не знаю, где твоя работа. Скажи «запомни, что это моя работа», когда будешь там."
        }

    companion object {
        fun byKey(raw: String?): GeofencePlace? {
            val key = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            return entries.firstOrNull { it.key == key }
        }
    }
}

/** Направление срабатывания геозоны: вход или выход. */
enum class GeofenceTransition(val key: String, val verb: String) {
    ENTER("enter", "прихожу"),
    EXIT("exit", "ухожу");

    companion object {
        fun byKey(raw: String?): GeofenceTransition? {
            val key = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            return entries.firstOrNull { it.key == key }
        }

        fun fromFlag(on: Boolean): GeofenceTransition = if (on) ENTER else EXIT
    }
}

/** Запомненное место: координаты и время, когда их запомнили. */
data class SavedPlace(
    val key: String,
    val latitude: Double,
    val longitude: Double,
    val savedAtMillis: Long,
)

/** Зона напоминания: круг вокруг запомненного места и текст напоминания. */
data class GeofenceZone(
    val id: Long,
    val placeKey: String,
    val title: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float,
    val text: String,
    val transition: GeofenceTransition,
    val createdAtMillis: Long,
)

/** Чем закончилась регистрация или снятие геозоны в системе. */
sealed class GeofenceRegistration {
    object Registered : GeofenceRegistration()
    object NoFineLocation : GeofenceRegistration()
    object NoBackgroundLocation : GeofenceRegistration()
    data class Unavailable(val reason: String) : GeofenceRegistration()
    data class Failed(val reason: String) : GeofenceRegistration()
}

/** Хранилище зон и запомненных мест. id зонам назначает хранилище. */
interface GeofenceStore {
    suspend fun zones(): List<GeofenceZone>
    suspend fun add(zone: GeofenceZone): GeofenceZone
    suspend fun remove(id: Long): Boolean
    suspend fun place(key: String): SavedPlace?
    suspend fun savePlace(place: SavedPlace): SavedPlace
}

/** Системная регистрация геозон: на телефоне — LocationManager, в тестах — двойник. */
interface GeofenceRegistrar {
    fun register(zone: GeofenceZone): GeofenceRegistration
    fun unregister(zoneId: Long): GeofenceRegistration
}

/** Фразы и отказы геозон, общие для четырёх инструментов. */
private object GeofenceText {

    const val DEFAULT_RADIUS_METERS = 150f
    const val ALL_PLACES = "all"

    fun whenPhrase(place: GeofencePlace, transition: GeofenceTransition): String = when (transition) {
        GeofenceTransition.ENTER -> place.arriving
        GeofenceTransition.EXIT -> place.leaving
    }

    /** «когда прихожу домой» для зоны, прочитанной из хранилища. */
    fun whenPhrase(zone: GeofenceZone): String {
        val place = GeofencePlace.byKey(zone.placeKey)
        if (place != null) return whenPhrase(place, zone.transition)
        return zone.transition.verb + (if (zone.title.isEmpty()) "" else " " + zone.title)
    }

    fun placeName(zone: GeofenceZone): String = GeofencePlace.byKey(zone.placeKey)?.label ?: zone.title

    fun reason(e: Exception): String = e.message ?: e.javaClass.simpleName

    fun coord(value: Double): String =
        String.format(Locale.forLanguageTag("ru"), "%.5f", value)

    fun failure(registration: GeofenceRegistration): String = when (registration) {
        GeofenceRegistration.NoFineLocation -> "permission:fine_location"
        GeofenceRegistration.NoBackgroundLocation -> "permission:background_location"
        is GeofenceRegistration.Unavailable -> "unavailable"
        is GeofenceRegistration.Failed -> "failed"
        GeofenceRegistration.Registered -> ""
    }

    fun registerMessage(registration: GeofenceRegistration): String = when (registration) {
        GeofenceRegistration.NoFineLocation ->
            "Нет разрешения на точную геолокацию. Без него геозона не сработает. Выдай разрешение в настройках приложения."
        GeofenceRegistration.NoBackgroundLocation ->
            "Нет разрешения на геолокацию в фоне. Без него напоминание не сработает, когда приложение закрыто. Выдай разрешение «Разрешить всегда» в настройках приложения."
        is GeofenceRegistration.Unavailable ->
            "Геозоны недоступны: " + registration.reason + "."
        is GeofenceRegistration.Failed ->
            "Не получилось зарегистрировать геозону: " + registration.reason + "."
        GeofenceRegistration.Registered -> ""
    }
}

/**
 * «Запомни, что это мой дом»: берёт текущую точку телефона и сохраняет её
 * как дом или работу. Без геолокации координат не выдумывает.
 */
class RememberPlaceTool(
    private val location: LocationProvider,
    private val store: GeofenceStore,
) : Tool {

    private var saved: SavedPlace? = null

    override val spec = ToolSpec(
        id = "geofence.remember_place",
        title = "запомнить место",
        category = ToolCategory.NOTES,
        args = ArgsSchema.of(ArgField("place", ArgType.TEXT)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val place = GeofencePlace.byKey(args.text("place"))
        return if (place == null) "запомнить место" else "запомнить, где " + place.possessive
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        saved = null
        val place = GeofencePlace.byKey(args.text("place"))
            ?: return ToolResult(
                ok = false,
                message = "Не понял, какое место запомнить. Скажи «дом» или «работа».",
                failure = "unknown_place",
            )
        return when (val result = location.current()) {
            is LocationResult.Fix -> {
                val fix = result.fix
                val candidate = SavedPlace(place.key, fix.latitude, fix.longitude, System.currentTimeMillis())
                val stored = try {
                    store.savePlace(candidate)
                } catch (e: Exception) {
                    return ToolResult(
                        ok = false,
                        message = "Не получилось сохранить место: " + GeofenceText.reason(e) + ".",
                        failure = "failed",
                    )
                }
                saved = stored
                ToolResult(
                    ok = true,
                    message = "Запомнил, где " + place.possessive + ": широта " + GeofenceText.coord(fix.latitude) +
                        ", долгота " + GeofenceText.coord(fix.longitude) +
                        ", точность " + fix.accuracyMeters.roundToInt() + " м.",
                    data = mapOf(
                        "place" to place.key,
                        "latitude" to fix.latitude.toString(),
                        "longitude" to fix.longitude.toString(),
                    ),
                )
            }
            is LocationResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на геолокацию. Выдай его в настройках приложения.",
                failure = "permission:location",
            )
            is LocationResult.Unavailable -> ToolResult(
                ok = false,
                message = "Не смог определить место: телефон не дал координат.",
                failure = "unavailable",
            )
            is LocationResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось определить место: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Проверяем по данным: в хранилище лежит именно та точка, о которой отчитались. */
    override suspend fun verify(args: Args): Boolean {
        val expected = saved ?: return false
        val place = GeofencePlace.byKey(args.text("place")) ?: return false
        if (expected.key != place.key) return false
        val stored = try {
            store.place(place.key)
        } catch (e: Exception) {
            return false
        } ?: return false
        return stored.latitude == expected.latitude && stored.longitude == expected.longitude
    }
}

/**
 * «Напомни поливать цветы, когда я прихожу домой»: зона вокруг запомненного
 * места. Если система регистрацию не приняла, запись откатывается.
 */
class CreateGeofenceTool(
    private val store: GeofenceStore,
    private val registrar: GeofenceRegistrar,
) : Tool {

    private var created: GeofenceZone? = null
    private var registered: Boolean = false

    override val spec = ToolSpec(
        id = "geofence.create",
        title = "напоминание по геозоне",
        category = ToolCategory.NOTES,
        args = ArgsSchema.of(
            ArgField("place", ArgType.TEXT),
            ArgField("text", ArgType.TEXT),
            ArgField("on", ArgType.FLAG),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val place = GeofencePlace.byKey(args.text("place"))
        val on = args.flag("on")
        val text = args.text("text")?.trim().orEmpty()
        if (place == null || on == null) {
            return if (text.isEmpty()) "напоминание по геозоне" else "напоминание по геозоне: «" + text + "»"
        }
        val quote = if (text.isEmpty()) "напоминание" else "«" + text + "»"
        return "напоминать " + quote + ", когда " + GeofenceText.whenPhrase(place, GeofenceTransition.fromFlag(on))
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        created = null
        registered = false
        val place = GeofencePlace.byKey(args.text("place"))
            ?: return ToolResult(
                ok = false,
                message = "Не понял, какое место. Скажи «домой» или «на работу».",
                failure = "unknown_place",
            )
        val text = args.text("text")?.trim().orEmpty()
        if (text.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, о чём напомнить.", failure = "no_text")
        }
        val on = args.flag("on")
            ?: return ToolResult(
                ok = false,
                message = "Не понял, напоминать при входе в место или при выходе.",
                failure = "no_direction",
            )
        val transition = GeofenceTransition.fromFlag(on)
        val savedPlace = try {
            store.place(place.key)
        } catch (e: Exception) {
            return ToolResult(
                ok = false,
                message = "Не получилось проверить место: " + GeofenceText.reason(e) + ".",
                failure = "failed",
            )
        } ?: return ToolResult(ok = false, message = place.unknownMessage, failure = "no_place")
        val zone = GeofenceZone(
            id = 0L,
            placeKey = place.key,
            title = place.label,
            latitude = savedPlace.latitude,
            longitude = savedPlace.longitude,
            radiusMeters = GeofenceText.DEFAULT_RADIUS_METERS,
            text = text,
            transition = transition,
            createdAtMillis = System.currentTimeMillis(),
        )
        val added = try {
            store.add(zone)
        } catch (e: Exception) {
            return ToolResult(
                ok = false,
                message = "Не получилось сохранить напоминание: " + GeofenceText.reason(e) + ".",
                failure = "failed",
            )
        }
        val registration = try {
            registrar.register(added)
        } catch (e: Exception) {
            GeofenceRegistration.Failed(GeofenceText.reason(e))
        }
        if (registration !is GeofenceRegistration.Registered) {
            try {
                store.remove(added.id)
            } catch (e: Exception) {
                // запись убрать не удалось — проверка результата это покажет
            }
            return ToolResult(
                ok = false,
                message = GeofenceText.registerMessage(registration),
                failure = GeofenceText.failure(registration),
            )
        }
        created = added
        registered = true
        return ToolResult(
            ok = true,
            message = "Создал напоминание по геозоне: «" + text + "» — когда " +
                GeofenceText.whenPhrase(place, transition) + " (" + place.label + ").",
            data = mapOf(
                "id" to added.id.toString(),
                "place" to place.key,
                "transition" to transition.key,
                "text" to text,
                "radius" to added.radiusMeters.roundToInt().toString(),
            ),
        )
    }

    /** Проверяем по данным: система зону зарегистрировала, а в хранилище лежит именно она. */
    override suspend fun verify(args: Args): Boolean {
        val zone = created ?: return false
        if (!registered) return false
        val zones = try {
            store.zones()
        } catch (e: Exception) {
            return false
        }
        return zones.any { stored ->
            stored.id == zone.id &&
                stored.placeKey == zone.placeKey &&
                stored.text == zone.text &&
                stored.transition == zone.transition &&
                stored.latitude == zone.latitude &&
                stored.longitude == zone.longitude
        }
    }
}

/** «Какие напоминания по геозонам меня ждут»: чтение, уровень 0. */
class ListGeofencesTool(private val store: GeofenceStore) : Tool {

    private var listed: List<GeofenceZone>? = null

    override val spec = ToolSpec(
        id = "geofence.list",
        title = "напоминания по геозонам",
        category = ToolCategory.NOTES,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "напоминания по геозонам"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        listed = null
        val zones = try {
            store.zones()
        } catch (e: Exception) {
            return ToolResult(
                ok = false,
                message = "Не получилось прочитать напоминания по геозонам: " + GeofenceText.reason(e) + ".",
                failure = "failed",
            )
        }
        listed = zones
        if (zones.isEmpty()) {
            return ToolResult(
                ok = true,
                message = "Активных напоминаний по геозонам нет.",
                data = mapOf("count" to "0"),
            )
        }
        val text = zones.joinToString("; ") { zone ->
            "«" + zone.text + "» — когда " + GeofenceText.whenPhrase(zone)
        }
        return ToolResult(
            ok = true,
            message = "Активные напоминания по геозонам: " + text + ".",
            data = mapOf("count" to zones.size.toString()),
        )
    }

    /** Показанный список должен совпадать с тем, что сейчас в хранилище. */
    override suspend fun verify(args: Args): Boolean {
        val expected = listed ?: return false
        val actual = try {
            store.zones()
        } catch (e: Exception) {
            return false
        }
        return actual == expected
    }
}

/** «Убери напоминание про дом»: снимает геозоны и удаляет записи. Уровень 3. */
class DeleteGeofenceTool(
    private val store: GeofenceStore,
    private val registrar: GeofenceRegistrar,
) : Tool {

    private var attempted: Boolean = false
    private var target: String? = null

    override val spec = ToolSpec(
        id = "geofence.delete",
        title = "удалить напоминания по геозонам",
        category = ToolCategory.NOTES,
        args = ArgsSchema.of(ArgField("place", ArgType.TEXT)),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val raw = args.text("place")?.trim()?.lowercase(Locale.ROOT)
        if (raw == GeofenceText.ALL_PLACES) return "удалить все напоминания по геозонам"
        val place = GeofencePlace.byKey(raw)
        return if (place == null) "удалить напоминания по геозонам" else "удалить напоминания по геозоне: " + place.label
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        attempted = false
        target = null
        val raw = args.text("place")?.trim()?.lowercase(Locale.ROOT)
        val all = raw == GeofenceText.ALL_PLACES
        val place = if (all) null else GeofencePlace.byKey(raw)
        if (!all && place == null) {
            return ToolResult(
                ok = false,
                message = "Не понял, какое место. Скажи «дом», «работа» или «все».",
                failure = "unknown_place",
            )
        }
        val zones = try {
            store.zones()
        } catch (e: Exception) {
            return ToolResult(
                ok = false,
                message = "Не получилось прочитать напоминания по геозонам: " + GeofenceText.reason(e) + ".",
                failure = "failed",
            )
        }
        val selected = if (all) zones else zones.filter { it.placeKey == place?.key }
        attempted = true
        target = if (all) GeofenceText.ALL_PLACES else place?.key
        if (selected.isEmpty()) {
            val where = if (all) "Напоминаний по геозонам нет" else "Напоминаний по геозоне «" + (place?.label ?: "") + "» нет"
            return ToolResult(ok = true, message = where + " — удалять нечего.", data = mapOf("removed" to "0"))
        }
        var removed = 0
        var failedCount = 0
        var firstProblem: String? = null
        for (zone in selected) {
            val result = try {
                registrar.unregister(zone.id)
            } catch (e: Exception) {
                GeofenceRegistration.Failed(GeofenceText.reason(e))
            }
            if (result is GeofenceRegistration.Registered) {
                val gone = try {
                    store.remove(zone.id)
                } catch (e: Exception) {
                    false
                }
                if (gone) removed++ else {
                    failedCount++
                    if (firstProblem == null) firstProblem = "не получилось убрать запись «" + zone.text + "»"
                }
            } else {
                failedCount++
                if (firstProblem == null) firstProblem = unregisterProblem(result)
            }
        }
        if (failedCount == 0) {
            val where = if (all) "Все напоминания по геозонам" else "Напоминания по геозоне «" + (place?.label ?: "") + "»"
            return ToolResult(
                ok = true,
                message = where + " удалены: " + removed + ".",
                data = mapOf("removed" to removed.toString()),
            )
        }
        val message = if (removed == 0) {
            "Не получилось удалить напоминания: " + firstProblem + "."
        } else {
            "Удалил напоминаний: " + removed + ", но " + failedCount + " снять не удалось: " + firstProblem + "."
        }
        return ToolResult(
            ok = false,
            message = message,
            data = mapOf("removed" to removed.toString(), "failed" to failedCount.toString()),
            failure = "failed",
        )
    }

    /** Проверяем по данным: зон выбранного места в хранилище больше нет. */
    override suspend fun verify(args: Args): Boolean {
        if (!attempted) return false
        val expected = target ?: return false
        val zones = try {
            store.zones()
        } catch (e: Exception) {
            return false
        }
        return if (expected == GeofenceText.ALL_PLACES) {
            zones.isEmpty()
        } else {
            zones.none { it.placeKey == expected }
        }
    }

    private fun unregisterProblem(result: GeofenceRegistration): String = when (result) {
        GeofenceRegistration.NoFineLocation -> "нет разрешения на точную геолокацию"
        GeofenceRegistration.NoBackgroundLocation -> "нет разрешения на геолокацию в фоне"
        is GeofenceRegistration.Unavailable -> "служба геозон недоступна: " + result.reason
        is GeofenceRegistration.Failed -> "не получилось снять зону: " + result.reason
        GeofenceRegistration.Registered -> ""
    }
}
