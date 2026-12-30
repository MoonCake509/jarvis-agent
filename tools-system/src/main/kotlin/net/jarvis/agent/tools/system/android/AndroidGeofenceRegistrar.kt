package net.jarvis.agent.tools.system.android

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import net.jarvis.agent.tools.system.GeofenceRegistrar
import net.jarvis.agent.tools.system.GeofenceRegistration
import net.jarvis.agent.tools.system.GeofenceZone

/**
 * Геозоны через LocationManager.addProximityAlert: одна зона — один
 * PendingIntent на GeofenceAlertReceiver с явным Intent на свой пакет.
 * Для регистрации нужны точная геолокация и геолокация в фоне.
 */
class AndroidGeofenceRegistrar(context: Context) : GeofenceRegistrar {

    private val appContext = context.applicationContext
    private val manager: LocationManager? = appContext.getSystemService(LocationManager::class.java)

    override fun register(zone: GeofenceZone): GeofenceRegistration {
        val locationManager = manager
            ?: return GeofenceRegistration.Unavailable("на телефоне нет службы геолокации")
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            return GeofenceRegistration.NoFineLocation
        }
        if (!granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            return GeofenceRegistration.NoBackgroundLocation
        }
        return try {
            locationManager.addProximityAlert(
                zone.latitude,
                zone.longitude,
                zone.radiusMeters,
                NO_EXPIRATION,
                alertIntent(zone),
            )
            GeofenceRegistration.Registered
        } catch (e: SecurityException) {
            GeofenceRegistration.NoFineLocation
        } catch (e: Exception) {
            GeofenceRegistration.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override fun unregister(zoneId: Long): GeofenceRegistration {
        val locationManager = manager
            ?: return GeofenceRegistration.Unavailable("на телефоне нет службы геолокации")
        return try {
            val intent = Intent(appContext, GeofenceAlertReceiver::class.java)
                .setAction(GeofenceAlertReceiver.ACTION_ALERT)
            val pending = PendingIntent.getBroadcast(
                appContext,
                requestCode(zoneId),
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            if (pending != null) {
                locationManager.removeProximityAlert(pending)
                pending.cancel()
            }
            GeofenceRegistration.Registered
        } catch (e: SecurityException) {
            GeofenceRegistration.Failed("нет разрешения на снятие геозоны")
        } catch (e: Exception) {
            GeofenceRegistration.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Явный Intent на свой пакет: снаружи receiver никто, кроме системы, не дёрнет. */
    private fun alertIntent(zone: GeofenceZone): PendingIntent {
        val intent = Intent(appContext, GeofenceAlertReceiver::class.java)
            .setAction(GeofenceAlertReceiver.ACTION_ALERT)
            .putExtra(GeofenceAlertReceiver.EXTRA_ZONE_ID, zone.id)
            .putExtra(GeofenceAlertReceiver.EXTRA_TITLE, zone.title)
            .putExtra(GeofenceAlertReceiver.EXTRA_TEXT, zone.text)
            .putExtra(GeofenceAlertReceiver.EXTRA_TRANSITION, zone.transition.key)
        return PendingIntent.getBroadcast(
            appContext,
            requestCode(zone.id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun requestCode(zoneId: Long): Int = (zoneId % Int.MAX_VALUE).toInt()

    private fun granted(permission: String): Boolean =
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        /** Срок действия не задан: зона живёт, пока её не снимут. */
        const val NO_EXPIRATION = -1L
    }
}
