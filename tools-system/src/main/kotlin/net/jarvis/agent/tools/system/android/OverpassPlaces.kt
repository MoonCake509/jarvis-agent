package net.jarvis.agent.tools.system.android

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.core.Json
import net.jarvis.agent.tools.system.LocationProvider
import net.jarvis.agent.tools.system.LocationResult
import net.jarvis.agent.tools.system.PlaceItem
import net.jarvis.agent.tools.system.PlacesResult
import net.jarvis.agent.tools.system.PlacesService
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Ближайшие банкоматы по открытым данным OpenStreetMap через Overpass API.
 * Ключ не нужен, ответ разбирается core.Json. Расстояние считается по
 * координатам по прямой — пешком оно чуть больше.
 */
class OverpassPlaces(
    context: Context,
    private val location: LocationProvider,
    private val endpoint: String = DEFAULT_ENDPOINT,
) : PlacesService {

    private val appContext = context.applicationContext

    override suspend fun nearestAtms(limit: Int): PlacesResult = nearestAround("amenity=atm", "банкомат", limit)

    override suspend fun nearest(kind: String, limit: Int): PlacesResult {
        val (tag, fallbackName) = when (kind) {
            "cafe" -> "amenity=cafe" to "кафе"
            "fuel" -> "amenity=fuel" to "заправка"
            "charging" -> "amenity=charging_station" to "зарядная станция"
            else -> return PlacesResult.Failed("неизвестный вид места")
        }
        return nearestAround(tag, fallbackName, limit)
    }

    private suspend fun nearestAround(tag: String, fallbackName: String, limit: Int): PlacesResult = withContext(Dispatchers.IO) {
        val current = location.current()
        if (current !is LocationResult.Fix) {
            return@withContext when (current) {
                LocationResult.NoPermission -> PlacesResult.NoPermission
                LocationResult.Unavailable -> PlacesResult.NoLocation
                else -> PlacesResult.Failed("не удалось определить место")
            }
        }
        if (!online()) return@withContext PlacesResult.Offline
        val fix = current.fix
        val wanted = limit.coerceIn(1, 20)
        val query = "[out:json][timeout:15];node[" + tag + "](around:" + RADIUS_METERS + "," +
            fix.latitude + "," + fix.longitude + ");out " + wanted + ";"
        val body = try {
            post(query)
        } catch (e: UnknownHostException) {
            return@withContext PlacesResult.Offline
        } catch (e: Exception) {
            return@withContext PlacesResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        val elements = Json.parseOrNull(body)?.getArray("elements")
            ?: return@withContext PlacesResult.Failed("непонятный ответ сервиса")
        val places = elements.mapNotNull { element ->
            val latitude = element.get("lat")?.asNum() ?: return@mapNotNull null
            val longitude = element.get("lon")?.asNum() ?: return@mapNotNull null
            val name = element.get("tags")?.getString("name")?.takeIf { it.isNotBlank() } ?: fallbackName
            PlaceItem(
                name = name,
                distanceMeters = distanceMeters(fix.latitude, fix.longitude, latitude, longitude),
                latitude = latitude,
                longitude = longitude,
            )
        }.sortedBy { it.distanceMeters }.take(wanted)
        if (places.isEmpty()) PlacesResult.NothingFound else PlacesResult.Found(places)
    }

    private fun post(query: String): String {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            readTimeout = READ_TIMEOUT_MILLIS
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        }
        try {
            val payload = ("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { stream -> stream.write(payload) }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("сервис ответил кодом " + code)
            return connection.inputStream.bufferedReader().use { reader -> reader.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun online(): Boolean = try {
        appContext.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null
    } catch (e: Exception) {
        true
    }

    private fun distanceMeters(fromLatitude: Double, fromLongitude: Double, toLatitude: Double, toLongitude: Double): Int {
        val dLatitude = Math.toRadians(toLatitude - fromLatitude)
        val dLongitude = Math.toRadians(toLongitude - fromLongitude)
        val a = sin(dLatitude / 2) * sin(dLatitude / 2) +
            cos(Math.toRadians(fromLatitude)) * cos(Math.toRadians(toLatitude)) *
            sin(dLongitude / 2) * sin(dLongitude / 2)
        return (2 * EARTH_RADIUS_METERS * atan2(sqrt(a), sqrt(1 - a))).roundToInt()
    }

    private companion object {
        const val DEFAULT_ENDPOINT = "https://overpass-api.de/api/interpreter"
        const val RADIUS_METERS = 1_500
        const val EARTH_RADIUS_METERS = 6_371_000.0
        const val CONNECT_TIMEOUT_MILLIS = 8_000
        const val READ_TIMEOUT_MILLIS = 15_000
    }
}
