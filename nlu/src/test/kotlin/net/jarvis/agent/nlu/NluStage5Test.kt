package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Разбор команд этапа 5: умный дом (spec-commands §14), сводки и сигналы,
 * проактивные сценарии (§21) и ручная синхронизация.
 *
 * Отдельно проверяется, что группа не забрала чужие фразы: фонарик, Wi-Fi,
 * громкость, напоминания, заметки, камеру как приложение и синхронизацию
 * заметок этапа 4.
 */
class NluStage5Test {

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

    private fun text(c: ParsedCommand, name: String): String = (c.slots[name] as Slot.Text).value
    private fun number(c: ParsedCommand, name: String): Long = (c.slots[name] as Slot.Number).value
    private fun flag(c: ParsedCommand, name: String): Boolean = (c.slots[name] as Slot.Flag).value
    private fun noSlot(c: ParsedCommand, name: String) = assertFalse(c.slots.containsKey(name))

    // --- 12 фраз раздела 14 ---

    @Test
    fun lightOnInRoom() {
        val c = command("Включи свет в гостиной")

        assertEquals("home.light", c.toolId)
        assertTrue(flag(c, "on"))
        assertEquals("гостиной", text(c, "room"))
        noSlot(c, "all")
    }

    @Test
    fun lightOffEverywhere() {
        val c = command("Выключи свет везде")

        assertEquals("home.light", c.toolId)
        assertFalse(flag(c, "on"))
        assertTrue(flag(c, "all"))
        noSlot(c, "room")
    }

    @Test
    fun climateTemperature() {
        val c = command("Установи температуру 22 градуса")

        assertEquals("home.climate", c.toolId)
        assertEquals(22L, number(c, "temperature"))
        noSlot(c, "room")
    }

    @Test
    fun curtainsClose() {
        val c = command("Закрой шторы")

        assertEquals("home.cover", c.toolId)
        assertEquals("close", text(c, "action"))
    }

    @Test
    fun lockFrontDoor() {
        val c = command("Запри входную дверь")

        assertEquals("home.lock", c.toolId)
        assertEquals("lock", text(c, "action"))
    }

    @Test
    fun garageClose() {
        val c = command("Закрой гараж")

        assertEquals("home.garage", c.toolId)
        assertEquals("close", text(c, "action"))
    }

    @Test
    fun sceneEvening() {
        val c = command("Включи сценарий «Вечер»")

        assertEquals("home.scene", c.toolId)
        assertEquals("вечер", text(c, "name"))
    }

    @Test
    fun alarmOn() {
        val c = command("Включи сигнализацию")

        assertEquals("home.alarm", c.toolId)
        assertTrue(flag(c, "on"))
    }

    @Test
    fun cameraAtDoor() {
        val c = command("Покажи камеру у двери")

        assertEquals("home.camera", c.toolId)
        assertEquals("у двери", text(c, "name"))
    }

    @Test
    fun musicOffInAllRooms() {
        val c = command("Выключи музыку во всех комнатах")

        assertEquals("home.media", c.toolId)
        assertFalse(flag(c, "on"))
        assertTrue(flag(c, "all"))
    }

    @Test
    fun kettleOn() {
        val c = command("Включи чайник")

        assertEquals("home.kettle", c.toolId)
        assertTrue(flag(c, "on"))
    }

    @Test
    fun consumption() {
        val c = command("Сколько потребляет дом")

        assertEquals("home.consumption", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    // --- варианты фраз раздела 14 ---

    @Test
    fun lightOffInRoom() {
        val c = command("Выключи свет на кухне")

        assertEquals("home.light", c.toolId)
        assertFalse(flag(c, "on"))
        assertEquals("кухне", text(c, "room"))
    }

    @Test
    fun lightOnEverywhere() {
        val c = command("Включи свет во всех комнатах")

        assertEquals("home.light", c.toolId)
        assertTrue(flag(c, "all"))
    }

    @Test
    fun lightWithoutRoomNeedsClarification() {
        clarification("Включи свет", "комната")
    }

    @Test
    fun curtainsOpen() {
        val c = command("Открой шторы")

        assertEquals("home.cover", c.toolId)
        assertEquals("open", text(c, "action"))
    }

    @Test
    fun curtainsInRoom() {
        val c = command("Закрой шторы в спальне")

        assertEquals("home.cover", c.toolId)
        assertEquals("спальне", text(c, "room"))
    }

    @Test
    fun doorUnlock() {
        val c = command("Отопри входную дверь")

        assertEquals("home.lock", c.toolId)
        assertEquals("unlock", text(c, "action"))
    }

    @Test
    fun garageOpen() {
        val c = command("Открой гараж")

        assertEquals("home.garage", c.toolId)
        assertEquals("open", text(c, "action"))
    }

    @Test
    fun alarmOff() {
        val c = command("Сними сигнализацию")

        assertEquals("home.alarm", c.toolId)
        assertFalse(flag(c, "on"))
    }

    @Test
    fun kettleOff() {
        val c = command("Выключи чайник")

        assertEquals("home.kettle", c.toolId)
        assertFalse(flag(c, "on"))
    }

    @Test
    fun kettleBoil() {
        val c = command("Вскипяти чайник")

        assertEquals("home.kettle", c.toolId)
        assertTrue(flag(c, "on"))
    }

    @Test
    fun musicOnInAllRooms() {
        val c = command("Включи музыку во всех комнатах")

        assertEquals("home.media", c.toolId)
        assertTrue(flag(c, "on"))
    }

    @Test
    fun climateWithRoom() {
        val c = command("Установи температуру 21 градус в спальне")

        assertEquals("home.climate", c.toolId)
        assertEquals(21L, number(c, "temperature"))
        assertEquals("спальне", text(c, "room"))
    }

    @Test
    fun climateNegativeFromRaw() {
        val c = command("Поставь температуру -5")

        assertEquals("home.climate", c.toolId)
        assertEquals(-5L, number(c, "temperature"))
    }

    @Test
    fun climateNegativeByWord() {
        val c = command("Поставь температуру минус 5")

        assertEquals("home.climate", c.toolId)
        assertEquals(-5L, number(c, "temperature"))
    }

    @Test
    fun cameraInGarage() {
        val c = command("Покажи камеру в гараже")

        assertEquals("home.camera", c.toolId)
        assertEquals("гараже", text(c, "name"))
    }

    @Test
    fun cameraBareStaysWithApps() {
        val result = nlu.parse("Покажи камеру")
        val toolId = (result as? ParseResult.Command)?.command?.toolId

        assertNotEquals("home.camera", toolId)
    }

    @Test
    fun sceneWithoutNameNeedsClarification() {
        clarification("Включи сценарий", "сценарий")
    }

    @Test
    fun sceneRun() {
        val c = command("Запусти сценарий утро")

        assertEquals("home.scene", c.toolId)
        assertEquals("утро", text(c, "name"))
    }

    @Test
    fun consumptionToday() {
        val c = command("Сколько потребляет дом сегодня")

        assertEquals("home.consumption", c.toolId)
    }

    // --- сводки и сигналы ---

    @Test
    fun morningDigest() {
        assertEquals("digest.morning", command("Утренняя сводка").toolId)
    }

    @Test
    fun morningDigestShow() {
        assertEquals("digest.morning", command("Покажи утреннюю сводку").toolId)
    }

    @Test
    fun eveningDigest() {
        assertEquals("digest.evening", command("Вечерний отчёт").toolId)
    }

    @Test
    fun weekDigest() {
        assertEquals("digest.week", command("Сводка за неделю").toolId)
    }

    @Test
    fun anomaliesWhatNew() {
        assertEquals("anomalies.list", command("Что нового").toolId)
    }

    @Test
    fun anomaliesSignals() {
        assertEquals("anomalies.list", command("Покажи сигналы").toolId)
    }

    // --- проактивные сценарии ---

    @Test
    fun callReminderMom() {
        val c = command("Давно не звонил маме")

        assertEquals("proactive.call_reminder", c.toolId)
        assertEquals("маме", text(c, "name"))
        assertEquals("мама", text(c, "nameKey"))
    }

    @Test
    fun callReminderWithName() {
        val c = command("Напомни: давно не звонил Ольге")

        assertEquals("proactive.call_reminder", c.toolId)
        assertEquals("ольг", text(c, "nameKey"))
    }

    @Test
    fun lastCallQuestion() {
        val c = command("Когда я последний раз звонил маме")

        assertEquals("proactive.call_reminder", c.toolId)
        assertEquals("мама", text(c, "nameKey"))
    }

    @Test
    fun trafficMeeting() {
        assertEquals("proactive.traffic_meeting", command("Предложи перенести встречу из-за пробок").toolId)
    }

    @Test
    fun trafficMeetingBare() {
        assertEquals("proactive.traffic_meeting", command("Перенести встречу из-за пробок").toolId)
    }

    @Test
    fun telegramAutoReplyOn() {
        assertEquals("proactive.telegram_autoreply", command("Включи автоответ в Телеграме").toolId)
    }

    @Test
    fun telegramAutoReplyDriving() {
        assertEquals(
            "proactive.telegram_autoreply",
            command("Автоответ в Телеграме, когда я за рулём").toolId,
        )
    }

    @Test
    fun reportTask() {
        assertEquals(
            "proactive.report_task",
            command("Создай задачу: каждый понедельник отчёт по финансам").toolId,
        )
    }

    @Test
    fun reportTaskShort() {
        assertEquals("proactive.report_task", command("Отчёт по финансам каждый понедельник").toolId)
    }

    // --- 10 строк раздела 21 в формулировке каталога ---

    @Test
    fun catalogMorningDigest() {
        assertEquals("digest.morning", command("Утренняя сводка: погода, календарь, задачи").toolId)
    }

    @Test
    fun catalogEveningReport() {
        assertEquals("digest.evening", command("Вечерний отчёт: что сделано, что нет").toolId)
    }

    @Test
    fun catalogSignalSpending() {
        assertEquals("anomalies.list", command("Сигнал: расходы выше обычного").toolId)
    }

    @Test
    fun catalogSignalActivity() {
        assertEquals("anomalies.list", command("Сигнал: мало двигался сегодня").toolId)
    }

    @Test
    fun catalogCallReminder() {
        val c = command("Напоминание: давно не звонил маме")

        assertEquals("proactive.call_reminder", c.toolId)
        assertEquals("мама", text(c, "nameKey"))
    }

    @Test
    fun catalogSubscriptionReminder() {
        assertEquals("anomalies.list", command("Напоминание: пора продлить подписку").toolId)
    }

    @Test
    fun catalogWeekDigest() {
        assertEquals("digest.week", command("Сводка за неделю в воскресенье вечером").toolId)
    }

    @Test
    fun catalogTrafficMeeting() {
        assertEquals("proactive.traffic_meeting", command("Предложение: перенести встречу из-за пробок").toolId)
    }

    @Test
    fun catalogTelegramAutoreply() {
        assertEquals("proactive.telegram_autoreply", command("Автоответ в Telegram, когда я за рулём").toolId)
    }

    @Test
    fun catalogReportTask() {
        assertEquals(
            "proactive.report_task",
            command("Регулярная задача: каждый понедельник отчёт по финансам").toolId,
        )
    }

    // --- синхронизация ---

    @Test
    fun syncNowAll() {
        assertEquals("sync.now", command("Синхронизируй всё").toolId)
    }

    @Test
    fun syncNowBare() {
        assertEquals("sync.now", command("Синхронизируй").toolId)
    }

    @Test
    fun syncNotesStayStage4() {
        assertEquals("sync.notes", command("Синхронизируй заметки").toolId)
    }

    @Test
    fun syncStatusStaysStage4() {
        assertEquals("sync.status", command("Покажи, что синхронизировано").toolId)
    }

    // --- чужие фразы не забраны ---

    @Test
    fun flashlightStillWorks() {
        assertEquals("flashlight.set", command("Включи фонарик").toolId)
    }

    @Test
    fun wifiStillWorks() {
        assertEquals("wifi.set", command("Выключи Wi-Fi").toolId)
    }

    @Test
    fun volumeMusicStillWorks() {
        assertEquals("volume.set", command("Установи громкость музыки на 50").toolId)
    }

    @Test
    fun waterReminderStillWorks() {
        assertEquals("health.reminder", command("Напомни выпить воды").toolId)
    }

    @Test
    fun noteCreateStillWorks() {
        assertEquals("note.create", command("Запиши заметку: купить хлеб").toolId)
    }

    @Test
    fun alarmStillWorks() {
        assertEquals("alarm.create", command("Поставь будильник на 7:30").toolId)
    }

    @Test
    fun openCameraAppStillWorks() {
        val c = command("Открой камеру")

        assertEquals("app.open", c.toolId)
        assertEquals("camera", text(c, "target"))
    }
}
