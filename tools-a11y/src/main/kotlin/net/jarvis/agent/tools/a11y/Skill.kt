package net.jarvis.agent.tools.a11y

/**
 * Навык для чужого приложения (spec §7, §8): описание, шаги с проверкой
 * результата, запасной выход, тайм-аут и повторы. Навык — это состояние-машина
 * «осмотр → действие → проверка → (повтор или отказ)», а не клик по координатам.
 */

/** Шаг навыка. */
sealed class Step {

    /** Ждать появления текста или идентификатора на экране. */
    data class WaitFor(
        val text: String = "",
        val id: String = "",
        val timeoutMillis: Long = DEFAULT_STEP_TIMEOUT_MILLIS,
    ) : Step()

    data class ClickById(val id: String) : Step()

    data class ClickByText(val text: String) : Step()

    /**
     * Открыть чат в результатах поиска WhatsApp по точному названию.
     * key — ключ поиска (каноническая форма имени), name — имя, как его
     * назвал владелец (для отказа и вопроса), chosen — название варианта,
     * выбранного владельцем в вопросе-выборе (пусто — единственное точное).
     */
    data class OpenChat(val key: String, val name: String = key, val chosen: String = "") : Step()

    /** Долгое нажатие: кнопка микрофона, удержание записи. */
    data class LongClick(val id: String = "", val text: String = "") : Step()

    /** Вставить текст в поле: по идентификатору, по тексту или в первое поле ввода. */
    data class SetText(val value: String, val id: String = "", val text: String = "") : Step()

    /** Переключить в нужное состояние: если уже так — не нажимать. */
    data class ToggleTo(val onText: String, val offText: String, val on: Boolean) : Step()

    data class Swipe(val id: String = "") : Step()

    object Back : Step()

    /** Проверка результата: текст должен быть на экране. */
    data class AssertText(val text: String) : Step()

    /** Проверка результата: текста на экране быть не должно. */
    data class AssertNotText(val text: String) : Step()

    data class OpenApp(val packageName: String) : Step()

    data class Delay(val millis: Long) : Step()

    /** Как шаг называется в ошибке «не удалось: <шаг>». */
    fun title(): String = when (this) {
        is WaitFor -> "дождаться «" + (if (text.isNotEmpty()) text else id) + "»"
        is ClickById -> "нажать на элемент " + id
        is ClickByText -> "нажать «" + text + "»"
        is OpenChat -> "открыть чат «" + (if (chosen.isNotEmpty()) chosen else name) + "»"
        is LongClick -> "удержать «" + (if (text.isNotEmpty()) text else id) + "»"
        is SetText -> "вставить текст"
        is ToggleTo -> "переключить в состояние «" + (if (on) onText else offText) + "»"
        is Swipe -> "прокрутить экран"
        is Back -> "вернуться назад"
        is AssertText -> "проверить, что на экране есть «" + text + "»"
        is AssertNotText -> "проверить, что на экране нет «" + text + "»"
        is OpenApp -> "открыть приложение " + packageName
        is Delay -> "подождать"
    }

    companion object {
        const val DEFAULT_STEP_TIMEOUT_MILLIS = 5_000L
    }
}

data class Skill(
    val id: String,
    val title: String,
    val description: String,
    /** Белый список пакетов: навык не действует в других приложениях. */
    val packages: Set<String>,
    val steps: List<Step>,
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    val attempts: Int = 2,
    /** Запасной выход: что сделать владельцу, если навык не прошёл. */
    val fallback: String = "",
    val success: String = "",
) {
    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 30_000L
    }
}
