package net.jarvis.agent.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.quicksettings.TileService

/**
 * Связка чистой логики MicWidgetLogic с Android: сохраняет снимок состояния,
 * перерисовывает виджет через AppWidgetManager и ставит/снимает страховочный таймаут.
 * Вызывается из VoiceCaptureActivity (старт, отказ, завершение) и MicWidgetProvider (onUpdate, таймаут).
 *
 * Возврат в обычный цвет по дедлайну делают двое: Handler живого процесса (точные 1,5 с
 * красной вспышки и 25 с «слушаю») и AlarmManager — страховка, если процесс успели убить.
 */
object MicWidgetController {
    private const val PREFS_NAME = "mic_widget_state"
    private const val KEY_STATE = "state"
    private const val KEY_DEADLINE = "deadline_millis"
    private const val REQUEST_CODE_SAFETY_TIMEOUT = 4203
    const val ACTION_SAFETY_TIMEOUT = "net.jarvis.agent.action.WIDGET_MIC_SAFETY_TIMEOUT"

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private val timeoutRunnable = Runnable {
        appContext?.let { onSafetyTimeout(it) }
    }

    /** Нажатие: акцентная плитка «слушаю» и страховочный таймаут. */
    fun showListening(context: Context) {
        applySnapshot(context, MicWidgetLogic.onTap(now()))
    }

    /** Отказ до записи (нет разрешения, микрофон запрещён ОС, нет распознавания): красная вспышка. */
    fun showError(context: Context) {
        applySnapshot(context, MicWidgetLogic.onCaptureBlocked(now()))
    }

    /** Захват завершён (ответ, таймаут, activity закрылась): обычный цвет. */
    fun showIdle(context: Context) {
        applySnapshot(context, MicWidgetLogic.onCaptureFinished())
    }

    /** onUpdate/onEnabled: после перезагрузки и обновления виджет всегда обычный. */
    fun resetOnUpdate(context: Context) {
        applySnapshot(context, MicWidgetLogic.onUpdate())
    }

    /** Сработал страховочный таймаут: вернуть обычный цвет, если дедлайн прошёл, иначе переставить таймер. */
    fun onSafetyTimeout(context: Context) {
        val current = read(context)
        val next = MicWidgetLogic.onSafetyTimeout(current, now())
        if (next == current) {
            if (next.state != MicWidgetState.IDLE) scheduleTimeout(context, next.deadlineMillis)
            return
        }
        applySnapshot(context, next)
    }

    /** Виджет убрали с домашнего экрана: снять таймер и забыть состояние. */
    fun onDisabled(context: Context) {
        cancelTimeout(context)
        write(context, MicWidgetSnapshot.IDLE)
    }

    /** Текущий сохранённый снимок состояния. */
    fun read(context: Context): MicWidgetSnapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_STATE, MicWidgetState.IDLE.name) ?: MicWidgetState.IDLE.name
        val state = runCatching { MicWidgetState.valueOf(raw) }.getOrDefault(MicWidgetState.IDLE)
        if (state == MicWidgetState.IDLE) return MicWidgetSnapshot.IDLE
        return MicWidgetSnapshot(state, prefs.getLong(KEY_DEADLINE, MicWidgetSnapshot.NO_DEADLINE))
    }

    private fun write(context: Context, snapshot: MicWidgetSnapshot) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_STATE, snapshot.state.name)
            .putLong(KEY_DEADLINE, snapshot.deadlineMillis)
            .apply()
    }

    private fun applySnapshot(context: Context, snapshot: MicWidgetSnapshot) {
        val app = context.applicationContext
        appContext = app
        write(app, snapshot)
        if (snapshot.state == MicWidgetState.IDLE) {
            cancelTimeout(app)
        } else {
            scheduleTimeout(app, snapshot.deadlineMillis)
        }
        val manager = AppWidgetManager.getInstance(app) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(app, MicWidgetProvider::class.java))
        if (ids.isEmpty()) return
        val views = MicWidgetViews.build(app, snapshot.state)
        ids.forEach { id -> manager.updateAppWidget(id, views) }
        // Плитка быстрых настроек показывает то же состояние (блок 18).
        runCatching {
            TileService.requestListeningState(app, ComponentName(app, JarvisTileService::class.java))
        }
    }

    private fun scheduleTimeout(context: Context, deadlineMillis: Long) {
        handler.removeCallbacks(timeoutRunnable)
        val delay = deadlineMillis - now()
        if (delay > 0) handler.postDelayed(timeoutRunnable, delay)
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val operation = timeoutPendingIntent(context)
        val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
        try {
            if (exactAllowed) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadlineMillis, operation)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadlineMillis, operation)
            }
        } catch (e: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadlineMillis, operation)
        }
    }

    private fun cancelTimeout(context: Context) {
        handler.removeCallbacks(timeoutRunnable)
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        alarms.cancel(timeoutPendingIntent(context))
    }

    private fun timeoutPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MicWidgetProvider::class.java).setAction(ACTION_SAFETY_TIMEOUT)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_SAFETY_TIMEOUT,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun now(): Long = SystemClock.elapsedRealtime()
}
