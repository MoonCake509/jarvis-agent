package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.system.CameraPort
import net.jarvis.agent.tools.system.CameraResult
import net.jarvis.agent.tools.system.VideoResult
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Снимок через Camera2: открыть камеру, подготовить сеанс, снять кадр
 * в ImageReader и сохранить JPEG в приватную папку приложения.
 * Окно приложения для этого не нужно: снимок делается без участия владельца.
 */
class AndroidCamera(context: Context) : CameraPort {

    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    override suspend fun shoot(selfie: Boolean): CameraResult = withContext(Dispatchers.IO) {
        if (appContext.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return@withContext CameraResult.NeedsPermission(Manifest.permission.CAMERA)
        }
        val manager = appContext.getSystemService(CameraManager::class.java)
            ?: return@withContext CameraResult.Failed("камера недоступна")
        val cameraId = pickCamera(manager, selfie)
            ?: return@withContext CameraResult.Failed("нет подходящей камеры")
        val size = pickSize(manager, cameraId)
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 1)
        var camera: CameraDevice? = null
        var session: CameraCaptureSession? = null
        try {
            val opened = CountDownLatch(1)
            manager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        camera = device
                        opened.countDown()
                    }

                    override fun onDisconnected(device: CameraDevice) {
                        device.close()
                        camera = null
                        opened.countDown()
                    }

                    override fun onError(device: CameraDevice, error: Int) {
                        device.close()
                        camera = null
                        opened.countDown()
                    }
                },
                handler,
            )
            if (!opened.await(OPEN_TIMEOUT_SECONDS, TimeUnit.SECONDS) || camera == null) {
                return@withContext CameraResult.Failed("камера не открылась")
            }
            val device = camera ?: return@withContext CameraResult.Failed("камера не открылась")

            val configured = CountDownLatch(1)
            val configuration = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                listOf(OutputConfiguration(reader.surface)),
                appContext.mainExecutor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(configuredSession: CameraCaptureSession) {
                        session = configuredSession
                        configured.countDown()
                    }

                    override fun onConfigureFailed(configuredSession: CameraCaptureSession) {
                        configured.countDown()
                    }
                },
            )
            device.createCaptureSession(configuration)
            if (!configured.await(OPEN_TIMEOUT_SECONDS, TimeUnit.SECONDS) || session == null) {
                return@withContext CameraResult.Failed("не удалось подготовить камеру")
            }
            val active = session ?: return@withContext CameraResult.Failed("не удалось подготовить камеру")

            val captured = CountDownLatch(1)
            var result: CameraResult = CameraResult.Failed("камера не отдала кадр")
            reader.setOnImageAvailableListener(
                { source ->
                    val image = try {
                        source.acquireLatestImage()
                    } catch (e: Exception) {
                        null
                    }
                    if (image != null) {
                        result = try {
                            save(image)
                        } catch (e: Exception) {
                            CameraResult.Failed(e.message ?: e.javaClass.simpleName)
                        }
                        image.close()
                        captured.countDown()
                    }
                },
                handler,
            )
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            request.addTarget(reader.surface)
            active.capture(request.build(), object : CameraCaptureSession.CaptureCallback() {}, null)
            if (!captured.await(CAPTURE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                return@withContext CameraResult.Failed("камера не отдала кадр")
            }
            result
        } catch (e: SecurityException) {
            CameraResult.NeedsPermission(Manifest.permission.CAMERA)
        } catch (e: Exception) {
            CameraResult.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            try {
                session?.close()
            } catch (e: Exception) {
                // сеанс уже закрыт
            }
            try {
                camera?.close()
            } catch (e: Exception) {
                // камера уже закрыта
            }
            try {
                reader.close()
            } catch (e: Exception) {
                // reader уже закрыт
            }
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun record(seconds: Int): VideoResult = withContext(Dispatchers.IO) {
        if (appContext.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return@withContext VideoResult.NeedsPermission(Manifest.permission.CAMERA)
        }
        val manager = appContext.getSystemService(CameraManager::class.java)
            ?: return@withContext VideoResult.NoCamera
        val cameraId = pickCamera(manager, selfie = false)
            ?: return@withContext VideoResult.NoCamera
        val size = pickVideoSize(manager, cameraId)
        val directory = appContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: File(appContext.filesDir, "movies")
        if (!directory.exists()) directory.mkdirs()
        val file = File(directory, "jarvis-" + System.currentTimeMillis() + ".mp4")
        val audioGranted = appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val recorder = try {
            createRecorder(file, size, audioGranted)
        } catch (e: Exception) {
            return@withContext VideoResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        var camera: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var started = false
        try {
            var busy = false
            var disabled = false
            val opened = CountDownLatch(1)
            manager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        camera = device
                        opened.countDown()
                    }

                    override fun onDisconnected(device: CameraDevice) {
                        device.close()
                        camera = null
                        opened.countDown()
                    }

                    override fun onError(device: CameraDevice, error: Int) {
                        if (error == ERROR_CAMERA_IN_USE || error == ERROR_MAX_CAMERAS_IN_USE) busy = true
                        if (error == ERROR_CAMERA_DISABLED) disabled = true
                        device.close()
                        camera = null
                        opened.countDown()
                    }
                },
                handler,
            )
            if (!opened.await(OPEN_TIMEOUT_SECONDS, TimeUnit.SECONDS) || camera == null) {
                return@withContext when {
                    busy -> VideoResult.CameraBusy
                    disabled -> VideoResult.Failed("камера отключена на устройстве")
                    else -> VideoResult.Failed("камера не открылась")
                }
            }
            val device = camera ?: return@withContext VideoResult.Failed("камера не открылась")
            val surface = recorder.surface
            val configured = CountDownLatch(1)
            val configuration = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                listOf(OutputConfiguration(surface)),
                appContext.mainExecutor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(configuredSession: CameraCaptureSession) {
                        session = configuredSession
                        configured.countDown()
                    }

                    override fun onConfigureFailed(configuredSession: CameraCaptureSession) {
                        configured.countDown()
                    }
                },
            )
            device.createCaptureSession(configuration)
            if (!configured.await(OPEN_TIMEOUT_SECONDS, TimeUnit.SECONDS) || session == null) {
                return@withContext VideoResult.Failed("не удалось подготовить камеру")
            }
            val active = session ?: return@withContext VideoResult.Failed("не удалось подготовить камеру")
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            request.addTarget(surface)
            active.setRepeatingRequest(request.build(), null, handler)
            recorder.start()
            started = true
            delay(seconds * 1000L)
            recorder.stop()
            started = false
            val length = file.length()
            if (!file.exists() || length <= 0L) {
                VideoResult.Failed("файл записи пуст")
            } else {
                VideoResult.Recorded(file.absolutePath, length)
            }
        } catch (e: SecurityException) {
            VideoResult.NeedsPermission(Manifest.permission.CAMERA)
        } catch (e: CameraAccessException) {
            when (e.reason) {
                CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE -> VideoResult.CameraBusy
                CameraAccessException.CAMERA_DISABLED -> VideoResult.Failed("камера отключена на устройстве")
                else -> VideoResult.Failed(e.message ?: e.javaClass.simpleName)
            }
        } catch (e: Exception) {
            VideoResult.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            if (started) {
                try {
                    recorder.stop()
                } catch (e: Exception) {
                    // запись уже остановлена
                }
            }
            try {
                session?.close()
            } catch (e: Exception) {
                // сеанс уже закрыт
            }
            try {
                camera?.close()
            } catch (e: Exception) {
                // камера уже закрыта
            }
            try {
                recorder.reset()
            } catch (e: Exception) {
                // рекордер уже сброшен
            }
            try {
                recorder.release()
            } catch (e: Exception) {
                // рекордер уже освобождён
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun createRecorder(file: File, size: Size, withAudio: Boolean): MediaRecorder {
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(appContext)
        } else {
            MediaRecorder()
        }
        try {
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            if (withAudio) recorder.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (withAudio) recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setVideoSize(size.width, size.height)
            recorder.setVideoFrameRate(30)
            recorder.setVideoEncodingBitRate(8_000_000)
            recorder.setOutputFile(file.absolutePath)
            recorder.prepare()
        } catch (e: Exception) {
            try {
                recorder.release()
            } catch (ignored: Exception) {
                // рекордер не подготовился
            }
            throw e
        }
        return recorder
    }

    private fun pickVideoSize(manager: CameraManager, cameraId: String): Size {
        val sizes = try {
            manager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(MediaRecorder::class.java)
        } catch (e: Exception) {
            null
        }
        if (sizes.isNullOrEmpty()) return Size(640, 480)
        return sizes.minByOrNull { abs(it.width * it.height - 1280 * 720) } ?: sizes[0]
    }

    private fun pickCamera(manager: CameraManager, selfie: Boolean): String? {
        val wanted = if (selfie) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        return try {
            manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == wanted
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun pickSize(manager: CameraManager, cameraId: String): Size {
        val sizes = try {
            manager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.JPEG)
        } catch (e: Exception) {
            null
        }
        if (sizes.isNullOrEmpty()) return Size(640, 480)
        return sizes.minByOrNull { abs(it.width * it.height - 1920 * 1080) } ?: sizes[0]
    }

    private fun save(image: Image): CameraResult {
        val buffer = image.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val directory = File(appContext.filesDir, "photos")
        if (!directory.exists()) directory.mkdirs()
        val file = File(directory, "jarvis-" + System.currentTimeMillis() + ".jpg")
        FileOutputStream(file).use { stream -> stream.write(bytes) }
        return CameraResult.Shot(file.absolutePath, file.length())
    }

    private companion object {
        const val OPEN_TIMEOUT_SECONDS = 5L
        const val CAPTURE_TIMEOUT_SECONDS = 8L
    }
}
