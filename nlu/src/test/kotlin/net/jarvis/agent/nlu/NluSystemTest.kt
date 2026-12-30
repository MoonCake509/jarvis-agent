package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Разбор системных команд блока 2, команд доступности и калькулятора.
 * «Сейчас» зафиксировано: среда, 30 декабря 2026 года, 9:00.
 */
class NluSystemTest {

    private val now = LocalDateTime.of(2026, 12, 30, 9, 0)
    private val nlu = Nlu { now }

    private fun command(phrase: String): ParsedCommand {
        val result = nlu.parse(phrase)
        assertTrue("ожидалась команда, получено: " + result, result is ParseResult.Command)
        return (result as ParseResult.Command).command
    }

    private fun number(c: ParsedCommand, name: String): Long = (c.slots[name] as Slot.Number).value
    private fun text(c: ParsedCommand, name: String): String = (c.slots[name] as Slot.Text).value
    private fun flag(c: ParsedCommand, name: String): Boolean = (c.slots[name] as Slot.Flag).value

    private fun millis(moment: LocalDateTime): Long =
        moment.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun asksAgain(phrase: String): Boolean = nlu.parse(phrase) is ParseResult.NeedsClarification

    // --- переключатели и «не беспокоить» ---

    @Test
    fun togglesMapToSystemTools() {
        assertEquals("bluetooth.set", command("Включи Bluetooth").toolId)
        assertTrue(flag(command("Включи Bluetooth"), "on"))
        assertFalse(flag(command("Выключи блютуз"), "on"))
        assertEquals("airplane.set", command("Включи режим полёта").toolId)
        assertEquals("hotspot.set", command("Включи точку доступа").toolId)
        assertEquals("nfc.set", command("Выключи NFC").toolId)
        assertEquals("location.set", command("Включи геолокацию").toolId)
        assertEquals("battery_saver.set", command("Отключи энергосбережение").toolId)
        assertEquals("dark_theme.set", command("Включи тёмную тему").toolId)
    }

    @Test
    fun blockOneTogglesAreNotStolen() {
        assertEquals("wifi.set", command("Включи Wi-Fi").toolId)
        assertEquals("flashlight.set", command("Включи фонарик").toolId)
        assertEquals("rotation.set", command("Включи автоповорот").toolId)
    }

    @Test
    fun dndWithoutDuration() {
        val c = command("Включи режим не беспокоить")

        assertEquals("dnd.set", c.toolId)
        assertTrue(flag(c, "on"))
        assertFalse(c.slots.containsKey("minutes"))
    }

    @Test
    fun dndWithDuration() {
        assertEquals(60L, number(command("Включи не беспокоить на час"), "minutes"))
        assertEquals(30L, number(command("Включи режим не беспокоить на 30 минут"), "minutes"))
        assertEquals(120L, number(command("включи не беспокоить на 2 часа"), "minutes"))
    }

    @Test
    fun dndOffHasNoDuration() {
        val c = command("Отключи режим не беспокоить")

        assertEquals("dnd.set", c.toolId)
        assertFalse(flag(c, "on"))
        assertFalse(c.slots.containsKey("minutes"))
    }

    @Test
    fun dndWithUnknownDurationAsksAgain() {
        assertTrue(asksAgain("Включи не беспокоить на потом"))
    }

    // --- устройство и настройки ---

    @Test
    fun deviceInfoCommands() {
        assertEquals("memory.status", command("Сколько свободной памяти").toolId)
        assertEquals("memory.status", command("Покажи свободную память").toolId)
        assertEquals("device.version", command("Какая версия Android").toolId)
        assertEquals("permissions.show", command("Покажи, какие разрешения у приложения").toolId)
        assertEquals("permissions.show", command("Какие разрешения у приложения").toolId)
    }

    @Test
    fun settingsScreens() {
        assertTrue(command("Открой настройки").slots.isEmpty())
        assertEquals("display", text(command("Открой настройки экрана"), "screen"))
        assertEquals("wifi", text(command("Открой настройки Wi-Fi"), "screen"))
        assertEquals("bluetooth", text(command("Открой настройки Bluetooth"), "screen"))
        assertEquals("sound", text(command("Открой настройки звука"), "screen"))
        assertEquals("apps", text(command("Открой настройки приложений"), "screen"))
        assertEquals("notifications", text(command("Открой настройки уведомлений"), "screen"))
        assertEquals("listener", text(command("Открой настройки доступа к уведомлениям"), "screen"))
        assertEquals("battery", text(command("Открой настройки батареи"), "screen"))
        assertEquals("location", text(command("Открой настройки геолокации"), "screen"))
    }

    @Test
    fun unknownSettingsScreenIsPassedToTool() {
        val c = command("Открой настройки клавиатуры")

        assertEquals("settings.open", c.toolId)
        assertEquals("клавиатуры", text(c, "screen"))
    }

    @Test
    fun headphonesOpenBluetoothSettings() {
        val c = command("Подключи наушники")

        assertEquals("settings.open", c.toolId)
        assertEquals("bluetooth", text(c, "screen"))
        assertEquals("headphones", text(c, "purpose"))
    }

    // --- приложения ---

    @Test
    fun openApps() {
        assertEquals("camera", text(command("Открой камеру"), "target"))
        assertEquals("calculator", text(command("Открой калькулятор"), "target"))
        assertEquals("телеграм", text(command("Открой приложение Телеграм"), "target"))
        assertEquals("телеграм", text(command("Запусти Телеграм"), "target"))
    }

    @Test
    fun openAppDoesNotStealBlockOnePhrases() {
        assertEquals("alarm.list", command("Открой будильники").toolId)
        assertEquals("journal.show", command("Открой журнал").toolId)
        assertEquals("list.show", command("Открой список покупок").toolId)
        assertEquals("timer.create", command("Запусти таймер на 15 минут").toolId)
    }

    // --- контакты и уведомления ---

    @Test
    fun contactShowReadsNameAndKey() {
        val c = command("Покажи контакты с именем Елена")

        assertEquals("contact.show", c.toolId)
        assertEquals("елена", text(c, "name"))
        assertEquals("елен", text(c, "nameKey"))
    }

    @Test
    fun contactAddSplitsNameAndNumber() {
        val byWord = command("Добавь контакт Елена, номер 89161234567")
        assertEquals("contact.add", byWord.toolId)
        assertEquals("елена", text(byWord, "name"))
        assertEquals("89161234567", text(byWord, "number"))

        val byDigits = command("Добавь контакт Ольга 89161234567")
        assertEquals("ольга", text(byDigits, "name"))
        assertEquals("89161234567", text(byDigits, "number"))
    }

    @Test
    fun contactAddWithoutNumberAsksAgain() {
        assertTrue(asksAgain("Добавь контакт Елена"))
    }

    @Test
    fun contactDeleteReadsName() {
        val c = command("Удали контакт Елена")

        assertEquals("contact.delete", c.toolId)
        assertEquals("елен", text(c, "nameKey"))
    }

    @Test
    fun notificationsRead() {
        val plain = command("Прочитай последние сообщения")
        assertEquals("notification.read", plain.toolId)
        assertTrue(plain.slots.isEmpty())

        assertTrue(flag(command("Прочитай сообщения за сегодня"), "today"))
        assertEquals(5L, number(command("Прочитай последние 5 сообщений"), "limit"))
    }

    @Test
    fun whoWroteToday() {
        val c = command("Кто мне писал сегодня")

        assertEquals("notification.read", c.toolId)
        assertTrue(flag(c, "senders"))
        assertTrue(flag(c, "today"))
    }

    // --- медиа, камера, навигация ---

    @Test
    fun mediaCommands() {
        assertEquals("media.play", command("Включи музыку").toolId)
        assertEquals("media.pause", command("Пауза").toolId)
        assertEquals("media.pause", command("Останови музыку").toolId)
        assertEquals("media.next", command("Следующий трек").toolId)
        assertEquals("media.previous", command("Предыдущий трек").toolId)
        assertEquals("media.now_playing", command("Что сейчас играет").toolId)
    }

    @Test
    fun cameraAndPhotos() {
        assertEquals("camera.photo", command("Сделай фото").toolId)
        assertTrue(flag(command("Сделай селфи"), "selfie"))
        assertEquals("photos.last", command("Покажи последние фото").toolId)
        assertEquals(5L, number(command("Покажи последние 5 фото"), "limit"))
    }

    @Test
    fun plainScreenshotStaysBlockOne() {
        assertEquals("screen.screenshot", command("Сделай скриншот того, что на экране").toolId)
    }

    @Test
    fun locationAndRoute() {
        assertEquals("location.where", command("Где я").toolId)
        assertEquals("location.where", command("Где я сейчас").toolId)
        assertEquals("nav.route_home", command("Построй маршрут домой").toolId)
    }

    // --- погода и время в городе ---

    @Test
    fun weatherReadsDayCityAndRain() {
        val today = command("Какая погода")
        assertEquals("weather.current", today.toolId)
        assertEquals(0L, number(today, "dayOffset"))

        assertEquals(1L, number(command("Какая погода завтра"), "dayOffset"))
        assertEquals(2L, number(command("Какая погода послезавтра"), "dayOffset"))

        val rain = command("Будет ли дождь завтра")
        assertTrue(flag(rain, "rain"))
        assertEquals(1L, number(rain, "dayOffset"))

        assertEquals("Москва", text(command("Какая погода в Москве"), "city"))
    }

    @Test
    fun worldClockReadsCity() {
        assertEquals("Лондон", text(command("Сколько сейчас времени в Лондоне"), "city"))
        assertEquals("Токио", text(command("Который час в Токио"), "city"))
        assertTrue(asksAgain("Сколько сейчас времени"))
    }

    @Test
    fun cityFormsAreNominative() {
        assertEquals("москва", Cities.nominative("Москве"))
        assertEquals("нью-йорк", Cities.nominative("нью-йорке"))
        assertEquals("токио", Cities.nominative("Токио"))
        // неизвестную форму не выдумываем: город уйдёт в инструмент как есть
        assertEquals("элисте", Cities.nominative("Элисте"))
    }

    // --- календарь ---

    @Test
    fun calendarQueryWholeDay() {
        val c = command("Что у меня сегодня")

        assertEquals("calendar.query", c.toolId)
        assertEquals(millis(now.toLocalDate().atStartOfDay()), number(c, "fromMillis"))
        assertEquals(
            millis(now.toLocalDate().plusDays(1).atStartOfDay().minusNanos(1_000_000)),
            number(c, "toMillis"),
        )
    }

    @Test
    fun calendarQueryWeekday() {
        val c = command("Что у меня в календаре на пятницу")

        assertEquals(millis(LocalDate.of(2027, 1, 1).atStartOfDay()), number(c, "fromMillis"))
    }

    @Test
    fun calendarFreeRange() {
        val c = command("Свободен ли я завтра с 14 до 16")
        val tomorrow = now.toLocalDate().plusDays(1)

        assertEquals("calendar.query", c.toolId)
        assertTrue(flag(c, "free"))
        assertEquals(millis(tomorrow.atTime(14, 0)), number(c, "fromMillis"))
        assertEquals(millis(tomorrow.atTime(16, 0)), number(c, "toMillis"))
    }

    @Test
    fun calendarAddReadsTitleAndStart() {
        val c = command("Добавь в календарь встречу в четверг в 15:00")

        assertEquals("calendar.add", c.toolId)
        assertEquals("встреча", text(c, "title"))
        assertEquals(millis(LocalDate.of(2026, 12, 31).atTime(15, 0)), number(c, "startMillis"))
    }

    @Test
    fun calendarMoveReadsSelectorAndTime() {
        val c = command("Перенеси встречу с Гордоном на 9:30")

        assertEquals("calendar.move", c.toolId)
        assertEquals("гордон", text(c, "selector"))
        assertEquals(millis(now.toLocalDate().atTime(9, 30)), number(c, "startMillis"))
    }

    @Test
    fun calendarMoveWithoutSelectorAsksAgain() {
        assertTrue(asksAgain("Перенеси встречу на завтра"))
    }

    @Test
    fun calendarCancelReadsSelector() {
        val c = command("Отмени встречу с Гордоном")

        assertEquals("calendar.cancel", c.toolId)
        assertEquals("гордон", text(c, "selector"))
        assertTrue(asksAgain("Отмени встречу"))
    }

    // --- экран и доступность ---

    @Test
    fun screenCommands() {
        assertEquals("screen.describe", command("Что сейчас на экране").toolId)
        assertEquals("screen.read_text", command("Прочитай текст с экрана").toolId)
        assertEquals("screen.lock", command("Заблокируй экран").toolId)
        assertEquals("screen.record_start", command("Начни запись экрана").toolId)
        assertEquals("screen.record_stop", command("Останови запись экрана").toolId)
        assertEquals("app.previous", command("Переключись на предыдущее приложение").toolId)
    }

    @Test
    fun closeAppReadsName() {
        val c = command("Закрой приложение Телеграм")

        assertEquals("app.close", c.toolId)
        assertEquals("телеграм", text(c, "name"))
    }

    @Test
    fun chatScreenshotWinsOverPlainScreenshot() {
        val c = command("Сделай скриншот переписки с мамой")

        assertEquals("screen.chat_screenshot", c.toolId)
        assertEquals("мамой", text(c, "contact"))
        assertTrue(asksAgain("Сделай скриншот переписки"))
    }

    // --- калькулятор ---

    @Test
    fun calculatorReadsExpression() {
        assertEquals("15 процентов от 4200", text(command("Посчитай 15 процентов от 4200"), "expression"))
        assertEquals("7 умножить на 8", text(command("Сколько будет 7 умножить на 8"), "expression"))
        assertEquals("2 плюс 2", text(command("Посчитай два плюс два"), "expression"))
    }

    // --- неоднозначные формулировки каталога ---

    @Test
    fun eitherWayToggleAsksDirection() {
        for (phrase in listOf(
            "Включи или выключи Wi-Fi",
            "Включи или выключи Bluetooth",
            "Включи или выключи режим полёта",
            "Включи или выключи точку доступа",
            "Включи или выключи NFC",
            "Включи или выключи геолокацию",
            "Включи или выключи энергосбережение",
            "Включи или выключи тёмную тему",
            "Включи или выключи автоповорот экрана",
        )) {
            assertTrue("ожидалось уточнение: " + phrase, asksAgain(phrase))
        }
    }

    @Test
    fun eitherWayModesAskDirection() {
        assertTrue(nlu.parse("Включи или выключи режим сна") is ParseResult.NeedsClarification)
        assertTrue(nlu.parse("Включи или выключи режим «Работа»") is ParseResult.NeedsClarification)
        assertTrue(nlu.parse("Включи или выключи режим турбо") is ParseResult.NotUnderstood)
    }

    @Test
    fun reminderCancelIsRecognised() {
        assertEquals("reminder.cancel", command("Отмени напоминание").toolId)
        assertEquals("reminder.cancel", command("Отмени все напоминания").toolId)
    }

    // --- фразы других этапов: не выдумываем действие ---

    @Test
    fun batteryRuleIgnoresStationsAndRoutesAppUsage() {
        // Блок 6: зарядная станция — точка рядом, а не заряд батареи.
        assertEquals("places.nearby", command("Найди зарядную станцию").toolId)
        assertEquals("skill.battery_usage", command("Покажи, какие приложения тратят батарею").toolId)
        assertEquals("battery.status", command("Сколько заряда осталось").toolId)
        assertEquals("battery.status", command("Какой заряд").toolId)
        assertEquals("battery.status", command("Заряд батареи").toolId)
    }

    @Test
    fun appOpenIgnoresTargetWithDuration() {
        // Блок 6: тренировка языка — инструмент с честным отказом, а не приложение.
        assertEquals("learning.train", command("Запусти тренировку языка на 10 минут").toolId)
        assertEquals("learning.train", command("Запусти тренировку языка на десять минут").toolId)
        assertEquals("app.open", command("Открой приложение Телеграм").toolId)
        assertEquals("timer.create", command("Запусти таймер на 15 минут").toolId)
    }

    // --- регрессия ---

    @Test
    fun blockOneAndGroupCommandsStillParse() {
        assertEquals("alarm.create", command("Поставь будильник на 8:25").toolId)
        assertEquals("note.create", command("Запиши заметку: купить хлеб").toolId)
        assertEquals("task.add", command("Добавь задачу купить хлеб").toolId)
        assertEquals("list.add", command("Добавь в список покупок молоко").toolId)
        assertEquals("reminder.snooze", command("Отложи все напоминания на час").toolId)
        assertEquals("volume.set", command("Выключи звук").toolId)
        assertEquals("brightness.set", command("Уменьши яркость до 30 процентов").toolId)
        assertEquals("battery.status", command("Сколько заряда осталось").toolId)
        assertEquals("call.dial", command("Позвони маме").toolId)
        assertEquals("agent.cancel", command("отмена").toolId)
        assertEquals("agent.capabilities", command("Что ты умеешь").toolId)
    }
}
