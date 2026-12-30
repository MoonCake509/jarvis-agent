package net.jarvis.agent.tools.a11y.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.jarvis.agent.tools.a11y.RecordResult
import net.jarvis.agent.tools.a11y.ScreenRecorder
import net.jarvis.agent.tools.a11y.StopResult
import java.io.File
import kotlin.coroutines.resume

/**
 * Согласие системы на запись экрана. Диалог показывается из окна приложения:
 * ни служба, ни инструмент показать его не могут.
 */
object ProjectionHub {

    @Volatile
    var projection: MediaProjection? = null
        private set

    /** Окно приложения ставит сюда показ системного диалога. */
    @Volatile
    var consentRequester: ((onResult: (Boolean) -> Unit) -> Unit)? = null

    fun store(projection: MediaProjection) {
        this.projection = projection
    }

    fun hasToken(): Boolean = projection != null

    fun clear() {
        try {
            projection?.stop()
        } catch (e: Exception) {
            // проекция уже остановлена системой
        }
        projection = null
    }
}

/**
 * Запись экрана: MediaProjection → виртуальный дисплей → H.264 → mp4
 * в приватной папке приложения. Без согласия владельца запись не начинается,
 * и инструмент говорит об этом прямо.
 */
class MediaProjectionRecorder(context: Context) : ScreenRecorder {

    private val appContext = context.applicationContext

    private var encoder: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var display: VirtualDisplay? = null
    private var drain: Drain? = null
    private var file: File? = null
    private var startedAtMillis = 0L

    @Volatile
    private var recording = false

    override fun isRecording(): Boolean = recording

    override suspend fun start(): RecordResult = withContext(Dispatchers.IO) {
        if (recording) return@withContext RecordResult.AlreadyRecording
        if (!ProjectionHub.hasToken()) {
            val requester = ProjectionHub.consentRequester
                ?: return@withContext RecordResult.NeedsConsent
            val granted = withTimeoutOrNull(CONSENT_TIMEOUT_MILLIS) { awaitConsent(requester) } ?: false
            if (!granted || !ProjectionHub.hasToken()) return@withContext RecordResult.NeedsConsent
        }
        val projection = ProjectionHub.projection ?: return@withContext RecordResult.NeedsConsent
        try {
            startService()
            val metrics = appContext.resources.displayMetrics
            val width = metrics.widthPixels - metrics.widthPixels % 2
            val height = metrics.heightPixels - metrics.heightPixels % 2
            val target = File(directory(), "jarvis-" + System.currentTimeMillis() + ".mp4")
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            val output = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            projection.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        recording = false
                    }
                },
                Handler(Looper.getMainLooper()),
            )
            val virtual = projection.createVirtualDisplay(
                "jarvis-screen",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                null,
            )
            val worker = Drain(codec, output)
            worker.start()
            encoder = codec
            muxer = output
            display = virtual
            drain = worker
            file = target
            startedAtMillis = System.currentTimeMillis()
            recording = true
            RecordResult.Started
        } catch (e: Exception) {
            release()
            RecordResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun stop(): StopResult = withContext(Dispatchers.IO) {
        if (!recording) return@withContext StopResult.NotRecording
        recording = false
        val duration = System.currentTimeMillis() - startedAtMillis
        val target = file
        try {
            try {
                encoder?.signalEndOfInputStream()
            } catch (e: Exception) {
                // кодек уже остановлен
            }
            drain?.join(JOIN_MILLIS)
            release()
            stopService()
            ProjectionHub.clear()
            if (target == null || !target.exists()) {
                return@withContext StopResult.Failed("файл записи не найден")
            }
            StopResult.Saved(target.absolutePath, duration, target.length())
        } catch (e: Exception) {
            release()
            StopResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun awaitConsent(requester: ((onResult: (Boolean) -> Unit) -> Unit)): Boolean =
        suspendCancellableCoroutine { continuation ->
            try {
                requester { granted ->
                    if (continuation.isActive) continuation.resume(granted)
                }
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resume(false)
            }
        }

    private fun release() {
        try {
            display?.release()
        } catch (e: Exception) {
            // дисплей уже освобождён
        }
        try {
            encoder?.stop()
        } catch (e: Exception) {
            // кодек не запускался или уже остановлен
        }
        try {
            encoder?.release()
        } catch (e: Exception) {
            // см. выше
        }
        try {
            muxer?.stop()
        } catch (e: Exception) {
            // муксер не запускался
        }
        try {
            muxer?.release()
        } catch (e: Exception) {
            // см. выше
        }
        display = null
        encoder = null
        muxer = null
        drain = null
    }

    private fun startService() {
        try {
            appContext.startForegroundService(Intent(appContext, ProjectionService::class.java))
        } catch (e: Exception) {
            // на старых версиях служба переднего плана не обязательна
        }
    }

    private fun stopService() {
        try {
            appContext.stopService(Intent(appContext, ProjectionService::class.java))
        } catch (e: Exception) {
            // служба уже остановлена
        }
    }

    private fun directory(): File {
        val directory = File(appContext.filesDir, "recordings")
        if (!directory.exists()) directory.mkdirs()
        return directory
    }

    /** Поток, который забирает кадры у кодека и пишет их в файл. */
    private class Drain(
        private val codec: MediaCodec,
        private val muxer: MediaMuxer,
    ) : Thread("jarvis-screen-record") {

        private var track = -1

        override fun run() {
            val info = MediaCodec.BufferInfo()
            try {
                while (true) {
                    val status = codec.dequeueOutputBuffer(info, TIMEOUT_MICROS)
                    when {
                        status == MediaCodec.INFO_TRY_AGAIN_LATER -> continue
                        status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                        }
                        status >= 0 -> {
                            val buffer = codec.getOutputBuffer(status)
                            if (buffer != null && info.size > 0 && track >= 0) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                muxer.writeSampleData(track, buffer, info)
                            }
                            codec.releaseOutputBuffer(status, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        }
                    }
                }
            } catch (e: Exception) {
                // файл останется незавершённым; инструмент проверит его размер
            }
        }

        private companion object {
            const val TIMEOUT_MICROS = 10_000L
        }
    }

    private companion object {
        const val BIT_RATE = 6_000_000
        const val FRAME_RATE = 30
        const val CONSENT_TIMEOUT_MILLIS = 60_000L
        const val JOIN_MILLIS = 5_000L
    }
}

/** Служба переднего плана: с Android 14 без неё запись экрана не начинается. */
class ProjectionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager?.getNotificationChannel(CHANNEL_ID) == null) {
                manager?.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Запись экрана", NotificationManager.IMPORTANCE_LOW),
                )
            }
            val notification = Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Jarvis")
                .setContentText("Идёт запись экрана")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .build()
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } catch (e: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private companion object {
        const val CHANNEL_ID = "jarvis_recording"
        const val NOTIFICATION_ID = 4103
    }
}
