package net.jarvis.agent

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.bridge.AppAgentMemory
import net.jarvis.agent.core.ConfirmationAnswer
import net.jarvis.agent.core.JarvisLog
import net.jarvis.agent.core.LogLevel
import net.jarvis.agent.core.LogSink
import net.jarvis.agent.log.LogcatSink
import net.jarvis.agent.tools.system.GeofenceStore
import net.jarvis.agent.tools.system.GeofenceZone
import net.jarvis.agent.tools.system.SavedPlace
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Блок 21 (H1): личный текст не уходит ни в память модели, ни в logcat.
 * В logcat проверяем ровно то, что пишет LogcatSink.
 */
class JournalPrivacyAppTest {

    private class LogcatCollector : LogSink {
        val lines = mutableListOf<String>()

        override fun write(level: LogLevel, tag: String, message: String, error: Throwable?) {
            lines += LogcatSink.PREFIX + tag + ": " + LogcatSink.format(message, error)
        }
    }

    private class EmptyGeofenceStore : GeofenceStore {
        override suspend fun zones(): List<GeofenceZone> = emptyList()
        override suspend fun add(zone: GeofenceZone): GeofenceZone = zone
        override suspend fun remove(id: Long): Boolean = false
        override suspend fun place(key: String): SavedPlace? = null
        override suspend fun savePlace(place: SavedPlace): SavedPlace = place
    }

    @Test
    fun agentMemoryDoesNotFeedTheJournalToTheModel() = runBlocking {
        assertFalse(
            "память агента не должна держать журнал",
            AppAgentMemory::class.java.declaredFields.any { it.name == "journal" },
        )

        val facts = AppAgentMemory(EmptyGeofenceStore()).facts()

        assertTrue(facts.none { it.source == "Журнал" })
    }

    @Test
    fun logcatDoesNotCarryPhraseResultOrCorrectionText() {
        val collector = LogcatCollector()
        val previous = JarvisLog.sink
        JarvisLog.sink = collector
        try {
            val harness = Harness()
            harness.say("Запиши заметку: купить хлеб")
            harness.say("Позвони маме")
            harness.say("Исправь: не мама, а Ольга")
            harness.say("Удали заметку про несуществующее")
            harness.answer(ConfirmationAnswer.YES)
        } finally {
            JarvisLog.sink = previous
        }

        val joined = collector.lines.joinToString("\n")
        assertTrue("факт вызова должен остаться", joined.contains("note.create"))
        assertTrue("факт правки должен остаться", joined.contains("правка: call.dial"))
        assertTrue("факт ошибки должен остаться", joined.contains("ошибка выполнения note.delete"))
        assertFalse(joined.contains("купить хлеб"))
        assertFalse(joined.contains("Ольга"))
        assertFalse(joined.contains("мама"))
        assertFalse(joined.contains("несуществующее"))
    }

    @Test
    fun logcatSinkKeepsOnlyTheExceptionClass() {
        val formatted = LogcatSink.format("выполнено note.create", IllegalStateException("купить хлеб"))

        assertFalse(formatted.contains("купить хлеб"))
        assertTrue(formatted.contains("IllegalStateException"))
    }
}
