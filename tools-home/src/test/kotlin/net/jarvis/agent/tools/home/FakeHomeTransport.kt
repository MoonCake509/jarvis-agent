package net.jarvis.agent.tools.home

import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue

/** Сущность фейкового хаба: состояние и атрибуты, как в /api/states. */
class FakeHaEntity(
    val entityId: String,
    var state: String,
    val attributes: MutableMap<String, JsonValue> = linkedMapOf(),
)

/**
 * Транспорт-двойник Home Assistant: отдаёт /api/states, применяет сервисы
 * к своему состоянию и запоминает запросы. Позволяет подменить ответ
 * транспорта, чтобы проверить 401, таймаут и сеть.
 */
class FakeHomeTransport : HomeTransport {

    val entities = LinkedHashMap<String, FakeHaEntity>()
    val posted = mutableListOf<Pair<String, String>>()
    var getOverride: HomeTransportResult? = null
    var postOverride: HomeTransportResult? = null
    var applyServices: Boolean = true
    var getCalls: Int = 0
        private set

    fun add(
        entityId: String,
        state: String = "off",
        friendlyName: String? = null,
        attributes: Map<String, Any?> = emptyMap(),
    ): FakeHomeTransport {
        val attrs = linkedMapOf<String, JsonValue>()
        if (friendlyName != null) attrs["friendly_name"] = Json.str(friendlyName)
        for ((key, value) in attributes) attrs[key] = toJson(value)
        entities[entityId] = FakeHaEntity(entityId, state, attrs)
        return this
    }

    fun remove(entityId: String): FakeHomeTransport {
        entities.remove(entityId)
        return this
    }

    fun stateOf(entityId: String): String = entities[entityId]?.state ?: ""

    fun lastPostPath(): String = posted.last().first

    fun lastPostBody(): String = posted.last().second

    fun paths(): List<String> = posted.map { it.first }

    override suspend fun get(path: String): HomeTransportResult {
        getCalls++
        getOverride?.let { return it }
        if (path != "/api/states") return HomeTransportResult.Reply(404, "{}")
        val list = entities.values.map { entity ->
            Json.obj(
                "entity_id" to Json.str(entity.entityId),
                "state" to Json.str(entity.state),
                "attributes" to JsonValue.Obj(entity.attributes.toMap()),
            )
        }
        return HomeTransportResult.Reply(200, Json.write(Json.arr(list)))
    }

    override suspend fun post(path: String, body: String): HomeTransportResult {
        posted += path to body
        postOverride?.let { return it }
        if (applyServices && path.startsWith("/api/services/")) apply(path.removePrefix("/api/services/"), body)
        return HomeTransportResult.Reply(200, "[]")
    }

    private fun apply(servicePath: String, body: String) {
        val parsed = Json.parseOrNull(body) ?: return
        val id = parsed.getString("entity_id") ?: return
        val entity = entities[id] ?: return
        val domain = servicePath.substringBefore('/')
        val service = servicePath.substringAfter('/', "")
        when (domain) {
            "light" -> entity.state = if (service == "turn_on") "on" else "off"
            "climate" -> if (service == "set_temperature") {
                val temperature = parsed.get("temperature")?.asNum() ?: return
                entity.attributes["temperature"] = JsonValue.Num(temperature)
            }
            "cover" -> entity.state = if (service == "open_cover") "open" else "closed"
            "lock" -> entity.state = if (service == "lock") "locked" else "unlocked"
            "scene" -> Unit
            "alarm_control_panel" -> entity.state = if (service == "alarm_arm_away") "armed_away" else "disarmed"
            "media_player" -> entity.state = when (service) {
                "turn_on", "media_play" -> "playing"
                "media_pause" -> "paused"
                else -> "off"
            }
            "switch" -> entity.state = if (service == "turn_on") "on" else "off"
        }
    }

    private fun toJson(value: Any?): JsonValue = when (value) {
        null -> JsonValue.Null
        is JsonValue -> value
        is String -> Json.str(value)
        is Number -> Json.num(value.toDouble())
        is Boolean -> Json.bool(value)
        is List<*> -> Json.arr(value.map { toJson(it) })
        is Map<*, *> -> JsonValue.Obj(value.entries.associate { it.key.toString() to toJson(it.value) })
        else -> Json.str(value.toString())
    }
}

/** Хаб с заранее заданным исходом: для проверки уровней, inverse и маппинга. */
class StubHomeHub(
    private val outcome: HomeOutcome = HomeOutcome.Done("Готово.", "entity.one", true),
    private val safety: SceneSafety = SceneSafety.UNKNOWN,
) : SmartHomeHub {

    val actions = mutableListOf<HomeAction>()
    val safetyQueries = mutableListOf<String>()

    override suspend fun perform(action: HomeAction): HomeOutcome {
        actions += action
        return outcome
    }

    override fun sceneSafety(name: String): SceneSafety {
        safetyQueries += name
        return safety
    }
}

fun configuredHub(transport: FakeHomeTransport): HomeAssistantHub =
    HomeAssistantHub(transport, InMemoryHomeSettings("http://home.local:8123", "test-token"))
