package net.jarvis.agent.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import net.jarvis.agent.JarvisApp
import net.jarvis.agent.server.ServerFailure
import net.jarvis.agent.settings.AppSettings
import java.util.concurrent.TimeUnit

enum class UpdatePolicy { KEEP, UPDATE }

sealed class SyncDecision {
    object Cancel : SyncDecision()
    data class Enqueue(val intervalMinutes: Int, val policy: UpdatePolicy) : SyncDecision()
}

/**
 * Решение о фоновой синхронизации: чистая функция от настроек и того, что уже
 * применено. Интервал не сбрасывает расписание, если он не менялся: иначе
 * частое открытие приложения откладывало бы обмен.
 */
object SyncPlanner {

    const val WORK_NAME = "jarvis-sync-periodic"

    fun decide(enabled: Boolean, intervalMinutes: Int, appliedBefore: Int?): SyncDecision {
        if (!enabled) return SyncDecision.Cancel
        val minutes = intervalMinutes.coerceIn(
            AppSettings.MIN_SYNC_INTERVAL_MINUTES,
            AppSettings.MAX_SYNC_INTERVAL_MINUTES,
        )
        val policy = if (appliedBefore == minutes) UpdatePolicy.KEEP else UpdatePolicy.UPDATE
        return SyncDecision.Enqueue(minutes, policy)
    }
}

/** Очередь периодической работы: на телефоне — WorkManager, в тестах — двойник. */
interface PeriodicWorkQueue {
    fun enqueue(name: String, intervalMinutes: Long, policy: UpdatePolicy)
    fun cancel(name: String)
}

class WorkManagerPeriodicQueue(
    private val context: Context,
    private val worker: Class<out ListenableWorker>,
    private val networkRequired: Boolean = true,
) : PeriodicWorkQueue {

    override fun enqueue(name: String, intervalMinutes: Long, policy: UpdatePolicy) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (networkRequired) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED)
            .build()
        val request = PeriodicWorkRequest.Builder(worker, intervalMinutes, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        val existing = when (policy) {
            UpdatePolicy.KEEP -> ExistingPeriodicWorkPolicy.KEEP
            UpdatePolicy.UPDATE -> ExistingPeriodicWorkPolicy.UPDATE
        }
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(name, existing, request)
    }

    override fun cancel(name: String) {
        WorkManager.getInstance(context).cancelUniqueWork(name)
    }
}

/**
 * Фоновая синхронизация. Повтор просим только там, где причина может уйти
 * сама: нет связи, таймаут, ошибка сервера 5xx. На 401 и 422 повтор не нужен —
 * до следующего изменения настроек ничего не изменится.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as? JarvisApp)?.container ?: return Result.failure()
        val report = try {
            container.syncEngine.syncNow()
        } catch (e: Exception) {
            return Result.retry()
        }
        val failure = report.failure
        return when {
            report.disabled -> Result.success()
            failure == null -> Result.success()
            failure.retryable() -> Result.retry()
            else -> Result.success()
        }
    }
}

private fun ServerFailure.retryable(): Boolean = when (this) {
    ServerFailure.Timeout -> true
    is ServerFailure.Network -> true
    is ServerFailure.Http -> code >= 500
    ServerFailure.NotConfigured -> false
    ServerFailure.Unauthorized -> false
    is ServerFailure.BadResponse -> false
}
