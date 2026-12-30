package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.CancellationSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.jarvis.agent.tools.system.LaunchResult
import net.jarvis.agent.tools.system.LocationFix
import net.jarvis.agent.tools.system.LocationProvider
import net.jarvis.agent.tools.system.LocationResult
import net.jarvis.agent.tools.system.Navigator
import kotlin.coroutines.resume

/**
 * «Где я»: свежая точка от провайдера, а если он не ответил — последняя
 * известная. Разрешение проверяется до обращения к сервису, поэтому
 * отказ отвечает честно, а не падает.
 */
class AndroidLocationProvider(context: Context) : LocationProvider {

    private val appContext = context.applicationContext
    private val manager: LocationManager? = appContext.getSystemService(LocationManager::class.java)

    override suspend fun current(): LocationResult = withContext(Dispatchers.IO) {
        val locationManager = manager ?: return@withContext LocationResult.Unavailable
        if (!granted()) return@withContext LocationResult.NoPermission
        val provider = provider(locationManager) ?: return@withContext LocationResult.Unavailable
        val fresh = try {
            withTimeoutOrNull(TIMEOUT_MILLIS) { awaitFix(locationManager, provider) }
        } catch (e: SecurityException) {
            return@withContext LocationResult.NoPermission
        } catch (e: Exception) {
            null
        }
        val location = fresh ?: lastKnown(locationManager)
            ?: return@withContext LocationResult.Unavailable
        LocationResult.Fix(LocationFix(location.latitude, location.longitude, location.accuracy))
    }

    private suspend fun awaitFix(locationManager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                locationManager.getCurrentLocation(provider, signal, appContext.mainExecutor) { location ->
                    if (continuation.isActive) continuation.resume(location)
                }
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }

    private fun provider(locationManager: LocationManager): String? {
        val candidates = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, FUSED)
        return candidates.firstOrNull { name ->
            try {
                locationManager.isProviderEnabled(name)
            } catch (e: Exception) {
                false
            }
        }
    }

    private fun lastKnown(locationManager: LocationManager): Location? {
        var best: Location? = null
        for (name in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, FUSED)) {
            val location = try {
                locationManager.getLastKnownLocation(name)
            } catch (e: Exception) {
                null
            }
            val current = best
            if (location != null && (current == null || location.time > current.time)) best = location
        }
        return best
    }

    private fun granted(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            appContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val TIMEOUT_MILLIS = 8_000L
        const val FUSED = "fused"
    }
}

/**
 * Маршрут домой: адрес дома агент не хранит, поэтому открывает карты
 * с запросом «домой» и честно говорит, что маршрут строит владелец.
 */
class AndroidNavigator(context: Context) : Navigator {

    private val appContext = context.applicationContext

    override fun routeHome(): LaunchResult {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode("домой")))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            LaunchResult.Manual("адрес дома не задан")
        } catch (e: Exception) {
            LaunchResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override fun route(latitude: Double, longitude: Double, mode: String): LaunchResult {
        val coords = latitude.toString() + "," + longitude.toString()
        val primary = if (mode == MODE_TRANSIT) {
            Uri.parse("https://www.google.com/maps/dir/?api=1&destination=" + coords + "&travelmode=transit")
        } else {
            Uri.parse("google.navigation:q=" + coords + "&mode=d")
        }
        val fallback = Uri.parse("geo:" + coords + "?q=" + coords)
        var lastError: String? = null
        for (uri in listOf(primary, fallback)) {
            try {
                appContext.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return LaunchResult.Opened
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
        return LaunchResult.Failed(lastError ?: "навигатор недоступен")
    }

    private companion object {
        const val MODE_TRANSIT = "transit"
    }
}
