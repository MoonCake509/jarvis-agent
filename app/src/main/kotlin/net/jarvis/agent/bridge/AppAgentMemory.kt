package net.jarvis.agent.bridge

import net.jarvis.agent.core.Journal
import net.jarvis.agent.core.tools.AgentMemory
import net.jarvis.agent.core.tools.MemoryFact
import net.jarvis.agent.tools.system.GeofencePlace
import net.jarvis.agent.tools.system.GeofenceStore
import net.jarvis.agent.tools.system.GeofenceTransition
import java.util.Locale

/**
 * Что агент хранит о владельце: записи журнала, запомненные места и геозоны.
 * Профиль не ведётся: факты собираются только из того, что агент записал сам
 * по командам владельца.
 */
class AppAgentMemory(
    private val journal: Journal,
    private val geofences: GeofenceStore,
) : AgentMemory {

    override suspend fun facts(): List<MemoryFact> {
        val facts = mutableListOf<MemoryFact>()
        journalFacts(facts)
        placeFacts(facts)
        zoneFacts(facts)
        return facts
    }

    private suspend fun journalFacts(facts: MutableList<MemoryFact>) {
        val size = journal.size()
        if (size <= 0) return
        val last = journal.recent(1).firstOrNull()
        val text = if (last == null) {
            "в журнале записей: " + size
        } else {
            "в журнале записей: " + size + ", последняя — «" + last.phrase + "»"
        }
        facts += MemoryFact("Журнал", text)
    }

    private suspend fun placeFacts(facts: MutableList<MemoryFact>) {
        for (place in GeofencePlace.entries) {
            val saved = geofences.place(place.key) ?: continue
            facts += MemoryFact(
                "Места",
                place.label + " — широта " + coord(saved.latitude) + ", долгота " + coord(saved.longitude),
            )
        }
    }

    private suspend fun zoneFacts(facts: MutableList<MemoryFact>) {
        for (zone in geofences.zones()) {
            val place = GeofencePlace.byKey(zone.placeKey)
            val whenPhrase = when {
                place == null -> zone.transition.verb
                zone.transition == GeofenceTransition.ENTER -> place.arriving
                else -> place.leaving
            }
            val title = if (place == null && zone.title.isNotEmpty()) " " + zone.title else ""
            facts += MemoryFact("Геозоны", "напоминание «" + zone.text + "» — когда " + whenPhrase + title)
        }
    }

    private fun coord(value: Double): String =
        String.format(Locale.forLanguageTag("ru"), "%.5f", value)
}
