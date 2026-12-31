package net.jarvis.agent.tools.local.android

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import net.jarvis.agent.tools.local.NotificationAction
import net.jarvis.agent.tools.local.NotificationActions
import net.jarvis.agent.tools.local.NotificationKind
import net.jarvis.agent.tools.local.NotificationTap
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Звонок будильника (блок 17): foreground-служба играет системный сигнал
 * будильника (USAGE_ALARM) по кругу, пока владелец не нажмёт «Отключить»
 * или «Отложить 10 мин». Уведомление полноэкранное — как у системного
 * будильника; служба и экран работают и до разблокировки телефона.
 */
class AlarmRingService : Service() {

    private var player: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureRingChannel(getSystemService(NotificationManager::class.java))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val recordId = intent?.getLongExtra(EXTRA_ID, -1L) ?: -1L
        if (recordId < 0L) {
            stopSelf()
            return START_NOT_STICKY
        }
        val label = intent?.getStringExtra(EXTRA_TEXT).orEmpty()
        val notificationId = NotificationActions.notificationId(
            NotificationKind.ALARM,
            recordId,
            NotificationKind.ALARM.title,
            label,
        )
        startForeground(notificationId, buildNotification(recordId, label, notificationId))
        startRinging()
        return START_REDELIVER_INTENT
    }

    override fun onDestroy() {
        releasePlayer()
        stopForeground(STOP_FOREGROUND_REMOVE)
        sendBroadcast(Intent(ACTION_RING_STOPPED).setPackage(packageName))
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(recordId: Long, label: String, notificationId: Int): Notification {
        val open = Intent(this, AlarmRingActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_ID, recordId)
            putExtra(EXTRA_TEXT, label)
            putExtra(NotificationActions.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val fullScreen = PendingIntent.getActivity(this, notificationId, open, flags)
        val disableTap = NotificationTap(NotificationAction.ALARM_DISABLE, recordId, notificationId)
        val disable = PendingIntent.getBroadcast(
            this,
            NotificationActions.requestCode(NotificationAction.ALARM_DISABLE, recordId),
            NotificationHelper.actionIntent(this, disableTap),
            flags,
        )
        return Notification.Builder(this, NotificationHelper.RING_CHANNEL_ID)
            .setContentTitle(NotificationKind.ALARM.title)
            .setContentText(label.ifBlank { "Пора вставать" })
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(fullScreen)
            .setFullScreenIntent(fullScreen, true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_lock_idle_alarm),
                    NotificationAction.ALARM_DISABLE.label,
                    disable,
                ).build(),
            )
            .build()
    }

    private fun startRinging() {
        if (player != null) return
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        for (type in listOf(RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_RINGTONE)) {
            val uri = try {
                RingtoneManager.getDefaultUri(type)
            } catch (e: Exception) {
                null
            } ?: continue
            val candidate = MediaPlayer()
            try {
                candidate.setAudioAttributes(attributes)
                candidate.setDataSource(this, uri)
                candidate.isLooping = true
                candidate.prepare()
                candidate.start()
                player = candidate
                break
            } catch (e: Exception) {
                runCatching { candidate.release() }
            }
        }
        if (player != null) acquireWakeLock()
    }

    private fun acquireWakeLock() {
        try {
            val manager = getSystemService(PowerManager::class.java)
            val lock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:alarm-ring")
            lock.setReferenceCounted(false)
            lock.acquire(60 * 60 * 1000L)
            wakeLock = lock
        } catch (e: Exception) {
            // без wakelock сигнал всё равно играет
        }
    }

    private fun releasePlayer() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        runCatching { wakeLock?.release() }
        wakeLock = null
    }

    companion object {
        const val ACTION_STOP = "net.jarvis.agent.action.ALARM_RING_STOP"
        const val ACTION_RING = "net.jarvis.agent.action.ALARM_RING"
        const val ACTION_RING_STOPPED = "net.jarvis.agent.action.ALARM_RING_STOPPED"
        const val EXTRA_ID = NotificationActions.EXTRA_ID
        const val EXTRA_TEXT = SystemAlarmScheduler.EXTRA_TEXT

        fun start(context: Context, recordId: Long, label: String) {
            val intent = Intent(context, AlarmRingService::class.java).apply {
                action = ACTION_RING
                putExtra(EXTRA_ID, recordId)
                putExtra(EXTRA_TEXT, label)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, AlarmRingService::class.java)) }
        }
    }
}

/**
 * Экран звонящего будильника поверх блокировки: время, подпись и кнопки
 * «Отключить» / «Отложить 10 мин». Без сторонних библиотек и ресурсов —
 * классические View собираются в коде.
 */
class AlarmRingActivity : Activity() {

    private var recordId: Long = -1L
    private var notificationId: Int = 0

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AlarmRingService.ACTION_RING_STOPPED) finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        recordId = intent.getLongExtra(AlarmRingService.EXTRA_ID, -1L)
        notificationId = intent.getIntExtra(NotificationActions.EXTRA_NOTIFICATION_ID, 0)
        val label = intent.getStringExtra(AlarmRingService.EXTRA_TEXT).orEmpty()

        val pad = (resources.displayMetrics.density * 24).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(16, 16, 20))
            setPadding(pad, pad, pad, pad)
        }
        root.addView(TextView(this).apply {
            text = "Будильник"
            setTextColor(Color.WHITE)
            textSize = 22f
        })
        root.addView(TextView(this).apply {
            text = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
            setTextColor(Color.WHITE)
            textSize = 64f
            setTypeface(typeface, Typeface.BOLD)
        })
        if (label.isNotBlank()) {
            root.addView(TextView(this).apply {
                text = label
                setTextColor(Color.LTGRAY)
                textSize = 22f
            })
        }
        root.addView(
            Button(this).apply {
                text = NotificationAction.ALARM_DISABLE.label
                textSize = 22f
                setOnClickListener { sendAction(NotificationAction.ALARM_DISABLE) }
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = pad },
        )
        root.addView(
            Button(this).apply {
                text = NotificationAction.ALARM_SNOOZE.label
                textSize = 20f
                setOnClickListener { sendAction(NotificationAction.ALARM_SNOOZE) }
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = pad / 2 },
        )
        setContentView(root)
        registerStopReceiver()
    }

    private fun sendAction(action: NotificationAction) {
        sendBroadcast(
            Intent(this, NotificationActionReceiver::class.java).apply {
                this.action = action.wire
                putExtra(NotificationActions.EXTRA_ID, recordId)
                putExtra(NotificationActions.EXTRA_NOTIFICATION_ID, notificationId)
            },
        )
        finish()
    }

    private fun registerStopReceiver() {
        val filter = IntentFilter(AlarmRingService.ACTION_RING_STOPPED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stopReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(stopReceiver, filter)
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(stopReceiver) }
        super.onDestroy()
    }
}
