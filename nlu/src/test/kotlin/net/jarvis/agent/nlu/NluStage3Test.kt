package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Разбор команд этапа 3: геозоны, навыки для чужих приложений, файлы, заказы,
 * справочные вопросы и честные отказы там, где механизма нет.
 */
class NluStage3Test {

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
        assertTrue(
            "ожидался слот «" + missing + "», получено: " + clarification.missing,
            clarification.missing.contains(missing),
        )
        return clarification
    }

    private fun notUnderstood(phrase: String) {
        val result = nlu.parse(phrase)
        assertTrue("ожидалось «не понял», получено: " + result, result is ParseResult.NotUnderstood)
    }

    private fun text(c: ParsedCommand, name: String): String = (c.slots[name] as Slot.Text).value
    private fun flag(c: ParsedCommand, name: String): Boolean = (c.slots[name] as Slot.Flag).value
    private fun noSlot(c: ParsedCommand, name: String) = assertFalse(c.slots.containsKey(name))

    // --- геозоны ---

    @Test
    fun geofenceEnterHome() {
        val c = command("Напомни поливать цветы, когда я прихожу домой")

        assertEquals("geofence.create", c.toolId)
        assertEquals("home", text(c, "place"))
        assertEquals("поливать цветы", text(c, "text"))
        assertTrue(flag(c, "on"))
    }

    @Test
    fun geofenceEnterWorkWithText() {
        val c = command("Напомни позвонить маме, когда я приеду на работу")

        assertEquals("geofence.create", c.toolId)
        assertEquals("work", text(c, "place"))
        assertEquals("позвонить маме", text(c, "text"))
        assertTrue(flag(c, "on"))
    }

    @Test
    fun geofenceWithoutTextAsksWhatToRemind() {
        clarification("Поставь напоминание, когда я приеду на работу", "текст")
    }

    @Test
    fun geofenceLeaveHome() {
        val c = command("Напомни выключить свет, когда я ухожу из дома")

        assertEquals("geofence.create", c.toolId)
        assertEquals("home", text(c, "place"))
        assertEquals("выключить свет", text(c, "text"))
        assertFalse(flag(c, "on"))
    }

    @Test
    fun geofenceLeaveWork() {
        val c = command("Напомни забрать вещи, когда я уезжаю с работы")

        assertEquals("geofence.create", c.toolId)
        assertEquals("work", text(c, "place"))
        assertFalse(flag(c, "on"))
    }

    @Test
    fun geofenceUnknownWhenFallsBackToTimeReminder() {
        clarification("Напомни поливать цветы, когда я буду свободен", "время")
    }

    @Test
    fun plainReminderStillWorks() {
        assertEquals("reminder.create", command("Напомни завтра в 10 позвонить маме").toolId)
    }

    @Test
    fun rememberHome() {
        val c = command("Запомни, что это мой дом")

        assertEquals("geofence.remember_place", c.toolId)
        assertEquals("home", text(c, "place"))
    }

    @Test
    fun rememberWork() {
        val c = command("Это моя работа")

        assertEquals("geofence.remember_place", c.toolId)
        assertEquals("work", text(c, "place"))
    }

    @Test
    fun rememberPlaceAsHome() {
        val c = command("Сохрани это место как дом")

        assertEquals("geofence.remember_place", c.toolId)
        assertEquals("home", text(c, "place"))
    }

    @Test
    fun geofenceList() {
        assertEquals("geofence.list", command("Покажи геозоны").toolId)
    }

    @Test
    fun geofenceListMine() {
        assertEquals("geofence.list", command("Какие у меня геозоны").toolId)
    }

    @Test
    fun geofenceDeleteHome() {
        val c = command("Удали геозону дома")

        assertEquals("geofence.delete", c.toolId)
        assertEquals("home", text(c, "place"))
    }

    @Test
    fun geofenceDeleteAll() {
        val c = command("Удали все геозоны")

        assertEquals("geofence.delete", c.toolId)
        assertEquals("all", text(c, "place"))
    }

    @Test
    fun geofenceDeleteWithoutPlaceAsks() {
        clarification("Убери геозону", "место")
    }

    // --- WhatsApp ---

    @Test
    fun whatsappSendWithColon() {
        val c = command("Отправь сообщение в WhatsApp Елене: привет")

        assertEquals("skill.whatsapp_send", c.toolId)
        assertEquals("елене", text(c, "name"))
        assertEquals("елен", text(c, "nameKey"))
        assertEquals("привет", text(c, "text"))
    }

    @Test
    fun whatsappSendWithoutTextAsks() {
        clarification("Отправь сообщение в WhatsApp Елене", "текст")
    }

    @Test
    fun whatsappSendToForm() {
        val c = command("Отправь в WhatsApp маме: буду в 8")

        assertEquals("skill.whatsapp_send", c.toolId)
        assertEquals("маме", text(c, "name"))
        assertEquals("мама", text(c, "nameKey"))
        assertEquals("буду в 8", text(c, "text"))
    }

    @Test
    fun whatsappSendToTwoWords() {
        val c = command("Напиши маме Вале в WhatsApp: привет")

        assertEquals("skill.whatsapp_send", c.toolId)
        assertEquals("маме вале", text(c, "name"))
        assertEquals("мама вал", text(c, "nameKey"))
        assertEquals("привет", text(c, "text"))
    }

    @Test
    fun whatsappWriteToForm() {
        val c = command("Напиши Елене в WhatsApp: привет")

        assertEquals("skill.whatsapp_send", c.toolId)
        assertEquals("елене", text(c, "name"))
        assertEquals("елен", text(c, "nameKey"))
        assertEquals("привет", text(c, "text"))
    }

    @Test
    fun whatsappSendWithoutContactAsks() {
        clarification("Отправь сообщение в WhatsApp", "контакт")
    }

    @Test
    fun whatsappReplyWithText() {
        val c = command("Ответь на последнее сообщение в WhatsApp: буду в 8")

        assertEquals("skill.whatsapp_reply", c.toolId)
        assertEquals("буду в 8", text(c, "text"))
        noSlot(c, "name")
        noSlot(c, "nameKey")
    }

    @Test
    fun whatsappReplyInChat() {
        val c = command("Ответь на последнее сообщение в WhatsApp в чате Мама: буду в 8")

        assertEquals("skill.whatsapp_reply", c.toolId)
        assertEquals("мама", text(c, "name"))
        assertEquals("мама", text(c, "nameKey"))
        assertEquals("буду в 8", text(c, "text"))
    }

    @Test
    fun whatsappReplyWithoutTextAsks() {
        clarification("Ответь на последнее сообщение в WhatsApp", "текст")
    }

    @Test
    fun voiceMessageWithContact() {
        val c = command("Отправь голосовое сообщение Елене")

        assertEquals("skill.voice_message", c.toolId)
        assertEquals("елене", text(c, "name"))
        assertEquals("елен", text(c, "nameKey"))
    }

    @Test
    fun voiceMessageInWhatsApp() {
        val c = command("Отправь голосовое сообщение в WhatsApp маме")

        assertEquals("skill.voice_message", c.toolId)
        assertEquals("маме", text(c, "name"))
        assertEquals("мама", text(c, "nameKey"))
    }

    @Test
    fun voiceMessageWithoutContactAsks() {
        clarification("Отправь голосовое сообщение", "контакт")
    }

    @Test
    fun videoCallInWhatsApp() {
        val c = command("Позвони Елене по видеосвязи в WhatsApp")

        assertEquals("skill.video_call", c.toolId)
        assertEquals("елене", text(c, "name"))
        assertEquals("елен", text(c, "nameKey"))
    }

    @Test
    fun videoCallShortForm() {
        val c = command("Видеозвонок Елене в WhatsApp")

        assertEquals("skill.video_call", c.toolId)
        assertEquals("елене", text(c, "name"))
        assertEquals("елен", text(c, "nameKey"))
    }

    @Test
    fun videoCallWithoutContactAsks() {
        clarification("Позвони по видеосвязи в WhatsApp", "контакт")
    }

    @Test
    fun plainVideoCallStaysOnDialer() {
        assertEquals("call.dial", command("Позвони Елене по видеосвязи").toolId)
    }

    // --- Telegram этапа 3 ---

    @Test
    fun sendFileToChatWithoutDetails() {
        val c = command("Отправь файл в чат")

        assertEquals("telegram.send_file", c.toolId)
        noSlot(c, "chat")
        noSlot(c, "name")
    }

    @Test
    fun sendFileToNamedChat() {
        val c = command("Отправь файл в чат Мама")

        assertEquals("telegram.send_file", c.toolId)
        assertEquals("мама", text(c, "chat"))
        noSlot(c, "name")
    }

    @Test
    fun sendNamedFileToChat() {
        val c = command("Отправь файл отчёт в чат Мама")

        assertEquals("telegram.send_file", c.toolId)
        assertEquals("отчет", text(c, "name"))
        assertEquals("мама", text(c, "chat"))
    }

    @Test
    fun sendFileToTelegram() {
        val c = command("Отправь файл в Telegram")

        assertEquals("telegram.send_file", c.toolId)
        noSlot(c, "chat")
    }

    @Test
    fun sendNamedDocumentToTelegram() {
        // Этап 4 забрал «отправь документ в Telegram»; конкретный файл по-прежнему отправляет файловый инструмент.
        val c = command("Отправь документ договор в Telegram")

        assertEquals("telegram.send_file", c.toolId)
        assertEquals("договор", text(c, "name"))
    }

    @Test
    fun sendToChannelWithoutDetails() {
        val c = command("Отправь сообщение в канал")

        assertEquals("telegram.send_channel", c.toolId)
        noSlot(c, "channel")
        noSlot(c, "text")
    }

    @Test
    fun sendToNamedChannel() {
        val c = command("Отправь сообщение в канал Новости: привет")

        assertEquals("telegram.send_channel", c.toolId)
        assertEquals("новости", text(c, "channel"))
        assertEquals("привет", text(c, "text"))
    }

    // --- экран ---

    @Test
    fun screenFindButton() {
        val c = command("Найди на экране кнопку «Оплатить»")

        assertEquals("screen.find", c.toolId)
        assertEquals("оплатить", text(c, "text"))
    }

    @Test
    fun screenFindPlainWord() {
        val c = command("Найди на экране оплатить")

        assertEquals("screen.find", c.toolId)
        assertEquals("оплатить", text(c, "text"))
    }

    @Test
    fun screenFindWithTail() {
        val c = command("Найди кнопку оплатить на экране")

        assertEquals("screen.find", c.toolId)
        assertEquals("оплатить", text(c, "text"))
    }

    @Test
    fun screenFindWithoutTargetAsks() {
        clarification("Найди на экране", "текст")
    }

    @Test
    fun screenTranslate() {
        val c = command("Переведи текст с экрана")

        assertEquals("screen.translate", c.toolId)
        noSlot(c, "language")
    }

    @Test
    fun screenTranslateToLanguage() {
        val c = command("Переведи текст с экрана на английский")

        assertEquals("screen.translate", c.toolId)
        assertEquals("английский", text(c, "language"))
    }

    @Test
    fun translateLastMessageStaysUnknown() {
        notUnderstood("Переведи последнее сообщение")
    }

    @Test
    fun screenSendScreenshot() {
        val c = command("Сделай фото экрана и отправь маме")

        assertEquals("screen.send_screenshot", c.toolId)
        assertEquals("маме", text(c, "contact"))
    }

    @Test
    fun screenSendScreenshotWithoutContact() {
        val c = command("Сделай фото экрана и отправь")

        assertEquals("screen.send_screenshot", c.toolId)
        noSlot(c, "contact")
    }

    @Test
    fun plainScreenshotStillWorks() {
        assertEquals("screen.screenshot", command("Сделай скриншот").toolId)
    }

    @Test
    fun orderStatus() {
        assertEquals("order.status", command("Покажи статус заказа").toolId)
    }

    @Test
    fun orderTracking() {
        assertEquals("order.status", command("Отследи доставку").toolId)
    }

    @Test
    fun batteryUsageByApps() {
        assertEquals("skill.battery_usage", command("Покажи, какие приложения тратят батарею").toolId)
    }

    @Test
    fun batteryUsageShort() {
        assertEquals("skill.battery_usage", command("Какие приложения тратят заряд").toolId)
    }

    @Test
    fun batteryStatusStillWorks() {
        assertEquals("battery.status", command("Сколько заряда осталось").toolId)
    }

    // --- настройки через навык ---

    @Test
    fun sleepModeOn() {
        val c = command("Включи режим сна")

        assertEquals("skill.settings_mode", c.toolId)
        assertEquals("sleep", text(c, "mode"))
        assertTrue(flag(c, "on"))
    }

    @Test
    fun sleepModeOff() {
        val c = command("Выключи режим сна")

        assertEquals("skill.settings_mode", c.toolId)
        assertFalse(flag(c, "on"))
    }

    @Test
    fun workModeOn() {
        val c = command("Включи режим «Работа»")

        assertEquals("skill.settings_mode", c.toolId)
        assertEquals("work", text(c, "mode"))
        assertTrue(flag(c, "on"))
    }

    @Test
    fun readingModeOn() {
        val c = command("Включи режим чтения")

        assertEquals("skill.settings_mode", c.toolId)
        assertEquals("reading", text(c, "mode"))
    }

    @Test
    fun fontBigger() {
        val c = command("Увеличь шрифт")

        assertEquals("skill.settings_mode", c.toolId)
        assertEquals("font", text(c, "mode"))
        assertTrue(flag(c, "on"))
    }

    @Test
    fun fontSmaller() {
        val c = command("Уменьши размер шрифта")

        assertEquals("skill.settings_mode", c.toolId)
        assertEquals("font", text(c, "mode"))
        assertFalse(flag(c, "on"))
    }

    @Test
    fun modeEitherWayAsksDirection() {
        clarification("Включи или выключи режим сна", "направление")
    }

    @Test
    fun unknownModeEitherWayStaysUnknown() {
        notUnderstood("Включи или выключи режим турбо")
    }

    @Test
    fun systemUpdate() {
        assertEquals("skill.system_update", command("Обнови систему").toolId)
    }

    @Test
    fun dndStillWorks() {
        assertEquals("dnd.set", command("Включи режим не беспокоить").toolId)
    }

    // --- магазин приложений ---

    @Test
    fun storeInstall() {
        val c = command("Установи приложение Ватсап")

        assertEquals("skill.store", c.toolId)
        assertEquals("install", text(c, "action"))
        assertEquals("ватсап", text(c, "app"))
    }

    @Test
    fun storeInstallWithoutNameAsks() {
        clarification("Установи приложение", "приложение")
    }

    @Test
    fun storeUpdate() {
        val c = command("Обнови приложение Ватсап")

        assertEquals("skill.store", c.toolId)
        assertEquals("update", text(c, "action"))
    }

    @Test
    fun storeUninstall() {
        val c = command("Удали приложение Ватсап")

        assertEquals("skill.store", c.toolId)
        assertEquals("uninstall", text(c, "action"))
    }

    @Test
    fun storeClearCache() {
        val c = command("Очисти кэш приложения Ватсап")

        assertEquals("skill.store", c.toolId)
        assertEquals("clear_cache", text(c, "action"))
        assertEquals("ватсап", text(c, "app"))
    }

    @Test
    fun storeSearchWithoutNameAsks() {
        clarification("Найди приложение в магазине", "приложение")
    }

    @Test
    fun storeSearchWithName() {
        val c = command("Найди в магазине приложение Ватсап")

        assertEquals("skill.store", c.toolId)
        assertEquals("search", text(c, "action"))
        assertEquals("ватсап", text(c, "app"))
    }

    @Test
    fun volumeStillWorks() {
        assertEquals("volume.set", command("Установи громкость звонка на 50 процентов").toolId)
    }

    // --- заказы ---

    @Test
    fun orderTaxiHome() {
        val c = command("Закажи такси до дома")

        assertEquals("skill.order", c.toolId)
        assertEquals("taxi", text(c, "kind"))
        assertEquals("домой", text(c, "target"))
    }

    @Test
    fun orderTaxiWithoutTarget() {
        val c = command("Закажи такси")

        assertEquals("skill.order", c.toolId)
        assertEquals("taxi", text(c, "kind"))
        noSlot(c, "target")
    }

    @Test
    fun orderDelivery() {
        val c = command("Закажи доставку продуктов")

        assertEquals("skill.order", c.toolId)
        assertEquals("delivery", text(c, "kind"))
    }

    @Test
    fun orderPizza() {
        val c = command("Закажи пиццу")

        assertEquals("skill.order", c.toolId)
        assertEquals("pizza", text(c, "kind"))
    }

    @Test
    fun orderTable() {
        val c = command("Забронируй столик на двоих на 19:00")

        assertEquals("skill.order", c.toolId)
        assertEquals("table", text(c, "kind"))
    }

    @Test
    fun orderCinema() {
        val c = command("Купи билеты в кино")

        assertEquals("skill.order", c.toolId)
        assertEquals("cinema", text(c, "kind"))
    }

    @Test
    fun orderCart() {
        val c = command("Добавь в корзину")

        assertEquals("skill.order", c.toolId)
        assertEquals("cart", text(c, "kind"))
    }

    @Test
    fun orderCheckout() {
        val c = command("Оформи заказ")

        assertEquals("skill.order", c.toolId)
        assertEquals("checkout", text(c, "kind"))
    }

    @Test
    fun orderCancel() {
        val c = command("Отмени заказ")

        assertEquals("skill.order", c.toolId)
        assertEquals("cancel", text(c, "kind"))
    }

    // --- файлы ---

    @Test
    fun filesRecent() {
        assertEquals("files.recent", command("Покажи последние файлы").toolId)
    }

    @Test
    fun filesFind() {
        val c = command("Найди файл отчёт")

        assertEquals("files.find", c.toolId)
        assertEquals("отчет", text(c, "name"))
    }

    @Test
    fun filesFindWithoutNameAsks() {
        clarification("Найди файл по имени", "имя")
    }

    @Test
    fun filesPhotosSize() {
        assertEquals("files.photos_size", command("Сколько места занимают фото").toolId)
    }

    @Test
    fun filesClearDownloads() {
        assertEquals("files.clear_downloads", command("Очисти загрузки").toolId)
    }

    @Test
    fun filesCompressAndSend() {
        val c = command("Сожми фото и отправь")

        assertEquals("files.compress_photo", c.toolId)
        noSlot(c, "name")
    }

    @Test
    fun filesCompressNamed() {
        val c = command("Сожми фото море")

        assertEquals("files.compress_photo", c.toolId)
        assertEquals("море", text(c, "name"))
    }

    // --- прочее ---

    @Test
    fun parkingWhere() {
        assertEquals("parking.where", command("Где я припарковался").toolId)
    }

    @Test
    fun unknownCallers() {
        assertEquals("call.unknown_callers", command("Кто звонил с неизвестного номера").toolId)
    }

    @Test
    fun memoryAboutOwner() {
        assertEquals("agent.memory", command("Покажи, что ты обо мне знаешь").toolId)
    }

    // --- справочные вопросы модели ---

    @Test
    fun lastBusGoesToModel() {
        assertEquals("llm.ask", command("Во сколько последний автобус").toolId)
    }

    @Test
    fun newsGoesToModel() {
        val c = command("Что нового в новостях")

        assertEquals("llm.ask", c.toolId)
        assertEquals("Что нового в новостях", text(c, "question"))
    }

    @Test
    fun internetSearchGoesToModel() {
        assertEquals("llm.ask", command("Найди в интернете и покажи источники").toolId)
    }

    @Test
    fun cheaperGoesToModel() {
        assertEquals("llm.ask", command("Найди, где дешевле купить молоко").toolId)
    }

    @Test
    fun comparePricesGoesToModel() {
        assertEquals("llm.ask", command("Сравни цены на молоко").toolId)
    }
}
