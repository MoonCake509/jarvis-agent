package net.jarvis.agent.tools.home

import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import java.util.Locale
import kotlin.math.abs

/**
 * Адаптер Home Assistant по REST API: GET /api/states для поиска сущностей,
 * POST /api/services/<domain>/<service> для команд и повторное чтение для
 * проверки результата. Если настроек нет или хаб не ответил — честный отказ.
 */
class HomeAssistantHub(
    private val transport: HomeTransport,
    private val settings: HomeSettings,
) : SmartHomeHub {

    @Volatile
    private var sceneCache: List<SceneEntry> = emptyList()

    override fun sceneSafety(name: String): SceneSafety {
        val cache = sceneCache
        if (cache.isEmpty() || name.isBlank()) return SceneSafety.UNKNOWN
        val matched = cache.filter { HaText.matches(it.entity, name) }
        if (matched.isEmpty()) return SceneSafety.UNKNOWN
        if (matched.any { it.safety == SceneSafety.HAS_LOCKS_OR_ALARM }) return SceneSafety.HAS_LOCKS_OR_ALARM
        if (matched.any { it.safety == SceneSafety.UNKNOWN }) return SceneSafety.UNKNOWN
        return SceneSafety.SAFE
    }

    override suspend fun perform(action: HomeAction): HomeOutcome {
        val url = settings.baseUrl()?.trim().orEmpty()
        val token = settings.token()?.trim().orEmpty()
        if (url.isEmpty() || token.isEmpty()) return HomeOutcome.NotConfigured(NOT_CONFIGURED_MESSAGE)

        val states = when (val loaded = loadStates()) {
            is Loaded.Ok -> loaded.entities
            is Loaded.Error -> return loaded.outcome
        }
        updateSceneCache(states)

        return when (action) {
            is HomeAction.Light -> performLight(states, action)
            is HomeAction.Climate -> performClimate(states, action)
            is HomeAction.Cover -> performCover(states, action)
            is HomeAction.Lock -> performLock(states, action)
            is HomeAction.Garage -> performGarage(states, action)
            is HomeAction.Scene -> performScene(states, action)
            is HomeAction.Alarm -> performAlarm(states, action)
            is HomeAction.Camera -> performCamera(states, action)
            is HomeAction.Media -> performMedia(states, action)
            is HomeAction.Kettle -> performKettle(states, action)
            HomeAction.Consumption -> performConsumption(states)
        }
    }

    private suspend fun performLight(entities: List<HaEntity>, action: HomeAction.Light): HomeOutcome {
        val targets = if (action.all) {
            entities.filter { it.domain == "light" }
        } else {
            when (val picked = pick(entities, "light", action.room, WHAT_LIGHT)) {
                is Picked.One -> listOf(picked.entity)
                is Picked.Many -> picked.entities
                is Picked.Miss -> return HomeOutcome.NotFound(picked.message)
            }
        }
        if (targets.isEmpty()) return HomeOutcome.NotFound(notFound(WHAT_LIGHT))
        val service = if (action.on) "turn_on" else "turn_off"
        for (entity in targets) {
            postService("light", service, entityOnly(entity.entityId))?.let { return it }
        }
        val expected = if (action.on) "on" else "off"
        val check = verifyAll(targets) { it.state.trim().lowercase(Locale.ROOT) == expected }
        val label = when {
            action.all -> " везде"
            !action.room.isNullOrBlank() -> " в " + action.room.trim()
            else -> ""
        }
        val success = if (action.on) "Свет" + label + " включён." else "Свет" + label + " выключен."
        return HomeOutcome.Done(
            message = if (check.verified) success else check.message,
            entityId = targets.joinToString(",") { it.entityId },
            verified = check.verified,
        )
    }

    private suspend fun performClimate(entities: List<HaEntity>, action: HomeAction.Climate): HomeOutcome {
        val target = when (val picked = pick(entities, "climate", action.room, WHAT_CLIMATE)) {
            is Picked.One -> picked.entity
            is Picked.Many -> return HomeOutcome.NotFound(AMBIGUOUS_ROOM_MESSAGE)
            is Picked.Miss -> return HomeOutcome.NotFound(picked.message)
        }
        val body = Json.obj(
            "entity_id" to Json.str(target.entityId),
            "temperature" to Json.num(action.temperature.toLong()),
        )
        postService("climate", "set_temperature", body)?.let { return it }
        val expected = action.temperature.toDouble()
        val check = verifyState(target.entityId) { entity ->
            val actual = entity.attrNumber("temperature")
            actual != null && abs(actual - expected) < 0.01
        }
        val where = if (!action.room.isNullOrBlank()) " в " + action.room.trim() else ""
        val success = "Температура" + where + " установлена на " + action.temperature + "°."
        return HomeOutcome.Done(
            message = if (check is Check.Confirmed) success else (check as Check.NotConfirmed).message,
            entityId = target.entityId,
            verified = check is Check.Confirmed,
        )
    }

    private suspend fun performCover(entities: List<HaEntity>, action: HomeAction.Cover): HomeOutcome {
        val target = when (val picked = pick(entities, "cover", action.room, WHAT_COVER) { !HaText.isGarage(it) }) {
            is Picked.One -> picked.entity
            is Picked.Many -> return HomeOutcome.NotFound(AMBIGUOUS_ROOM_MESSAGE)
            is Picked.Miss -> return HomeOutcome.NotFound(picked.message)
        }
        val service = if (action.open) "open_cover" else "close_cover"
        postService("cover", service, entityOnly(target.entityId))?.let { return it }
        val expected = if (action.open) "open" else "closed"
        val check = verifyState(target.entityId) { it.state.trim().lowercase(Locale.ROOT) == expected }
        val where = if (!action.room.isNullOrBlank()) " в " + action.room.trim() else ""
        val success = "Шторы" + where + (if (action.open) " открыты." else " закрыты.")
        return HomeOutcome.Done(
            message = if (check is Check.Confirmed) success else (check as Check.NotConfirmed).message,
            entityId = target.entityId,
            verified = check is Check.Confirmed,
        )
    }

    private suspend fun performLock(entities: List<HaEntity>, action: HomeAction.Lock): HomeOutcome {
        val target = when (val picked = pick(entities, "lock", action.room, WHAT_LOCK)) {
            is Picked.One -> picked.entity
            is Picked.Many -> return HomeOutcome.NotFound(AMBIGUOUS_ROOM_MESSAGE)
            is Picked.Miss -> return HomeOutcome.NotFound(picked.message)
        }
        val service = if (action.lock) "lock" else "unlock"
        postService("lock", service, entityOnly(target.entityId))?.let { return it }
        val expected = if (action.lock) "locked" else "unlocked"
        val check = verifyState(target.entityId) { it.state.trim().lowercase(Locale.ROOT) == expected }
        val where = if (!action.room.isNullOrBlank()) " в " + action.room.trim() else ""
        val success = "Дверь" + where + (if (action.lock) " заперта." else " открыта.")
        return HomeOutcome.Done(
            message = if (check is Check.Confirmed) success else (check as Check.NotConfirmed).message,
            entityId = target.entityId,
            verified = check is Check.Confirmed,
        )
    }

    private suspend fun performGarage(entities: List<HaEntity>, action: HomeAction.Garage): HomeOutcome {
        val candidates = entities.filter { it.domain == "cover" && HaText.isGarage(it) }
        val target = when (candidates.size) {
            0 -> return HomeOutcome.NotFound(notFound(WHAT_GARAGE))
            1 -> candidates[0]
            else -> return HomeOutcome.NotFound("Не понял, какой именно гараж.")
        }
        val service = if (action.open) "open_cover" else "close_cover"
        postService("cover", service, entityOnly(target.entityId))?.let { return it }
        val expected = if (action.open) "open" else "closed"
        val check = verifyState(target.entityId) { it.state.trim().lowercase(Locale.ROOT) == expected }
        val success = if (action.open) "Гараж открыт." else "Гараж закрыт."
        return HomeOutcome.Done(
            message = if (check is Check.Confirmed) success else (check as Check.NotConfirmed).message,
            entityId = target.entityId,
            verified = check is Check.Confirmed,
        )
    }

    private suspend fun performScene(entities: List<HaEntity>, action: HomeAction.Scene): HomeOutcome {
        val name = action.name.trim()
        if (name.isEmpty()) return HomeOutcome.NotFound(notFound(WHAT_SCENE))
        val candidates = entities.filter { it.domain == "scene" && HaText.matches(it, name) }
        val target = when (candidates.size) {
            0 -> return HomeOutcome.NotFound(notFound(WHAT_SCENE))
            1 -> candidates[0]
            else -> return HomeOutcome.NotFound("Нашёл несколько сценариев с таким названием. Уточни, какой именно.")
        }
        postService("scene", "turn_on", entityOnly(target.entityId))?.let { return it }
        // У сценария нет собственного состояния результата: подтверждаем,
        // что сервис отработал и сущность сценария на месте.
        val check = verifyState(target.entityId) { true }
        val success = "Сценарий «" + name + "» запущен."
        return HomeOutcome.Done(
            message = if (check is Check.Confirmed) success else (check as Check.NotConfirmed).message,
            entityId = target.entityId,
            verified = check is Check.Confirmed,
        )
    }

    private suspend fun performAlarm(entities: List<HaEntity>, action: HomeAction.Alarm): HomeOutcome {
        val candidates = entities.filter { it.domain == "alarm_control_panel" }
        val target = when (candidates.size) {
            0 -> return HomeOutcome.NotFound(notFound(WHAT_ALARM))
            1 -> candidates[0]
            else -> return HomeOutcome.NotFound("Не понял, какую именно сигнализацию.")
        }
        val service = if (action.on) "alarm_arm_away" else "alarm_disarm"
        postService("alarm_control_panel", service, entityOnly(target.entityId))?.let { return it }
        val expected = if (action.on) "armed_away" else "disarmed"
        val check = verifyState(target.entityId) { it.state.trim().lowercase(Locale.ROOT) == expected }
        val success = if (action.on) "Сигнализация поставлена на охрану." else "Сигнализация снята с охраны."
        return HomeOutcome.Done(
            message = if (check is Check.Confirmed) success else (check as Check.NotConfirmed).message,
            entityId = target.entityId,
            verified = check is Check.Confirmed,
        )
    }

    private fun performCamera(entities: List<HaEntity>, action: HomeAction.Camera): HomeOutcome {
        val name = action.name.trim()
        if (name.isEmpty()) return HomeOutcome.NotFound(notFound(WHAT_CAMERA))
        val candidates = entities.filter { it.domain == "camera" && HaText.matches(it, name) }
        val target = when (candidates.size) {
            0 -> return HomeOutcome.NotFound(notFound(WHAT_CAMERA))
            1 -> candidates[0]
            else -> return HomeOutcome.NotFound(AMBIGUOUS_ROOM_MESSAGE)
        }
        val state = target.state.trim()
        val unavailable = state.isEmpty() || state.lowercase(Locale.ROOT) in UNAVAILABLE_STATES
        val message = if (unavailable) {
            "Камера " + name + " сейчас недоступна."
        } else {
            "Камера " + name + ": состояние " + state + "."
        }
        // Камера только читается: никаких команд записи не отправляем.
        return HomeOutcome.Done(message, target.entityId, !unavailable)
    }

    private suspend fun performMedia(entities: List<HaEntity>, action: HomeAction.Media): HomeOutcome {
        val players = entities.filter { it.domain == "media_player" }
        val targets = if (action.all) {
            players
        } else {
            when (players.size) {
                0 -> return HomeOutcome.NotFound(notFound(WHAT_MEDIA))
                1 -> players
                else -> return HomeOutcome.NotFound(AMBIGUOUS_ROOM_MESSAGE)
            }
        }
        if (targets.isEmpty()) return HomeOutcome.NotFound(notFound(WHAT_MEDIA))
        for (entity in targets) {
            val service = if (action.on) {
                if (supports(entity, FEATURE_TURN_ON)) "turn_on" else "media_play"
            } else {
                if (supports(entity, FEATURE_TURN_OFF)) "turn_off" else "media_pause"
            }
            postService("media_player", service, entityOnly(entity.entityId))?.let { return it }
        }
        val expected = if (action.on) MEDIA_ON_STATES else MEDIA_OFF_STATES
        val check = verifyAll(targets) { it.state.trim().lowercase(Locale.ROOT) in expected }
        val where = if (action.all) " во всех комнатах" else ""
        val success = if (action.on) "Музыка включена" + where + "." else "Музыка выключена" + where + "."
        return HomeOutcome.Done(
            message = if (check.verified) success else check.message,
            entityId = targets.joinToString(",") { it.entityId },
            verified = check.verified,
        )
    }

    private suspend fun performKettle(entities: List<HaEntity>, action: HomeAction.Kettle): HomeOutcome {
        val candidates = entities.filter { it.domain == "switch" && HaText.isKettle(it) }
        val target = when (candidates.size) {
            0 -> return HomeOutcome.NotFound(notFound(WHAT_KETTLE))
            1 -> candidates[0]
            else -> return HomeOutcome.NotFound("Не понял, какой именно чайник.")
        }
        val service = if (action.on) "turn_on" else "turn_off"
        postService("switch", service, entityOnly(target.entityId))?.let { return it }
        val expected = if (action.on) "on" else "off"
        val check = verifyState(target.entityId) { it.state.trim().lowercase(Locale.ROOT) == expected }
        val success = if (action.on) "Чайник включён." else "Чайник выключен."
        return HomeOutcome.Done(
            message = if (check is Check.Confirmed) success else (check as Check.NotConfirmed).message,
            entityId = target.entityId,
            verified = check is Check.Confirmed,
        )
    }

    private fun performConsumption(entities: List<HaEntity>): HomeOutcome {
        val sensors = entities.filter { it.domain == "sensor" && it.deviceClass in CONSUMPTION_CLASSES }
        if (sensors.isEmpty()) return HomeOutcome.NotFound(notFound(WHAT_CONSUMPTION))
        val readings = sensors.map { sensor ->
            val raw = sensor.state.trim()
            val valid = raw.isNotEmpty() && raw.lowercase(Locale.ROOT) !in UNAVAILABLE_STATES
            ConsumptionReading(sensor, raw, valid)
        }
        val valid = readings.filter { it.valid }
        if (valid.isEmpty()) {
            return HomeOutcome.Done(
                message = "Датчик потребления сейчас не отдаёт значение.",
                entityId = sensors.joinToString(",") { it.entityId },
                verified = false,
            )
        }
        val parts = valid.map { reading ->
            val value = reading.raw + (if (reading.entity.unit.isNotEmpty()) " " + reading.entity.unit else "")
            if (valid.size > 1 && reading.entity.friendlyName.isNotEmpty()) {
                reading.entity.friendlyName + ": " + value
            } else {
                value
            }
        }
        return HomeOutcome.Done(
            message = "Потребление: " + parts.joinToString(", ") + ".",
            entityId = sensors.joinToString(",") { it.entityId },
            verified = valid.size == readings.size,
        )
    }

    private fun updateSceneCache(entities: List<HaEntity>) {
        sceneCache = entities.filter { it.domain == "scene" }.map { SceneEntry(it, safetyOf(it)) }
    }

    private fun safetyOf(entity: HaEntity): SceneSafety {
        val members = sceneMembers(entity) ?: return SceneSafety.UNKNOWN
        val dangerous = members.any { member ->
            val domain = member.substringBefore('.', "").lowercase(Locale.ROOT)
            domain == "lock" || domain == "alarm_control_panel"
        }
        return if (dangerous) SceneSafety.HAS_LOCKS_OR_ALARM else SceneSafety.SAFE
    }

    private fun pick(
        entities: List<HaEntity>,
        domain: String,
        room: String?,
        what: String,
        accept: (HaEntity) -> Boolean = { true },
    ): Picked {
        val base = entities.filter { it.domain == domain && accept(it) }
        if (room.isNullOrBlank()) {
            return when (base.size) {
                0 -> Picked.Miss(notFound(what))
                1 -> Picked.One(base[0])
                else -> Picked.Miss(AMBIGUOUS_ROOM_MESSAGE)
            }
        }
        val inRoom = base.filter { HaText.matches(it, room) }
        return when (inRoom.size) {
            0 -> Picked.Miss(notFound(what))
            1 -> Picked.One(inRoom[0])
            // Не выбираем устройство наугад, если в комнате их несколько.
            else -> Picked.Many(inRoom)
        }
    }

    private fun supports(entity: HaEntity, bit: Long): Boolean {
        val raw = entity.attributes["supported_features"] ?: return true
        val features = raw.asLong() ?: raw.asNum()?.toLong() ?: return true
        return (features and bit) != 0L
    }

    private suspend fun verifyState(entityId: String, expected: (HaEntity) -> Boolean): Check =
        when (val back = readEntity(entityId)) {
            is ReadBack.State ->
                if (expected(back.entity)) Check.Confirmed else Check.NotConfirmed(UNVERIFIED_MESSAGE)
            is ReadBack.Missing -> Check.NotConfirmed(UNVERIFIED_MESSAGE)
            is ReadBack.Problem -> Check.NotConfirmed(CANNOT_VERIFY_MESSAGE)
        }

    private suspend fun verifyAll(targets: List<HaEntity>, expected: (HaEntity) -> Boolean): BulkCheck {
        var allVerified = true
        var firstFailure: String? = null
        for (target in targets) {
            when (val check = verifyState(target.entityId, expected)) {
                is Check.Confirmed -> Unit
                is Check.NotConfirmed -> {
                    allVerified = false
                    if (firstFailure == null) firstFailure = check.message
                }
            }
        }
        return BulkCheck(allVerified, firstFailure ?: UNVERIFIED_MESSAGE)
    }

    private sealed interface ReadBack {
        data class State(val entity: HaEntity) : ReadBack
        data class Missing(val entityId: String) : ReadBack
        data class Problem(val message: String) : ReadBack
    }

    private sealed interface Check {
        data object Confirmed : Check
        data class NotConfirmed(val message: String) : Check
    }

    private data class BulkCheck(val verified: Boolean, val message: String)

    private sealed interface Picked {
        data class One(val entity: HaEntity) : Picked
        data class Many(val entities: List<HaEntity>) : Picked
        data class Miss(val message: String) : Picked
    }

    private sealed interface Loaded {
        data class Ok(val entities: List<HaEntity>) : Loaded
        data class Error(val outcome: HomeOutcome.Failed) : Loaded
    }

    private data class SceneEntry(val entity: HaEntity, val safety: SceneSafety)

    private data class ConsumptionReading(val entity: HaEntity, val raw: String, val valid: Boolean)

    private suspend fun loadStates(): Loaded {
        val reply = when (val result = transport.get(STATES_PATH)) {
            is HomeTransportResult.Timeout -> return Loaded.Error(HomeOutcome.Failed(TIMEOUT_MESSAGE, "timeout"))
            is HomeTransportResult.Network -> return Loaded.Error(HomeOutcome.Failed(NETWORK_MESSAGE, "network"))
            is HomeTransportResult.Reply -> result
        }
        failureOf(reply)?.let { return Loaded.Error(it) }
        val parsed = parseEntities(reply.body)
            ?: return Loaded.Error(HomeOutcome.Failed(BAD_RESPONSE_MESSAGE, "bad_response"))
        return Loaded.Ok(parsed)
    }

    private suspend fun readEntity(entityId: String): ReadBack =
        when (val loaded = loadStates()) {
            is Loaded.Error -> ReadBack.Problem(loaded.outcome.message)
            is Loaded.Ok -> {
                updateSceneCache(loaded.entities)
                val entity = loaded.entities.firstOrNull { it.entityId == entityId }
                if (entity == null) ReadBack.Missing(entityId) else ReadBack.State(entity)
            }
        }

    private suspend fun postService(domain: String, service: String, body: JsonValue): HomeOutcome.Failed? {
        val path = "/api/services/" + domain + "/" + service
        val result = transport.post(path, Json.write(body))
        return when (result) {
            is HomeTransportResult.Timeout -> HomeOutcome.Failed(TIMEOUT_MESSAGE, "timeout")
            is HomeTransportResult.Network -> HomeOutcome.Failed(NETWORK_MESSAGE, "network")
            is HomeTransportResult.Reply -> failureOf(result)
        }
    }

    private fun failureOf(reply: HomeTransportResult.Reply): HomeOutcome.Failed? {
        if (reply.code == 401 || reply.code == 403) return HomeOutcome.Failed(UNAUTHORIZED_MESSAGE, "unauthorized")
        if (reply.code !in 200..299) {
            return HomeOutcome.Failed("Home Assistant ответил кодом " + reply.code + ".", "http_" + reply.code)
        }
        return null
    }

    private fun entityOnly(entityId: String): JsonValue = Json.obj("entity_id" to Json.str(entityId))

    private fun notFound(what: String): String = "Не нашёл " + what + " в умном доме."

    private companion object {
        const val STATES_PATH = "/api/states"
        const val NOT_CONFIGURED_MESSAGE = "Умный дом не настроен. Укажи адрес и токен Home Assistant в настройках."
        const val UNAUTHORIZED_MESSAGE = "Home Assistant не принял токен. Проверь токен в настройках."
        const val TIMEOUT_MESSAGE = "Home Assistant не ответил вовремя."
        const val NETWORK_MESSAGE = "Home Assistant недоступен: нет связи."
        const val BAD_RESPONSE_MESSAGE = "Home Assistant ответил не так, как я ждал. Ничего не делаю."
        const val UNVERIFIED_MESSAGE = "Отправил команду, но состояние не изменилось."
        const val CANNOT_VERIFY_MESSAGE = "Отправил команду, но не смог проверить состояние."
        const val AMBIGUOUS_ROOM_MESSAGE = "Не понял, где именно: укажи комнату."
        const val WHAT_LIGHT = "свет"
        const val WHAT_CLIMATE = "термостат"
        const val WHAT_COVER = "шторы"
        const val WHAT_LOCK = "замок"
        const val WHAT_GARAGE = "гараж"
        const val WHAT_SCENE = "сценарий"
        const val WHAT_ALARM = "сигнализацию"
        const val WHAT_CAMERA = "камеру"
        const val WHAT_MEDIA = "колонку"
        const val WHAT_KETTLE = "чайник"
        const val WHAT_CONSUMPTION = "датчик потребления"
        const val FEATURE_TURN_OFF = 128L
        const val FEATURE_TURN_ON = 256L
        val UNAVAILABLE_STATES = setOf("unknown", "unavailable")
        val MEDIA_ON_STATES = setOf("playing", "on")
        val MEDIA_OFF_STATES = setOf("off", "paused", "idle")
        val CONSUMPTION_CLASSES = setOf("power", "energy")
    }
}
