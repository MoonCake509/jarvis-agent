package net.jarvis.agent.widget

/** Видимые состояния виджета «Джарвис — микрофон» (блок 15). */
enum class MicWidgetState {
    /** Обычное: тёмная плитка, иконка микрофона. */
    IDLE,

    /** Нажато/слушаю: акцентная синяя плитка, белая иконка-волна. */
    LISTENING,

    /** Ошибка/нет разрешения: короткая красная вспышка перед тостом. */
    ERROR,
}

/**
 * Состояние виджета вместе с дедлайном возврата в IDLE по SystemClock.elapsedRealtime().
 * У IDLE дедлайна нет (NO_DEADLINE).
 */
data class MicWidgetSnapshot(
    val state: MicWidgetState,
    val deadlineMillis: Long,
) {
    companion object {
        const val NO_DEADLINE: Long = 0L
        val IDLE: MicWidgetSnapshot = MicWidgetSnapshot(MicWidgetState.IDLE, NO_DEADLINE)
    }
}

/**
 * Чистая логика состояний виджета: без Android-классов, времени и ресурсов.
 * Время приходит параметром, поэтому все переходы проверяются JVM-тестами.
 */
object MicWidgetLogic {
    /** Страховочный таймаут «нажато»: больше 20-секундного таймаута захвата, чтобы не гасить цвет раньше времени. */
    const val LISTENING_TIMEOUT_MILLIS: Long = 25_000L

    /** Сколько держится красная вспышка ошибки перед возвратом в обычный цвет. */
    const val ERROR_FLASH_MILLIS: Long = 1_500L

    /** onUpdate/onEnabled/перезагрузка/обновление приложения — всегда обычное состояние. */
    fun onUpdate(): MicWidgetSnapshot = MicWidgetSnapshot.IDLE

    /**
     * Тап по виджету: сразу «нажато/слушаю» и дедлайн страховки.
     * Повторный тап во время прослушивания остаётся LISTENING и только продлевает дедлайн.
     */
    fun onTap(nowMillis: Long): MicWidgetSnapshot =
        MicWidgetSnapshot(MicWidgetState.LISTENING, nowMillis + LISTENING_TIMEOUT_MILLIS)

    /** Захват невозможен (нет разрешения, микрофон запрещён ОС, нет распознавания) — короткая красная вспышка. */
    fun onCaptureBlocked(nowMillis: Long): MicWidgetSnapshot =
        MicWidgetSnapshot(MicWidgetState.ERROR, nowMillis + ERROR_FLASH_MILLIS)

    /** Захват завершён (ответ, таймаут 20 с, activity закрылась) — обычное состояние. */
    fun onCaptureFinished(): MicWidgetSnapshot = MicWidgetSnapshot.IDLE

    /** Страховочный таймаут: дедлайн прошёл — обычное состояние, иначе состояние не меняется. */
    fun onSafetyTimeout(current: MicWidgetSnapshot, nowMillis: Long): MicWidgetSnapshot =
        if (current.state != MicWidgetState.IDLE && nowMillis >= current.deadlineMillis) {
            MicWidgetSnapshot.IDLE
        } else {
            current
        }
}
