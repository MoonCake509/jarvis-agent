package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.system.ParkingMemory
import net.jarvis.agent.tools.system.ParkingResult
import net.jarvis.agent.tools.system.ParkingSpot

/**
 * Последняя известная точка телефона: getLastKnownLocation по всем
 * провайдерам, берётся самая свежая. Своих заметок о парковке агент
 * не ведёт и координат не выдумывает.
 *
 * Если разрешения на геолокацию нет, а провайдеры не ответили — честный
 * ParkingResult.Failed или ParkingResult.Unknown.
 */
class AndroidParkingMemory(context: Context) : ParkingMemory {

    private val appContext = context.applicationContext
    private val manager: LocationManager? = appContext.getSystemService(LocationManager::class.java)

    override suspend fun last(): ParkingResult = withContext(Dispatchers.IO) {
        val locationManager = manager
            ?: return@withContext ParkingResult.Failed("служба геолокации недоступна")
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION) && !granted(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            return@withContext ParkingResult.Failed("нет разрешения на геолокацию")
        }
        try {
            val names = LinkedHashSet<String>()
            names += locationManager.allProviders
            names += FUSED
            var best: Location? = null
            for (name in names) {
                val location = try {
                    locationManager.getLastKnownLocation(name)
                } catch (e: SecurityException) {
                    return@withContext ParkingResult.Failed("нет разрешения на геолокацию")
                } catch (e: Exception) {
                    null
                }
                val current = best
                if (location != null && (current == null || location.time > current.time)) best = location
            }
            val spot = best ?: return@withContext ParkingResult.Unknown
            ParkingResult.Spot(
                ParkingSpot(
                    latitude = spot.latitude,
                    longitude = spot.longitude,
                    timeMillis = spot.time,
                    accuracyMeters = if (spot.hasAccuracy()) spot.accuracy else null,
                ),
            )
        } catch (e: Exception) {
            ParkingResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun granted(permission: String): Boolean =
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        /** Тот же ключ, что и в AndroidLocationProvider: отдельной константы для него нет. */
        const val FUSED = "fused"
    }
}
