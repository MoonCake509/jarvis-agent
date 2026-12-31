package net.jarvis.agent.tools.local.android

import android.content.Context
import net.jarvis.agent.tools.local.Alarm
import net.jarvis.agent.tools.local.AlarmCacheCodec

/**
 * Копия расписания будильников в защищённом хранилище устройства (device protected):
 * доступна после перезагрузки до разблокировки, когда база в credential storage
 * ещё закрыта. Копия обновляется вместе с постановкой и отменой будильника.
 */
class DeviceProtectedAlarmCache(context: Context) {

    private val prefs = context.createDeviceProtectedStorageContext()
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(alarm: Alarm) {
        prefs.edit().putString(KEY_PREFIX + alarm.id, AlarmCacheCodec.encode(alarm)).commit()
    }

    fun remove(alarmId: Long) {
        prefs.edit().remove(KEY_PREFIX + alarmId).commit()
    }

    fun alarms(): List<Alarm> =
        prefs.all.entries
            .filter { it.key.startsWith(KEY_PREFIX) }
            .mapNotNull { entry -> (entry.value as? String)?.let(AlarmCacheCodec::decode) }

    private companion object {
        const val PREFS = "jarvis_schedule_cache"
        const val KEY_PREFIX = "alarm_"
    }
}
