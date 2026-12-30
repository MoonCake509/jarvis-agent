package net.jarvis.agent.tools.home

/** Действия умного дома: инструменты говорят намерением, а хаб знает, как его выполнить. */
sealed interface HomeAction {
    data class Light(val room: String?, val all: Boolean, val on: Boolean) : HomeAction
    data class Climate(val room: String?, val temperature: Int) : HomeAction
    data class Cover(val room: String?, val open: Boolean) : HomeAction
    data class Lock(val room: String?, val lock: Boolean) : HomeAction
    data class Garage(val open: Boolean) : HomeAction
    data class Scene(val name: String) : HomeAction
    data class Alarm(val on: Boolean) : HomeAction
    data class Camera(val name: String) : HomeAction
    data class Media(val all: Boolean, val on: Boolean) : HomeAction
    data class Kettle(val on: Boolean) : HomeAction
    data object Consumption : HomeAction
}

interface SmartHomeHub {
    suspend fun perform(action: HomeAction): HomeOutcome

    /** Состав сценария из кэша: UNKNOWN, если хаб не знает состав. */
    fun sceneSafety(name: String): SceneSafety
}

enum class SceneSafety { SAFE, HAS_LOCKS_OR_ALARM, UNKNOWN }

sealed interface HomeOutcome {
    data class Done(val message: String, val entityId: String, val verified: Boolean) : HomeOutcome
    data class NotConfigured(val message: String) : HomeOutcome
    data class NotFound(val message: String) : HomeOutcome
    data class Failed(val message: String, val code: String) : HomeOutcome
}
