package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Разбор команд этапа 2: Telegram, SMS, часовой пояс, банкоматы, подключённые
 * устройства, «Забудь это», блокировка экрана и справочные вопросы модели.
 */
class NluStage2Test {

    private val nlu = Nlu { LocalDateTime.of(2026, 12, 30, 9, 0) }

    private fun command(phrase: String): ParsedCommand {
        val result = nlu.parse(phrase)
        assertTrue("ожидалась команда, получено: " + result, result is ParseResult.Command)
        return (result as ParseResult.Command).command
    }

    private fun clarification(phrase: String, missing: String): ParseResult.NeedsClarification {
        val result = nlu.parse(phrase)
        assertTrue("ожидалось уточнение, получено: " + result, result is ParseResult.NeedsClarification)
        val clarification = result as ParseResult.NeedsClarification
        assertTrue("ожидался слот «" + missing + "», получено: " + clarification.missing, clarification.missing.contains(missing))
        return clarification
    }

    private fun notUnderstood(phrase: String) {
        val result = nlu.parse(phrase)
        assertTrue("ожидалось «не понял», получено: " + result, result is ParseResult.NotUnderstood)
    }

    private fun text(c: ParsedCommand, name: String): String = (c.slots[name] as Slot.Text).value
    private fun number(c: ParsedCommand, name: String): Long = (c.slots[name] as Slot.Number).value
    private fun noSlot(c: ParsedCommand, name: String) = assertFalse(c.slots.containsKey(name))

    // --- Telegram: отправка ---

    @Test
    fun sendWithColon() {
        val c = command("Отправь сообщение Елене: буду в 8")

        assertEquals("telegram.send", c.toolId)
        assertEquals("елене", text(c, "chat"))
        assertEquals("буду в 8", text(c, "text"))
    }

    @Test
    fun sendKeepsColonsInsideText() {
        val c = command("Отправь сообщение Елене: буду в 8: ровно")

        assertEquals("елене", text(c, "chat"))
        assertEquals("буду в 8: ровно", text(c, "text"))
    }

    @Test
    fun sendWithoutTextClarifies() {
        clarification("Отправь сообщение Елене", "текст")
    }

    @Test
    fun sendToTelegramMention() {
        val c = command("Отправь в Telegram Елене: буду в 8")

        assertEquals("telegram.send", c.toolId)
        assertEquals("елене", text(c, "chat"))
        assertEquals("буду в 8", text(c, "text"))
    }

    @Test
    fun writeToTelegramMention() {
        val c = command("Напиши Елене в Телеграме: буду в 8")

        assertEquals("telegram.send", c.toolId)
        assertEquals("елене", text(c, "chat"))
        assertEquals("буду в 8", text(c, "text"))
    }

    @Test
    fun sendToChannelIsNotRecognized() {
        notUnderstood("Отправь сообщение в канал")
    }

    @Test
    fun sendFileIsNotRecognized() {
        notUnderstood("Отправь файл в чат")
    }

    @Test
    fun sendVoiceIsNotRecognized() {
        notUnderstood("Отправь голосовое сообщение")
    }

    @Test
    fun whatsappIsNotRecognized() {
        notUnderstood("Отправь сообщение в WhatsApp Елене: привет")
    }

    @Test
    fun whatsappReplyIsNotRecognized() {
        notUnderstood("Ответь на последнее сообщение в WhatsApp")
    }

    // --- Telegram: ответ ---

    @Test
    fun replyWithText() {
        val c = command("Ответь на последнее сообщение в Telegram: буду в 8")

        assertEquals("telegram.reply", c.toolId)
        assertEquals("буду в 8", text(c, "text"))
        noSlot(c, "chat")
    }

    @Test
    fun replyInChat() {
        val c = command("Ответь на последнее сообщение в чате Мама: буду в 8")

        assertEquals("telegram.reply", c.toolId)
        assertEquals("мама", text(c, "chat"))
        assertEquals("буду в 8", text(c, "text"))
    }

    @Test
    fun replyWithoutTextClarifies() {
        clarification("Ответь на последнее сообщение в Telegram", "текст")
    }

    // --- Telegram: чтение ---

    @Test
    fun readLastMessages() {
        val c = command("Прочитай последние сообщения в Telegram")

        assertEquals("telegram.read", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    @Test
    fun readInChat() {
        val c = command("Прочитай последние сообщения в чате Мама")

        assertEquals("telegram.read", c.toolId)
        assertEquals("мама", text(c, "chat"))
    }

    @Test
    fun readWithoutChatName() {
        val c = command("Прочитай последние сообщения в чате")

        assertEquals("telegram.read", c.toolId)
        noSlot(c, "chat")
    }

    @Test
    fun readWithLimit() {
        assertEquals(5L, number(command("Прочитай последние 5 сообщений в Телеграме"), "limit"))
    }

    @Test
    fun readWithLimitInWords() {
        assertEquals(5L, number(command("Прочитай последние пять сообщений в Телеграме"), "limit"))
    }

    @Test
    fun notificationsStayNotifications() {
        assertEquals("notification.read", command("Прочитай последние сообщения").toolId)
    }

    // --- Telegram: «что написала» ---

    @Test
    fun fromSender() {
        val c = command("Что написала мама")

        assertEquals("telegram.from", c.toolId)
        assertEquals("мама", text(c, "sender"))
    }

    @Test
    fun fromWithTelegramMention() {
        assertEquals("мама", text(command("Что написала мама в Телеграме"), "sender"))
    }

    @Test
    fun fromWithoutSenderClarifies() {
        clarification("Что написала", "контакт")
    }

    @Test
    fun fromScreenIsNotTelegram() {
        notUnderstood("Что написано на экране")
    }

    // --- Telegram: пересылка, удаление, прочитано, закреп, поиск, сеанс ---

    @Test
    fun forwardBetweenChats() {
        val c = command("Перешли сообщение из чата Мама в чат Работа")

        assertEquals("telegram.forward", c.toolId)
        assertEquals("мама", text(c, "fromChat"))
        assertEquals("работа", text(c, "toChat"))
    }

    @Test
    fun deleteLastInChat() {
        val c = command("Удали последнее сообщение в чате Мама")

        assertEquals("telegram.delete", c.toolId)
        assertEquals("мама", text(c, "chat"))
    }

    @Test
    fun deleteLastWithoutChatName() {
        val c = command("Удали последнее сообщение в чате")

        assertEquals("telegram.delete", c.toolId)
        noSlot(c, "chat")
    }

    @Test
    fun markRead() {
        val c = command("Отметь сообщение прочитанным")

        assertEquals("telegram.mark_read", c.toolId)
        noSlot(c, "chat")
    }

    @Test
    fun markReadInChat() {
        val c = command("Отметь сообщения прочитанными в чате Мама")

        assertEquals("telegram.mark_read", c.toolId)
        assertEquals("мама", text(c, "chat"))
    }

    @Test
    fun pinChat() {
        val c = command("Закрепи чат")

        assertEquals("telegram.pin", c.toolId)
        noSlot(c, "chat")
    }

    @Test
    fun pinNamedChat() {
        assertEquals("мама", text(command("Закрепи чат Мама"), "chat"))
    }

    @Test
    fun searchInTelegram() {
        val c = command("Найди в Telegram переписку про отпуск")

        assertEquals("telegram.search", c.toolId)
        assertEquals("отпуск", text(c, "query"))
        noSlot(c, "chat")
    }

    @Test
    fun searchInChat() {
        val c = command("Найди в Телеграме переписку про отпуск в чате Мама")

        assertEquals("отпуск", text(c, "query"))
        assertEquals("мама", text(c, "chat"))
    }

    @Test
    fun revokeSession() {
        val c = command("Отзови сеанс Telegram")

        assertEquals("telegram.revoke_session", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    // --- SMS ---

    @Test
    fun smsToContact() {
        val c = command("Отправь SMS маме: буду в 8")

        assertEquals("sms.send", c.toolId)
        assertEquals("маме", text(c, "name"))
        assertEquals("мама", text(c, "nameKey"))
        assertEquals("буду в 8", text(c, "text"))
    }

    @Test
    fun smsWithoutTextClarifies() {
        clarification("Отправь SMS маме", "текст")
    }

    @Test
    fun smsWithoutRecipientClarifies() {
        clarification("Отправь SMS", "контакт")
    }

    // --- Часовой пояс, банкомат, устройства, «Забудь это», блокировка ---

    @Test
    fun timeZoneOfCity() {
        val c = command("Покажи часовой пояс города Лондон")

        assertEquals("time.zone", c.toolId)
        assertEquals("Лондон", text(c, "city"))
    }

    @Test
    fun timeZoneInPrepositionalCase() {
        assertEquals("Лондон", text(command("Покажи часовой пояс в Лондоне"), "city"))
    }

    @Test
    fun timeZoneWithoutCityClarifies() {
        clarification("Покажи часовой пояс города", "город")
    }

    @Test
    fun nearestAtm() {
        val c = command("Где ближайший банкомат")

        assertEquals("places.atm", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    @Test
    fun nearestAtmWithLimit() {
        assertEquals(3L, number(command("Где ближайшие 3 банкомата"), "limit"))
    }

    @Test
    fun connectedDevices() {
        val c = command("Покажи подключённые устройства")

        assertEquals("device.connected", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    @Test
    fun forgetThis() {
        val c = command("Забудь это")

        assertEquals("agent.forget", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    @Test
    fun forgetLastPhrase() {
        assertEquals("agent.forget", command("Забудь последнюю фразу").toolId)
    }

    @Test
    fun lockScreenByPhrase() {
        assertEquals("screen.lock", command("Включи блокировку экрана").toolId)
    }

    @Test
    fun lockScreenStillWorks() {
        assertEquals("screen.lock", command("Заблокируй экран").toolId)
    }

    // --- Справочные вопросы модели ---

    @Test
    fun howSpelledKeepsOriginalPhrase() {
        val c = command("Как пишется слово «бюджет»")

        assertEquals("llm.ask", c.toolId)
        assertEquals("Как пишется слово «бюджет»", text(c, "question"))
        assertEquals(1, c.slots.size)
    }

    @Test
    fun howPronouncedWithoutWordClarifies() {
        clarification("Как произносится слово", "слово")
    }

    @Test
    fun howPronouncedWithWord() {
        assertEquals("llm.ask", command("Как произносится слово бюджет").toolId)
    }

    @Test
    fun howToSay() {
        assertEquals("llm.ask", command("Как сказать «спасибо» по-китайски").toolId)
    }

    @Test
    fun translateMoney() {
        assertEquals("llm.ask", command("Переведи 100 долларов в рубли").toolId)
    }

    @Test
    fun translateScreenTextIsNotRecognized() {
        notUnderstood("Переведи текст с экрана")
    }

    @Test
    fun translateLastMessageIsNotRecognized() {
        notUnderstood("Переведи последнее сообщение")
    }

    @Test
    fun translateTelegramMessageIsNotRecognized() {
        notUnderstood("Переведи сообщение из Телеграма")
    }

    @Test
    fun exchangeRate() {
        assertEquals("llm.ask", command("Курс доллара сегодня").toolId)
    }

    @Test
    fun showExchangeRates() {
        assertEquals("llm.ask", command("Покажи курс валют").toolId)
    }

    @Test
    fun whoWonTheMatch() {
        assertEquals("llm.ask", command("Кто выиграл вчера матч").toolId)
    }

    @Test
    fun caloriesInBanana() {
        assertEquals("llm.ask", command("Сколько калорий в банане").toolId)
    }

    @Test
    fun caloriesInMyBreakfastIsNotRecognized() {
        notUnderstood("Сколько калорий в моём завтраке")
    }

    @Test
    fun recipe() {
        assertEquals("llm.ask", command("Рецепт борща на 4 порции").toolId)
    }

    @Test
    fun explainHowItWorks() {
        assertEquals("llm.ask", command("Объясни, как работает ипотека").toolId)
    }

    @Test
    fun explainThisSentenceClarifies() {
        clarification("Объясни это предложение", "предложение")
    }

    @Test
    fun explainThisSentenceWithText() {
        val c = command("Объясни это предложение: я хочу сказать что ты молодец")

        assertEquals("llm.ask", c.toolId)
        assertTrue(text(c, "question").contains("я хочу сказать"))
    }

    @Test
    fun wordsOnTopic() {
        assertEquals("llm.ask", command("Дай 5 слов на тему путешествия").toolId)
    }

    @Test
    fun wordsWithoutTopicClarifies() {
        clarification("Дай 5 слов на тему", "тема")
    }

    @Test
    fun checkTextWithText() {
        val c = command("Проверь мой текст на ошибки: я хочу сказать что ты молодец")

        assertEquals("llm.ask", c.toolId)
        assertTrue(text(c, "question").contains("молодец"))
    }

    @Test
    fun checkTextWithoutTextClarifies() {
        clarification("Проверь мой текст на ошибки", "текст")
    }

    @Test
    fun localCommandsWinOverModel() {
        assertEquals("weather.current", command("Какая погода сегодня").toolId)
        assertEquals("time.city", command("Сколько сейчас времени в Лондоне").toolId)
        assertEquals("calc.eval", command("Посчитай 15 процентов от 4200").toolId)
        assertEquals("notification.read", command("Кто мне писал сегодня").toolId)
    }
}
