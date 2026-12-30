package net.jarvis.agent.tools.system.android

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.tools.system.GeofenceStore
import net.jarvis.agent.tools.system.GeofenceTransition
import net.jarvis.agent.tools.system.GeofenceZone
import net.jarvis.agent.tools.system.SavedPlace

/**
 * Хранилище геозон и запомненных мест: SharedPreferences и собственный JSON
 * модуля core. Формат простой: массив зон и объект мест по ключу home/work.
 */
class AndroidGeofenceStore(context: Context) : GeofenceStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    override suspend fun zones(): List<GeofenceZone> = withContext(Dispatchers.IO) {
        synchronized(lock) { readZones() }
    }

    override suspend fun add(zone: GeofenceZone): GeofenceZone = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val current = readZones()
            val nextId = (current.maxOfOrNull { it.id } ?: 0L) + 1L
            val saved = zone.copy(id = nextId)
            writeZones(current + saved)
            saved
        }
    }

    override suspend fun remove(id: Long): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val current = readZones()
            val next = current.filter { it.id != id }
            if (next.size == current.size) {
                false
            } else {
                writeZones(next)
                true
            }
        }
    }

    override suspend fun place(key: String): SavedPlace? = withContext(Dispatchers.IO) {
        synchronized(lock) { readPlaces()[key] }
    }

    override suspend fun savePlace(place: SavedPlace): SavedPlace = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val next = LinkedHashMap(readPlaces())
            next[place.key] = place
            writePlaces(next)
            place
        }
    }

    private fun readZones(): List<GeofenceZone> {
        val raw = prefs.getString(KEY_ZONES, null) ?: return emptyList()
        val items = Json.parseOrNull(raw)?.asArr()?.items ?: return emptyList()
        val zones = mutableListOf<GeofenceZone>()
        for (item in items) {
            val id = item.getLong("id") ?: continue
            val placeKey = item.getString("placeKey") ?: continue
            val title = item.getString("title") ?: continue
            val latitude = item.get("latitude")?.asNum() ?: continue
            val longitude = item.get("longitude")?.asNum() ?: continue
            val radius = item.get("radiusMeters")?.asNum()?.toFloat() ?: DEFAULT_RADIUS_METERS
            val text = item.getString("text") ?: continue
            val transition = GeofenceTransition.byKey(item.getString("transition")) ?: continue
            val createdAt = item.getLong("createdAtMillis") ?: 0L
            zones += GeofenceZone(id, placeKey, title, latitude, longitude, radius, text, transition, createdAt)
        }
        return zones
    }

    private fun writeZones(zones: List<GeofenceZone>) {
        val array = Json.arr(
            zones.map { zone ->
                Json.obj(
                    "id" to Json.num(zone.id),
                    "placeKey" to Json.str(zone.placeKey),
                    "title" to Json.str(zone.title),
                    "latitude" to Json.num(zone.latitude),
                    "longitude" to Json.num(zone.longitude),
                    "radiusMeters" to Json.num(zone.radiusMeters.toDouble()),
                    "text" to Json.str(zone.text),
                    "transition" to Json.str(zone.transition.key),
                    "createdAtMillis" to Json.num(zone.createdAtMillis),
                )
            },
        )
        prefs.edit().putString(KEY_ZONES, Json.write(array)).commit()
    }

    private fun readPlaces(): Map<String, SavedPlace> {
        val raw = prefs.getString(KEY_PLACES, null) ?: return emptyMap()
        val obj = Json.parseOrNull(raw)?.asObj() ?: return emptyMap()
        val places = LinkedHashMap<String, SavedPlace>()
        for ((key, value) in obj.entries) {
            val latitude = value.get("latitude")?.asNum() ?: continue
            val longitude = value.get("longitude")?.asNum() ?: continue
            val savedAt = value.getLong("savedAtMillis") ?: 0L
            places[key] = SavedPlace(key, latitude, longitude, savedAt)
        }
        return places
    }

    private fun writePlaces(places: Map<String, SavedPlace>) {
        val entries = LinkedHashMap<String, JsonValue>()
        for ((key, place) in places) {
            entries[key] = Json.obj(
                "latitude" to Json.num(place.latitude),
                "longitude" to Json.num(place.longitude),
                "savedAtMillis" to Json.num(place.savedAtMillis),
            )
        }
        prefs.edit().putString(KEY_PLACES, Json.write(JsonValue.Obj(entries))).commit()
    }

    private companion object {
        const val PREFS_NAME = "jarvis_geofence"
        const val KEY_ZONES = "zones"
        const val KEY_PLACES = "places"
        const val DEFAULT_RADIUS_METERS = 150f
    }
}
