package net.jarvis.agent.proactive

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import net.jarvis.agent.JarvisApp

/** Проактивные уведомления: раз в час проверяет, не пора ли показать сводку. */
class ProactiveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as? JarvisApp)?.container ?: return Result.failure()
        return try {
            container.proactive.runOnce()
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
