package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.system.CameraPort
import net.jarvis.agent.tools.system.CameraResult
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
