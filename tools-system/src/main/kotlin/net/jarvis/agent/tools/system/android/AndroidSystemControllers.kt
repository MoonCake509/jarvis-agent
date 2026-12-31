package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.Settings
import net.jarvis.agent.tools.system.BatteryReader
import net.jarvis.agent.tools.system.BatteryStatus
import net.jarvis.agent.tools.system.BrightnessController
import net.jarvis.agent.tools.system.FlashlightController
import net.jarvis.agent.tools.system.RotationController
import net.jarvis.agent.tools.system.SystemResult
import net.jarvis.agent.tools.system.VolumeController
import net.jarvis.agent.tools.system.VolumeStreams

/** Фонарик через CameraManager.setTorchMode; состояние приходит из TorchCallback. */
class AndroidFlashlightController(context: Context) : FlashlightController {

    private val appContext = context.applicationContext
    private val manager: CameraManager? = appContext.getSystemService(CameraManager::class.java)
    private val cameraId: String? = findFlashCamera()

    @Volatile
    private var state = false

    init {
        try {
            manager?.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(id: String, enabled: Boolean) {
                    if (id == cameraId) state = enabled
                }

                override fun onTorchModeUnavailable(id: String) {
                    if (id == cameraId) state = false
                }
            }, null)
        } catch (e: Exception) {
            // без обратного вызова состояние держим по последнему удачному вызову
        }
    }

    override fun setOn(on: Boolean): SystemResult {
        val camera = manager ?: return SystemResult.Failed("камера недоступна")
        val id = cameraId ?: return SystemResult.Failed("на телефоне нет вспышки")
        if (appContext.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return SystemResult.NeedsPermission(Manifest.permission.CAMERA)
        }
        return try {
            camera.setTorchMode(id, on)
            state = on
            SystemResult.Applied
        } catch (e: Exception) {
            SystemResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override fun isOn(): Boolean = state

    private fun findFlashCamera(): String? {
        val camera = manager ?: return null
        return try {
            camera.cameraIdList.firstOrNull { id ->
                val characteristics = camera.getCameraCharacteristics(id)
                val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
                val flash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)
                facing == CameraCharacteristics.LENS_FACING_BACK && flash == true
            }
        } catch (e: Exception) {
            null
        }
    }
}

/** Заряд батареи из BatteryManager. */
class AndroidBatteryReader(context: Context) : BatteryReader {

    private val appContext = context.applicationContext

    override fun read(): BatteryStatus? {
        val manager = appContext.getSystemService(BatteryManager::class.java) ?: return null
        return try {
            val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (level < 0) return null
            BatteryStatus(level.coerceIn(0, 100), manager.isCharging)
        } catch (e: Exception) {
            null
        }
    }
}

/** Громкость потоков через AudioManager, в процентах от максимума потока. */
class AndroidVolumeController(context: Context) : VolumeController {

    private val audio: AudioManager? = context.applicationContext.getSystemService(AudioManager::class.java)

    private fun streamType(stream: String): Int = when (stream) {
        VolumeStreams.MUSIC -> AudioManager.STREAM_MUSIC
        VolumeStreams.ALARM -> AudioManager.STREAM_ALARM
        VolumeStreams.NOTIFICATION -> AudioManager.STREAM_NOTIFICATION
        else -> AudioManager.STREAM_RING
    }

    override fun percent(stream: String): Int {
        val manager = audio ?: return 0
        return try {
            val type = streamType(stream)
            val max = manager.getStreamMaxVolume(type)
            if (max <= 0) return 0
            (manager.getStreamVolume(type) * 100 + max / 2) / max
        } catch (e: Exception) {
            0
        }
    }

    override fun setPercent(stream: String, percent: Int): SystemResult {
        val manager = audio ?: return SystemResult.Failed("звук недоступен")
        return try {
            val type = streamType(stream)
            val max = manager.getStreamMaxVolume(type)
            if (max <= 0) return SystemResult.Failed("у этого потока нет громкости")
            val index = (percent.coerceIn(0, 100) * max + 50) / 100
            manager.setStreamVolume(type, index, 0)
            SystemResult.Applied
        } catch (e: Exception) {
            SystemResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Тот же шаг, что и в setPercent: какой процент вернёт percent() после округления. */
    override fun quantized(stream: String, percent: Int): Int {
        val manager = audio ?: return percent
        return try {
            val type = streamType(stream)
            val max = manager.getStreamMaxVolume(type)
            if (max <= 0) return percent
            val index = (percent.coerceIn(0, 100) * max + 50) / 100
            (index * 100 + max / 2) / max
        } catch (e: Exception) {
            percent
        }
    }
}

/** Яркость экрана через Settings.System (нужно WRITE_SETTINGS). */
class AndroidBrightnessController(context: Context) : BrightnessController {

    private val appContext = context.applicationContext

    override fun percent(): Int = try {
        val value = Settings.System.getInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        (value * 100 + MAX / 2) / MAX
    } catch (e: Exception) {
        0
    }

    override fun setPercent(percent: Int): SystemResult {
        if (!Settings.System.canWrite(appContext)) {
            openWriteSettings()
            return SystemResult.NeedsPermission(Manifest.permission.WRITE_SETTINGS)
        }
        return try {
            val value = (percent.coerceIn(0, 100) * MAX + 50) / 100
            Settings.System.putInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            SystemResult.Applied
        } catch (e: Exception) {
            SystemResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun openWriteSettings() {
        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + appContext.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            appContext.startActivity(intent)
        } catch (e: Exception) {
            // экрана настроек нет — сообщение об отсутствии разрешения всё равно честное
        }
    }

    private companion object {
        const val MAX = 255
    }
}

/** Автоповорот экрана через Settings.System (нужно WRITE_SETTINGS). */
class AndroidRotationController(context: Context) : RotationController {

    private val appContext = context.applicationContext

    override fun setEnabled(on: Boolean): SystemResult {
        if (!Settings.System.canWrite(appContext)) {
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + appContext.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                appContext.startActivity(intent)
            } catch (e: Exception) {
                // см. AndroidBrightnessController
            }
            return SystemResult.NeedsPermission(Manifest.permission.WRITE_SETTINGS)
        }
        return try {
            Settings.System.putInt(
                appContext.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                if (on) 1 else 0,
            )
            SystemResult.Applied
        } catch (e: Exception) {
            SystemResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override fun isEnabled(): Boolean = try {
        Settings.System.getInt(appContext.contentResolver, Settings.System.ACCELEROMETER_ROTATION) == 1
    } catch (e: Exception) {
        false
    }
}
