package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Финальная зачистка каталога: 18 строк этапов 1–4, которые раньше не
 * распознавались. Проверяем и то, что группа не забрала чужие фразы:
 * «включи музыку», «как добраться домой», «найди банкомат рядом»,
 * «сделай фото», «запиши тренировку».
 */
class NluCleanupTest {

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

    private fun toolOf(phrase: String): String? = (nlu.parse(phrase) as? ParseResult.Command)?.command?.toolId

    // --- строки этапа 2: система ---

    @Test
    fun rebootPhone() {
        val c = command("Перезагрузи телефон")

        assertEquals("system.reboot", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    @Test
    fun rebootDevice() {
        assertEquals("system.reboot", command("Перезапусти устройство").toolId)
    }

    @Test
    fun killBackgroundApps() {
        val c = command("Закрой все фоновые приложения")

        assertEquals("system.kill_background", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    @Test
    fun appTime() {
        val c = command("Сколько времени я провёл в приложении Телеграм")

        assertEquals("usage.app_time", c.toolId)
        assertEquals("телеграм", text(c, "app"))
    }

    @Test
    fun appTimeShortForm() {
        val c = command("Сколько времени в приложении Ютуб")

        assertEquals("usage.app_time", c.toolId)
        assertEquals("ютуб", text(c, "app"))
    }

    // --- строки этапа 2: медиа ---

    @Test
    fun musicDecade() {
        val c = command("Включи музыку 80-х")

        assertEquals("media.play_search", c.toolId)
        assertEquals("80-х", text(c, "query"))
    }

    @Test
    fun podcastLatest() {
        val c = command("Поставь последний выпуск подкаста Х")

        assertEquals("media.play_search", c.toolId)
        assertEquals("последний выпуск подкаста х", text(c, "query"))
    }

    @Test
    fun radio() {
        val c = command("Включи радио")

        assertEquals("media.play_search", c.toolId)
        assertEquals("радио", text(c, "query"))
    }

    @Test
    fun identifySong() {
        val c = command("Кто поёт эту песню")

        assertEquals("media.identify", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    @Test
    fun recordVideo() {
        val c = command("Запиши видео 10 секунд")

        assertEquals("camera.record", c.toolId)
        assertEquals(10L, number(c, "seconds"))
    }

    @Test
    fun recordVideoWithoutSecondsNeedsClarification() {
        clarification("Запиши видео", "секунды")
    }

    // --- строки этапа 2: навигация и точки ---

    @Test
    fun routeToWork() {
        val c = command("Как доехать до работы")

        assertEquals("route.place", c.toolId)
        assertEquals("работы", text(c, "place"))
        assertEquals("работа", text(c, "placeKey"))
        assertEquals("car", text(c, "mode"))
    }

    @Test
    fun routeToHome() {
        val c = command("Как доехать до дома")

        assertEquals("route.place", c.toolId)
        assertEquals("дом", text(c, "placeKey"))
    }

    @Test
    fun routeByTransitNeedsPlace() {
        clarification("Как доехать на общественном транспорте", "место")
    }

    @Test
    fun routeByTransitWithPlace() {
        val c = command("Как доехать на общественном транспорте до работы")

        assertEquals("route.place", c.toolId)
        assertEquals("работа", text(c, "placeKey"))
        assertEquals("transit", text(c, "mode"))
    }

    @Test
    fun traffic() {
        val c = command("Покажи пробки")

        assertEquals("traffic.show", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    @Test
    fun cafeNearby() {
        val c = command("Найди кофейню рядом")

        assertEquals("places.nearby", c.toolId)
        assertEquals("cafe", text(c, "kind"))
    }

    @Test
    fun fuelStation() {
        val c = command("Найди заправку")

        assertEquals("places.nearby", c.toolId)
        assertEquals("fuel", text(c, "kind"))
    }

    @Test
    fun chargingStation() {
        val c = command("Найди зарядную станцию")

        assertEquals("places.nearby", c.toolId)
        assertEquals("charging", text(c, "kind"))
    }

    // --- строки этапа 3 ---

    @Test
    fun playlistAdd() {
        val c = command("Добавь эту песню в плейлист")

        assertEquals("media.playlist_add", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    @Test
    fun photosByContent() {
        val c = command("Найди фото с моря")

        assertEquals("photos.search_content", c.toolId)
        assertEquals("моря", text(c, "query"))
    }

    // --- строки этапа 4 ---

    @Test
    fun languageTraining() {
        val c = command("Запусти тренировку языка на 10 минут")

        assertEquals("learning.train", c.toolId)
        assertEquals(10L, number(c, "minutes"))
    }

    @Test
    fun languageTrainingWithWordNumber() {
        val c = command("Запусти тренировку языка на десять минут")

        assertEquals("learning.train", c.toolId)
        assertEquals(10L, number(c, "minutes"))
    }

    @Test
    fun languageTrainingWithoutMinutesNeedsClarification() {
        clarification("Запусти тренировку языка", "минуты")
    }

    @Test
    fun dictionary() {
        val c = command("Запиши новое слово в словарь")

        assertEquals("learning.dictionary", c.toolId)
        assertTrue(c.slots.isEmpty())
    }

    // --- чужие фразы не забраны ---

    @Test
    fun plainMusicStaysWithMedia() {
        assertEquals("media.play", toolOf("Включи музыку"))
    }

    @Test
    fun musicInAllRoomsStaysStage5() {
        assertEquals("home.media", toolOf("Включи музыку во всех комнатах"))
    }

    @Test
    fun routeHomePhraseStays() {
        assertNotEquals("route.place", toolOf("Как добраться домой"))
        assertNotEquals("route.place", toolOf("Построй маршрут домой"))
    }

    @Test
    fun atmStaysStage2() {
        assertNotEquals("places.nearby", toolOf("Найди банкомат рядом"))
    }

    @Test
    fun photoStaysWithCamera() {
        assertNotEquals("photos.search_content", toolOf("Сделай фото"))
        assertNotEquals("photos.search_content", toolOf("Покажи последние фото"))
    }

    @Test
    fun workoutRecordStaysStage4() {
        assertNotEquals("learning.train", toolOf("Запиши тренировку: бег 5 км"))
    }

    @Test
    fun batteryStaysWithBattery() {
        assertEquals("battery.status", toolOf("Сколько заряда"))
    }

    @Test
    fun closeAppStaysWithApps() {
        assertNotEquals("system.kill_background", toolOf("Закрой приложение Телеграм"))
    }

    @Test
    fun videoCallStaysWithCalls() {
        assertNotEquals("camera.record", toolOf("Позвони маме по видеосвязи"))
    }
}
