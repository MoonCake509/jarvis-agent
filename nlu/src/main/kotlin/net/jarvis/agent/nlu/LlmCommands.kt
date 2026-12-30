package net.jarvis.agent.nlu

/**
 * Справочные вопросы модели (spec-commands §9, §12, §17): «сколько калорий в банане»,
 * «как пишется слово», «рецепт борща». Вопрос уходит в llm.ask как есть, без
 * инструментов: модель отвечает текстом, команд не предлагает.
 *
 * Тексты с экрана, из Telegram и уведомлений в модель не попадают (spec §5):
 * такие фразы не распознаются. «Переведи текст с экрана» — этап 3, а команда
 * «Переведи последнее сообщение» из каталога убрана.
 */
internal object LlmCommands {

    private val foreign = Regex(
        "(?<![а-яa-z])(?:экран[а-я]*|телеграм[а-я]*|тг|уведомлени[а-я]*|последнее\\s+сообщение|" +
            "сообщени[а-я]*|чат[а-я]*)(?![а-яa-z])",
    )

    private val howSpelled = Regex("^как\\s+пишется\\s+слово(?:\\s+(.+))?$")
    private val howPronounced = Regex("^как\\s+произносится(?:\\s+слово)?(?:\\s+(.+))?$")
    private val howToSay = Regex("^как\\s+сказать\\s+(.+)$")
    private val translate = Regex("^переведи\\s+(.+)$")
    private val rate = Regex("^курс\\s+(.+)$")
    private val rates = Regex("^покажи\\s+курс(?:ы)?\\s+валют(?:ы)?$")
    private val whoWon = Regex("^кто\\s+выиграл\\s+(.+)$")
    private val calories = Regex("^сколько\\s+калорий\\s+в\\s+(?!моем\\s)(.+)$")
    private val recipe = Regex("^рецепт\\s+(.+)$")
    private val explainThis = Regex("^объясни\\s+это\\s+предложение(?:\\s*:\\s*(.+))?$")
    private val explain = Regex("^объясни\\s+(.+)$")
    private val words = Regex("^дай\\s+(?:(\\d+)\\s+)?(?:слов|слова|слово)\\s+на\\s+тему(?:\\s+(.+))?$")
    private val checkText = Regex("^проверь\\s+(?:мой\\s+)?текст\\s+на\\s+ошибки(?:\\s*:\\s*(.+))?$")

    fun match(c: Ctx): ParseResult? {
        if (foreign.containsMatchIn(c.text)) return null
        val digits = Numbers.wordsToDigits(c.text)

        howSpelled.find(c.text)?.let { match ->
            if (match.groupValues[1].isBlank()) return c.clarify("Какое слово?", "слово")
            return ask(c)
        }
        howPronounced.find(c.text)?.let { match ->
            if (match.groupValues[1].isBlank()) return c.clarify("Какое слово?", "слово")
            return ask(c)
        }
        if (howToSay.containsMatchIn(c.text)) return ask(c)
        if (translate.containsMatchIn(c.text)) return ask(c)
        if (rates.matches(c.text)) return ask(c)
        if (rate.containsMatchIn(c.text)) return ask(c)
        if (whoWon.containsMatchIn(c.text)) return ask(c)
        if (calories.containsMatchIn(c.text)) return ask(c)
        if (recipe.containsMatchIn(c.text)) return ask(c)
        explainThis.find(c.text)?.let { match ->
            if (match.groupValues[1].isBlank()) {
                return c.clarify("Какое предложение объяснить? Скажи его целиком.", "предложение")
            }
            return ask(c)
        }
        if (explain.containsMatchIn(c.text)) return ask(c)
        words.find(digits)?.let { match ->
            if (match.groupValues[2].isBlank()) return c.clarify("На какую тему?", "тема")
            return ask(c)
        }
        checkText.find(c.text)?.let { match ->
            if (match.groupValues[1].isBlank()) {
                return c.clarify("Какой текст проверить? Скажи его после команды.", "текст")
            }
            return ask(c)
        }
        return null
    }

    /** Вопрос уходит в модель в исходном виде: со знаками и регистром владельца. */
    private fun ask(c: Ctx): ParseResult = c.command("llm.ask", mapOf("question" to Slot.Text(c.raw)))
}
