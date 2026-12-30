package net.jarvis.agent.tools.system.android

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.core.Json
import net.jarvis.agent.tools.system.LocationProvider
import net.jarvis.agent.tools.system.LocationResult
import net.jarvis.agent.tools.system.WeatherDay
import net.jarvis.agent.tools.system.WeatherResult
import net.jarvis.agent.tools.system.WeatherService
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

/**
 * Погода через open-meteo: без ключа и без регистрации.
 * Город ищется геокодером сервиса, координаты по умолчанию — от провайдера
 * геолокации. Ответ разбирается core.Json, сеть — HttpURLConnection.
 */
class OpenMeteoWeather(
    context: Context,
    private val location: LocationProvider,
) : WeatherService {

    private val appContext = context.applicationContext

    override suspend fun forecast(city: String?, dayOffset: Int): WeatherResult = withContext(Dispatchers.IO) {
        if (!online()) return@withContext WeatherResult.Offline
        val name: String
        val latitude: Double
        val longitude: Double
        if (city.isNullOrBlank()) {
            val result = location.current()
            if (result !is LocationResult.Fix) return@withContext WeatherResult.NoLocation
            name = ""
            latitude = result.fix.latitude
            longitude = result.fix.longitude
        } else {
            val query = city.trim()
            val found = try {
                geocode(query)
            } catch (e: Exception) {
                return@withContext failed(e)
            }
            if (found == null) return@withContext WeatherResult.UnknownCity(query)
            name = found.first
            latitude = found.second
            longitude = found.third
        }
        val index = dayOffset.coerceIn(0, MAX_OFFSET)
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=" + latitude + "&longitude=" + longitude +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,wind_speed_10m_max" +
            "&timezone=auto&forecast_days=" + (MAX_OFFSET + 1)
        val body = try {
            get(url)
        } catch (e: Exception) {
            return@withContext failed(e)
        }
        val daily = Json.parseOrNull(body)?.get("daily")
            ?: return@withContext WeatherResult.Failed("непонятный ответ сервиса погоды")
        val codes = daily.getArray("weather_code")
        val maxima = daily.getArray("temperature_2m_max")
        val minima = daily.getArray("temperature_2m_min")
        val rain = daily.getArray("precipitation_sum")
        val wind = daily.getArray("wind_speed_10m_max")
        if (codes == null || maxima == null || minima == null || rain == null || wind == null || index >= codes.size) {
            return@withContext WeatherResult.Failed("в ответе нет данных на этот день")
        }
        WeatherResult.Forecast(
            city = name,
            day = WeatherDay(
                temperatureMaxC = maxima[index].asNum() ?: 0.0,
                temperatureMinC = minima[index].asNum() ?: 0.0,
                precipitationMm = rain[index].asNum() ?: 0.0,
                windKmh = wind[index].asNum() ?: 0.0,
                code = codes[index].asNum()?.toInt() ?: -1,
            ),
        )
    }

    /** Название, широта и долгота города; null — сервис города не знает. */
    private fun geocode(city: String): Triple<String, Double, Double>? {
        val url = "https://geocoding-api.open-meteo.com/v1/search" +
            "?name=" + URLEncoder.encode(city, "UTF-8") + "&count=1&language=ru&format=json"
        val results = Json.parseOrNull(get(url))?.getArray("results") ?: return null
        val first = results.firstOrNull() ?: return null
        val latitude = first.get("latitude")?.asNum() ?: return null
        val longitude = first.get("longitude")?.asNum() ?: return null
        return Triple(first.getString("name") ?: city, latitude, longitude)
    }

    private fun get(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            readTimeout = READ_TIMEOUT_MILLIS
            requestMethod = "GET"
        }
        try {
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

    private fun failed(error: Throwable): WeatherResult =
        if (error is UnknownHostException) {
            WeatherResult.Offline
        } else {
            WeatherResult.Failed(error.message ?: error.javaClass.simpleName)
        }

    private companion object {
        const val MAX_OFFSET = 2
        const val CONNECT_TIMEOUT_MILLIS = 8_000
        const val READ_TIMEOUT_MILLIS = 10_000
    }
}
