package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class NluTest {

    private val nlu = Nlu { LocalDateTime.of(2026, 12, 30, 9, 0) }

    private fun command(phrase: String, asr: Double = 1.0): ParsedCommand {
        val result = nlu.parse(phrase, asr)
        assertTrue("ожидалась команда, получено: " + result, result is ParseResult.Command)
        return (result as ParseResult.Command).command
    }

    private fun number(c: ParsedCommand, name: String): Long = (c.slots[name] as Slot.Number).value
    private fun text(c: ParsedCommand, name: String): String = (c.slots[name] as Slot.Text).value
    private fun flag(c: ParsedCommand, name: String): Boolean = (c.slots[name] as Slot.Flag).value

    private val scenarios = listOf(
        "поставь будильник на 8:25" to "alarm.create",
        "покажи мои будильники" to "alarm.list",
        "отключи будильник на завтра" to "alarm.disable",
        "таймер на 15 минут" to "timer.create",
        "отмени таймер" to "timer.cancel",
        "напомни завтра в 10 позвонить маме" to "reminder.create",
        "запиши заметку: купить хлеб" to "note.create",
        "удали заметку" to "note.delete",
        "позвони маме" to "call.dial",
        "включи фонарик" to "flashlight.set",
        "сколько заряда осталось" to "battery.status",
        "включи wifi" to "wifi.set",
        "сделай скриншот того что на экране" to "screen.screenshot",
        "отмена" to "agent.cancel",
        "покажи журнал действий агента" to "journal.show",
    )

    @Test
    fun allFifteenScenariosParseToExpectedTools() {
        for ((phrase, toolId) in scenarios) {
            val result = nlu.parse(phrase)
            assertTrue("фраза «" + phrase + "» не разобрана: " + result, result is ParseResult.Command)
            assertEquals(phrase, toolId, (result as ParseResult.Command).command.toolId)
        }
    }

    @Test
    fun alarmCreateReadsTime() {
        val c = command("поставь будильник на 8:25")
        assertEquals(8L, number(c, "hour"))
        assertEquals(25L, number(c, "minute"))
    }

    @Test
    fun alarmCreateReadsTimeFromWords() {
        val c = command("поставь будильник на восемь двадцать пять")
        assertEquals(8L, number(c, "hour"))
        assertEquals(25L, number(c, "minute"))
    }

    @Test
    fun alarmCreateWithoutTimeAsksAgain() {
        val result = nlu.parse("поставь будильник")
        assertTrue(result is ParseResult.NeedsClarification)
        assertTrue((result as ParseResult.NeedsClarification).question.contains("время"))
    }

    @Test
    fun alarmCreateOnWeekdaysSetsMask() {
        val c = command("поставь будильник на 7:00 по будням")
        assertEquals(31L, number(c, "daysMask"))
    }

    @Test
    fun alarmDisableTomorrowUsesDate() {
        val c = command("отключи будильник на завтра")
        assertEquals(LocalDateTime.of(2026, 12, 31, 0, 0).toLocalDate().toEpochDay(), number(c, "dayEpochDay"))
    }

    @Test
    fun alarmDisableAllSetsFlag() {
        val c = command("отключи все будильники")
        assertTrue(flag(c, "all"))
    }

    @Test
    fun alarmRemoveReadsTimeAndAll() {
        val bare = command("удали будильник")
        assertEquals("alarm.remove", bare.toolId)
        assertTrue(bare.slots.isEmpty())

        val at = command("удали будильник на 8:25")
        assertEquals("alarm.remove", at.toolId)
        assertEquals(8L, number(at, "hour"))
        assertEquals(25L, number(at, "minute"))

        val all = command("удали все будильники")
        assertEquals("alarm.remove", all.toolId)
        assertTrue(flag(all, "all"))
    }

    @Test
    fun alarmEnableAllIsNotCreate() {
        val c = command("включи все будильники")
        assertEquals("alarm.enable", c.toolId)
        assertTrue(flag(c, "all"))
    }

    @Test
    fun ideaWithoutTextAsksWhatToWrite() {
        val result = nlu.parse("запиши идею голосом и сохрани")
        assertTrue(result is ParseResult.NeedsClarification)

        val c = command("запиши идею перенести отпуск")
        assertEquals("note.create", c.toolId)
        assertEquals("перенести отпуск", text(c, "text"))
    }

    @Test
    fun timerCreateReadsDuration() {
        val c = command("таймер на 15 минут")
        assertEquals(15L * 60_000L, number(c, "durationMillis"))
    }

    @Test
    fun timerCreateReadsDurationFromWords() {
        val c = command("таймер на пятнадцать минут")
        assertEquals(15L * 60_000L, number(c, "durationMillis"))
    }

    @Test
    fun timerCreateReadsHalfHour() {
        val c = command("таймер на полчаса")
        assertEquals(30L * 60_000L, number(c, "durationMillis"))
    }

    @Test
    fun timerCreateWithoutDurationAsksAgain() {
        val result = nlu.parse("таймер")
        assertTrue(result is ParseResult.NeedsClarification)
    }

    @Test
    fun reminderReadsDateTimeAndText() {
        val c = command("напомни завтра в 10 позвонить маме")
        assertEquals("позвонить маме", text(c, "text"))
        val expected = LocalDateTime.of(2026, 12, 31, 10, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        assertEquals(expected, number(c, "triggerAtMillis"))
    }

    @Test
    fun reminderWithoutTimeAsksAgain() {
        val result = nlu.parse("напомни завтра позвонить маме")
        assertTrue(result is ParseResult.NeedsClarification)
        assertTrue((result as ParseResult.NeedsClarification).missing.contains("время"))
    }

    @Test
    fun reminderWithoutTextAsksAgain() {
        val result = nlu.parse("напомни завтра в 10")
        assertTrue(result is ParseResult.NeedsClarification)
    }

    @Test
    fun reminderWithPassedTimeMovesToTomorrow() {
        val c = command("напомни в 8 позвонить маме")
        val expected = LocalDateTime.of(2026, 12, 31, 8, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        assertEquals(expected, number(c, "triggerAtMillis"))
    }

    @Test
    fun noteCreateReadsText() {
        val c = command("запиши заметку: купить хлеб")
        assertEquals("купить хлеб", text(c, "text"))
    }

    @Test
    fun noteCreateWithoutColonReadsText() {
        val c = command("запиши заметку купить хлеб")
        assertEquals("купить хлеб", text(c, "text"))
    }

    @Test
    fun noteCreateWithoutTextAsksAgain() {
        val result = nlu.parse("запиши заметку")
        assertTrue(result is ParseResult.NeedsClarification)
    }

    @Test
    fun noteDeleteWithoutSelectorHasNoSlots() {
        val c = command("удали заметку")
        assertTrue(c.slots.isEmpty())
    }

    @Test
    fun noteDeleteWithSelectorReadsIt() {
        val c = command("удали заметку про ремонт")
        assertEquals("ремонт", text(c, "selector"))
    }

    @Test
    fun callReadsNameAndCanonicalKey() {
        val c = command("позвони маме")
        assertEquals("маме", text(c, "name"))
        assertEquals("мама", text(c, "nameKey"))
    }

    @Test
    fun callWithVideoSetsFlag() {
        val c = command("позвони маме по видеосвязи")
        assertTrue(flag(c, "video"))
        assertEquals("мама", text(c, "nameKey"))
    }

    @Test
    fun callWithoutNameAsksAgain() {
        val result = nlu.parse("позвони")
        assertTrue(result is ParseResult.NeedsClarification)
        assertTrue((result as ParseResult.NeedsClarification).missing.contains("контакт"))
    }

    @Test
    fun flashlightOnAndOff() {
        assertTrue(flag(command("включи фонарик"), "on"))
        assertTrue(!flag(command("выключи фонарик"), "on"))
    }

    @Test
    fun wifiOnAndOff() {
        assertTrue(flag(command("включи wifi"), "on"))
        assertTrue(!flag(command("выключи wifi"), "on"))
    }

    @Test
    fun homophoneWifiIsRecognised() {
        val c = command("включи вайфай")
        assertEquals("wifi.set", c.toolId)
        assertTrue(flag(c, "on"))
        assertEquals(1.0, c.confidence, 0.0001)
    }

    @Test
    fun distortedVerbIsFixedWithLowerConfidence() {
        val c = command("паставь будильник на 8:25")
        assertEquals("alarm.create", c.toolId)
        assertEquals(8L, number(c, "hour"))
        assertEquals(25L, number(c, "minute"))
        assertTrue("уверенность должна снизиться", c.confidence < 1.0)
        assertTrue("но остаться выше порога гейта", c.confidence >= 0.75)
    }

    @Test
    fun typoInDateWordIsFixed() {
        val c = command("отключи будильник на завра")
        assertEquals("alarm.disable", c.toolId)
        assertTrue(c.slots.containsKey("dayEpochDay"))
    }

    @Test
    fun lowAsrConfidenceIsPropagated() {
        val c = command("удали заметку", asr = 0.5)
        assertEquals("note.delete", c.toolId)
        assertEquals(0.5, c.confidence, 0.0001)
    }

    @Test
    fun unknownPhraseIsNotUnderstood() {
        val result = nlu.parse("включи что-нибудь")
        assertTrue(result is ParseResult.NotUnderstood)
    }

    @Test
    fun emptyPhraseIsNotUnderstood() {
        assertTrue(nlu.parse("   ") is ParseResult.NotUnderstood)
    }

    @Test
    fun yesAndNoAreAnswers() {
        val yes = nlu.parse("да")
        assertTrue(yes is ParseResult.ConfirmationAnswer)
        assertEquals(AnswerKind.YES, (yes as ParseResult.ConfirmationAnswer).answer)
        val no = nlu.parse("нет")
        assertEquals(AnswerKind.NO, (no as ParseResult.ConfirmationAnswer).answer)
    }

    @Test
    fun cancelWordsBecomeCancelCommand() {
        for (phrase in listOf("отмена", "стоп", "не надо", "подожди")) {
            val result = nlu.parse(phrase)
            assertTrue("фраза «" + phrase + "»", result is ParseResult.Command)
            assertEquals("agent.cancel", (result as ParseResult.Command).command.toolId)
        }
    }

    @Test
    fun undoIsMetaCommand() {
        val result = nlu.parse("отмени последнее действие")
        assertTrue(result is ParseResult.Meta)
        assertEquals(MetaKind.UNDO_LAST, (result as ParseResult.Meta).kind)
    }

    @Test
    fun silenceJournalIsMetaCommand() {
        val result = nlu.parse("не записывай это")
        assertTrue(result is ParseResult.Meta)
        assertEquals(MetaKind.SILENCE_JOURNAL, (result as ParseResult.Meta).kind)
    }

    @Test
    fun fillersAreIgnored() {
        val c = command("джарвис, пожалуйста, включи фонарик")
        assertEquals("flashlight.set", c.toolId)
    }

    @Test
    fun volumeSetReadsPercentAndStream() {
        val c = command("установи громкость звонка на 50 процентов")
        assertEquals("volume.set", c.toolId)
        assertEquals(50L, number(c, "percent"))
        assertEquals("ring", text(c, "stream"))
    }

    @Test
    fun volumeUpAndMute() {
        assertEquals(10L, number(command("прибавь громкость"), "delta"))
        assertTrue(flag(command("выключи звук"), "mute"))
    }

    @Test
    fun brightnessPercentAndDelta() {
        assertEquals(30L, number(command("уменьши яркость до 30 процентов"), "percent"))
        assertEquals(20L, number(command("увеличь яркость"), "delta"))
    }

    @Test
    fun rotationOnAndOff() {
        assertTrue(flag(command("включи автоповорот"), "on"))
        assertTrue(!flag(command("выключи автоповорот"), "on"))
    }

    @Test
    fun batteryPhrasesAreRecognised() {
        for (phrase in listOf("сколько заряда осталось", "какой заряд", "заряд батареи")) {
            assertEquals(phrase, "battery.status", command(phrase).toolId)
        }
    }

    @Test
    fun namesAreCanonicalised() {
        assertEquals("мама", Names.canonical("маме"))
        assertEquals("мама", Names.canonical("МАМА"))
        assertEquals("ольг", Names.canonical("Ольге"))
        assertEquals("ольг", Names.canonical("Ольга"))
    }

    @Test
    fun numbersConvertWords() {
        assertEquals("15 минут", Numbers.wordsToDigits("пятнадцать минут"))
        assertEquals("8 25", Numbers.wordsToDigits("восемь двадцать пять"))
        assertEquals("1 час 30 минут", Numbers.wordsToDigits("один час тридцать минут"))
    }

    @Test
    fun timeScannerIgnoresDurations() {
        val tokens = listOf("таймер", "на", "15", "минут")
        assertTrue(TimeScanner.scan(tokens) == null)
    }

    @Test
    fun timeScannerReadsEvening() {
        val tokens = listOf("в", "10", "вечера")
        val match = TimeScanner.scan(tokens)
        assertTrue(match != null)
        assertEquals(22, match!!.hour)
        assertEquals(0, match.minute)
    }
}
