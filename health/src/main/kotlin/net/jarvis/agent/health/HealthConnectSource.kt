package net.jarvis.agent.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Данные здоровья из Health Connect (блок 18, пункт 6): шаги, калории, сон и
 * пульс. Без установленного Health Connect и без разрешений отвечает честным
 * отказом и ничего не выдумывает.
 */
class HealthConnectSource(
    context: Context,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val now: () -> Instant = { Instant.now() },
) : HealthSource {

    private val appContext = context.applicationContext

    @Volatile
    private var granted: Set<String>? = null

    /** Установлен ли Health Connect: без обращения к разрешениям. */
    fun installed(): Boolean = HealthConnectClient.getSdkStatus(appContext) == HealthConnectClient.SDK_AVAILABLE

    /** Обновить кэш выданных разрешений. */
    suspend fun refresh() {
        granted = if (installed()) grantedPermissions() else null
    }

    /** Статус для экрана настроек: по последним известным разрешениям. */
    fun cachedStatus(): HealthStatus = when {
        HealthConnectClient.getSdkStatus(appContext) ==
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthStatus.UPDATE_REQUIRED
        !installed() -> HealthStatus.NOT_INSTALLED
        granted?.containsAll(PERMISSIONS) == true -> HealthStatus.READY
        else -> HealthStatus.NO_PERMISSIONS
    }

    override suspend fun status(): HealthStatus = when (HealthConnectClient.getSdkStatus(appContext)) {
        HealthConnectClient.SDK_AVAILABLE -> {
            val permissions = grantedPermissions()
            if (permissions != null && permissions.containsAll(PERMISSIONS)) {
                HealthStatus.READY
            } else {
                HealthStatus.NO_PERMISSIONS
            }
        }
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthStatus.UPDATE_REQUIRED
        else -> HealthStatus.NOT_INSTALLED
    }

    override suspend fun stepsToday(): HealthResult<Long> = read(READ_STEPS) { client ->
        val records = client.readRecords(
            ReadRecordsRequest(recordType = StepsRecord::class, timeRangeFilter = today()),
        ).records
        var total = 0L
        for (record in records) {
            total += record.count
        }
        total
    }

    override suspend fun caloriesToday(): HealthResult<Double> = read(READ_TOTAL_CALORIES_BURNED) { client ->
        val records = client.readRecords(
            ReadRecordsRequest(recordType = TotalCaloriesBurnedRecord::class, timeRangeFilter = today()),
        ).records
        var total = 0.0
        for (record in records) {
            total += record.energy.inKilocalories
        }
        total
    }

    override suspend fun lastSleep(): HealthResult<SleepNight> {
        val result = read(READ_SLEEP) { client ->
            val records = client.readRecords(
                ReadRecordsRequest(
                    recordType = SleepSessionRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(now().minusSeconds(SLEEP_WINDOW_SECONDS), now()),
                ),
            ).records
            val last = records.maxByOrNull { record -> record.endTime } ?: return@read null
            SleepNight(last.startTime.toEpochMilli(), last.endTime.toEpochMilli(), last.title.orEmpty())
        }
        return orMissing(result, "За последние полтора суток сон не записан.")
    }

    override suspend fun heartRateToday(): HealthResult<HeartRateSummary> {
        val result = read(READ_HEART_RATE) { client ->
            val samples = client.readRecords(
                ReadRecordsRequest(recordType = HeartRateRecord::class, timeRangeFilter = today()),
            ).records.flatMap { record -> record.samples }.map { sample -> sample.beatsPerMinute }
            if (samples.isEmpty()) return@read null
            var min = samples[0]
            var max = samples[0]
            var sum = 0L
            for (value in samples) {
                if (value < min) min = value
                if (value > max) max = value
                sum += value
            }
            HeartRateSummary(average = sum / samples.size, min = min, max = max, samples = samples.size)
        }
        return orMissing(result, "За сегодня пульс не измерялся.")
    }

    private suspend fun <T> read(
        permission: String,
        block: suspend (HealthConnectClient) -> T,
    ): HealthResult<T> {
        if (!installed()) return HealthResult.Unavailable
        val client = HealthConnectClient.getOrCreate(appContext)
        val permissions = grantedPermissions()
            ?: return HealthResult.Failed("Не удалось узнать выданные разрешения Health Connect.")
        if (!permissions.contains(permission)) return HealthResult.NotPermitted(permission)
        return try {
            HealthResult.Ok(block(client))
        } catch (e: SecurityException) {
            HealthResult.NotPermitted(permission)
        } catch (e: Exception) {
            HealthResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun grantedPermissions(): Set<String>? = try {
        HealthConnectClient.getOrCreate(appContext).permissionController.getGrantedPermissions()
    } catch (e: Exception) {
        null
    }

    private fun today(): TimeRangeFilter =
        TimeRangeFilter.between(LocalDate.now(zone).atStartOfDay(zone).toInstant(), now())

    private fun <T : Any> orMissing(result: HealthResult<T?>, missing: String): HealthResult<T> = when (result) {
        is HealthResult.Ok -> result.value?.let { HealthResult.Ok(it) } ?: HealthResult.Failed(missing)
        is HealthResult.Unavailable -> HealthResult.Unavailable
        is HealthResult.NotPermitted -> HealthResult.NotPermitted(result.permission)
        is HealthResult.Failed -> HealthResult.Failed(result.reason)
    }

    companion object {
        // Имена разрешений берём из клиента: строковые константы HealthPermission
        // в этой версии библиотеки внутренние.
        private val READ_STEPS: String = HealthPermission.getReadPermission(StepsRecord::class)
        private val READ_TOTAL_CALORIES_BURNED: String =
            HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class)
        private val READ_SLEEP: String = HealthPermission.getReadPermission(SleepSessionRecord::class)
        private val READ_HEART_RATE: String = HealthPermission.getReadPermission(HeartRateRecord::class)

        /** Разрешения, которые просим: шаги, калории, сон и пульс. */
        val PERMISSIONS: Set<String> = setOf(
            READ_STEPS,
            READ_TOTAL_CALORIES_BURNED,
            READ_SLEEP,
            READ_HEART_RATE,
        )

        private const val SLEEP_WINDOW_SECONDS = 36L * 3600L
    }
}
