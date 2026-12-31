package net.jarvis.agent.tools.system

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeFlashlight(
    var on: Boolean = false,
    var result: SystemResult = SystemResult.Applied,
) : FlashlightController {
    val calls = mutableListOf<Boolean>()

    override fun setOn(on: Boolean): SystemResult {
        calls += on
        if (result is SystemResult.Applied) this.on = on
        return result
    }

    override fun isOn(): Boolean = on
}

class FakeBattery(var status: BatteryStatus? = BatteryStatus(64, false)) : BatteryReader {
    override fun read(): BatteryStatus? = status
}

class FakeVolume(
    private val levels: MutableMap<String, Int> = mutableMapOf(
        VolumeStreams.RING to 50,
        VolumeStreams.MUSIC to 40,
        VolumeStreams.ALARM to 70,
        VolumeStreams.NOTIFICATION to 50,
    ),
    var result: SystemResult = SystemResult.Applied,
) : VolumeController {
    override fun percent(stream: String): Int = levels[stream] ?: 0

    override fun setPercent(stream: String, percent: Int): SystemResult {
        if (result is SystemResult.Applied) levels[stream] = percent
        return result
    }
}

class FakeWifi(
    var enabled: Boolean = false,
    var result: SystemResult = SystemResult.Applied,
) : WifiController {
    val calls = mutableListOf<Boolean>()

    override fun setEnabled(on: Boolean): SystemResult {
        calls += on
        if (result is SystemResult.Applied) enabled = on
        return result
    }

    override fun isEnabled(): Boolean = enabled
}

class FakeBrightness(
    var level: Int = 50,
    var result: SystemResult = SystemResult.Applied,
) : BrightnessController {
    override fun percent(): Int = level

    override fun setPercent(percent: Int): SystemResult {
        if (result is SystemResult.Applied) level = percent
        return result
    }
}

class FakeRotation(
    var enabled: Boolean = false,
    var result: SystemResult = SystemResult.Applied,
) : RotationController {
    override fun setEnabled(on: Boolean): SystemResult {
        if (result is SystemResult.Applied) enabled = on
        return result
    }

    override fun isEnabled(): Boolean = enabled
}

/** Громкость с шагами потока, как у AudioManager: например, 7 ступеней звонка или 15 ступеней музыки. */
class QuantizedVolume(private val max: Int, startIndex: Int = 0) : VolumeController {
    private var index: Int = startIndex

    fun index(): Int = index

    override fun percent(stream: String): Int = (index * 100 + max / 2) / max

    override fun setPercent(stream: String, percent: Int): SystemResult {
        index = (percent.coerceIn(0, 100) * max + 50) / 100
        return SystemResult.Applied
    }

    override fun quantized(stream: String, percent: Int): Int {
        val steps = (percent.coerceIn(0, 100) * max + 50) / 100
        return (steps * 100 + max / 2) / max
    }
}

class SystemToolsTest {

    private fun flag(name: String, value: Boolean): Args = Args.of(name to ArgValue.Flag(value))

    private fun number(name: String, value: Long): Args = Args.of(name to ArgValue.Number(value))

    @Test
    fun flashlightTurnsOnAndVerifies() {
        runBlocking {
            val controller = FakeFlashlight()
            val tool = FlashlightTool(controller)

            val result = tool.execute(flag("on", true), "u1")

            assertTrue(result.ok)
            assertEquals("Фонарик включён.", result.message)
            assertTrue(tool.verify(flag("on", true)))
            assertEquals(listOf(true), controller.calls)
            assertEquals("flashlight.set", result.inverse!!.toolId)
            assertFalse(result.inverse!!.args.flag("on")!!)
        }
    }

    @Test
    fun flashlightAlreadyOnDoesNotTouchSystem() {
        runBlocking {
            val controller = FakeFlashlight(on = true)
            val tool = FlashlightTool(controller)

            val result = tool.execute(flag("on", true), "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("уже включён"))
            assertNull(result.inverse)
            assertTrue(controller.calls.isEmpty())
        }
    }

    @Test
    fun flashlightWithoutPermissionFailsHonestly() {
        runBlocking {
            val controller = FakeFlashlight(result = SystemResult.NeedsPermission("android.permission.CAMERA"))
            val tool = FlashlightTool(controller)

            val result = tool.execute(flag("on", true), "u1")

            assertFalse(result.ok)
            assertTrue(result.message.contains("разрешения на камеру"))
            assertFalse(tool.verify(flag("on", true)))
        }
    }

    @Test
    fun flashlightIsAllowedOnLockedScreen() {
        val tool = FlashlightTool(FakeFlashlight())
        assertTrue(tool.spec.allowedWhenLocked)
        assertEquals(1, tool.spec.level(Args.EMPTY, DeviceState(locked = true)))
    }

    @Test
    fun batteryReportsLevelAndCharging() {
        runBlocking {
            val tool = BatteryStatusTool(FakeBattery(BatteryStatus(21, true)))

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals("Заряд 21 процент, заряжается.", result.message)
            assertEquals("21", result.data["level"])
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun batteryUsesPluralForOtherValues() {
        runBlocking {
            assertEquals(
                "Заряд 64 процента.",
                BatteryStatusTool(FakeBattery(BatteryStatus(64, false))).execute(Args.EMPTY, "u1").message,
            )
            assertEquals(
                "Заряд 5 процентов.",
                BatteryStatusTool(FakeBattery(BatteryStatus(5, false))).execute(Args.EMPTY, "u1").message,
            )
            assertEquals(
                "Заряд 11 процентов.",
                BatteryStatusTool(FakeBattery(BatteryStatus(11, false))).execute(Args.EMPTY, "u1").message,
            )
        }
    }

    @Test
    fun batteryUnavailableFails() {
        runBlocking {
            val tool = BatteryStatusTool(FakeBattery(null))

            val result = tool.execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertFalse(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun batteryIsReadOnlyAndNeedsUnlockedScreen() {
        val tool = BatteryStatusTool(FakeBattery())
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState()))
        assertFalse(tool.spec.allowedWhenLocked)
    }

    @Test
    fun volumeSetsPercent() {
        runBlocking {
            val controller = FakeVolume()
            val tool = VolumeTool(controller)
            val args = Args.of(
                "percent" to ArgValue.Number(80L),
                "stream" to ArgValue.Text(VolumeStreams.RING),
            )

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals("Громкость звонка — 80 процентов.", result.message)
            assertEquals(80, controller.percent(VolumeStreams.RING))
            assertTrue(tool.verify(args))
            assertEquals(50L, result.inverse!!.args.number("percent"))
        }
    }

    @Test
    fun volumeDeltaMovesFromCurrentLevel() {
        runBlocking {
            val controller = FakeVolume()
            val tool = VolumeTool(controller)
            val args = Args.of(
                "delta" to ArgValue.Number(-10L),
                "stream" to ArgValue.Text(VolumeStreams.MUSIC),
            )

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(30, controller.percent(VolumeStreams.MUSIC))
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun volumeDeltaStopsAtBounds() {
        runBlocking {
            val controller = FakeVolume()
            val tool = VolumeTool(controller)
            val args = Args.of("delta" to ArgValue.Number(100L))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(100, controller.percent(VolumeStreams.RING))
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun volumeMuteSetsZeroAndInverseRestores() {
        runBlocking {
            val controller = FakeVolume()
            val tool = VolumeTool(controller)
            val args = Args.of("mute" to ArgValue.Flag(true))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals("Звук выключен.", result.message)
            assertEquals(0, controller.percent(VolumeStreams.RING))
            assertTrue(tool.verify(args))

            val inverse = result.inverse!!
            tool.execute(inverse.args, "u2")
            assertEquals(50, controller.percent(VolumeStreams.RING))
            assertTrue(tool.verify(inverse.args))
        }
    }

    @Test
    fun volumeAsksWhenStreamUnknown() {
        runBlocking {
            val tool = VolumeTool(FakeVolume())
            val args = Args.of(
                "percent" to ArgValue.Number(30L),
                "stream" to ArgValue.Text("наушников"),
            )

            val clarification = tool.clarify(args)

            assertNotNull(clarification)
            assertTrue(clarification!!.question.contains("громкость чего"))
        }
    }

    @Test
    fun volumeAsksWhenModeMissing() {
        runBlocking {
            val tool = VolumeTool(FakeVolume())
            assertNotNull(tool.clarify(Args.EMPTY))
        }
    }

    @Test
    fun volumeVerifyFailsWhenLevelChangedElsewhere() {
        runBlocking {
            val controller = FakeVolume()
            val tool = VolumeTool(controller)
            val args = number("percent", 80L)

            tool.execute(args, "u1")
            controller.setPercent(VolumeStreams.RING, 20)

            assertFalse(tool.verify(args))
        }
    }

    @Test
    fun volumeVerifyAcceptsSystemRounding() {
        runBlocking {
            // Звонок: 7 ступеней, просьба «50 процентов» — это 4 из 7, то есть 57%.
            val ring = QuantizedVolume(max = 7)
            val ringTool = VolumeTool(ring)
            val ringArgs = Args.of(
                "percent" to ArgValue.Number(50L),
                "stream" to ArgValue.Text(VolumeStreams.RING),
            )
            ringTool.execute(ringArgs, "u1")
            assertEquals(4, ring.index())
            assertEquals(57, ring.percent(VolumeStreams.RING))
            assertTrue(ringTool.verify(ringArgs))

            // Музыка: 15 ступеней, «30 процентов» — это 5 из 15, то есть 33%.
            val music = QuantizedVolume(max = 15, startIndex = 5)
            val musicTool = VolumeTool(music)
            val musicArgs = Args.of(
                "percent" to ArgValue.Number(30L),
                "stream" to ArgValue.Text(VolumeStreams.MUSIC),
            )
            musicTool.execute(musicArgs, "u2")
            assertEquals(33, music.percent(VolumeStreams.MUSIC))
            assertTrue(musicTool.verify(musicArgs))
        }
    }

    @Test
    fun volumeReportsPermissionProblem() {
        runBlocking {
            val controller = FakeVolume(result = SystemResult.NeedsPermission("android.permission.MODIFY_AUDIO_SETTINGS"))
            val tool = VolumeTool(controller)

            val result = tool.execute(number("percent", 80L), "u1")

            assertFalse(result.ok)
            assertTrue(result.message.contains("разрешения на громкость"))
        }
    }

    @Test
    fun volumeIsAllowedOnLockedScreen() {
        assertTrue(VolumeTool(FakeVolume()).spec.allowedWhenLocked)
    }

    @Test
    fun wifiEnablesAndVerifies() {
        runBlocking {
            val controller = FakeWifi()
            val tool = WifiTool(controller)

            val result = tool.execute(flag("on", true), "u1")

            assertTrue(result.ok)
            assertEquals("Wi-Fi включён.", result.message)
            assertTrue(tool.verify(flag("on", true)))
            assertEquals(listOf(true), controller.calls)
        }
    }

    @Test
    fun wifiManualFallbackSaysSoHonestly() {
        runBlocking {
            val controller = FakeWifi(result = SystemResult.Manual("Shizuku не выдал права"))
            val tool = WifiTool(controller)

            val result = tool.execute(flag("on", true), "u1")

            assertFalse(result.ok)
            assertTrue(result.message.contains("Shizuku не выдал права"))
            assertTrue(result.message.contains("вручную"))
            assertNull(result.inverse)
            assertFalse(tool.verify(flag("on", true)))
        }
    }

    @Test
    fun wifiAlreadyEnabledDoesNotTouchSystem() {
        runBlocking {
            val controller = FakeWifi(enabled = true)
            val tool = WifiTool(controller)

            val result = tool.execute(flag("on", true), "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("уже включён"))
            assertTrue(controller.calls.isEmpty())
        }
    }

    @Test
    fun wifiInverseDisables() {
        runBlocking {
            val controller = FakeWifi()
            val tool = WifiTool(controller)

            val result = tool.execute(flag("on", true), "u1")
            tool.execute(result.inverse!!.args, "u2")

            assertFalse(controller.isEnabled())
            assertTrue(tool.verify(flag("on", false)))
        }
    }

    @Test
    fun brightnessSetsPercent() {
        runBlocking {
            val controller = FakeBrightness(level = 40)
            val tool = BrightnessTool(controller)

            val result = tool.execute(number("percent", 30L), "u1")

            assertTrue(result.ok)
            assertEquals("Яркость — 30 процентов.", result.message)
            assertEquals(30, controller.percent())
            assertTrue(tool.verify(number("percent", 30L)))
            assertEquals(40L, result.inverse!!.args.number("percent"))
        }
    }

    @Test
    fun brightnessDeltaStopsAtZero() {
        runBlocking {
            val controller = FakeBrightness(level = 10)
            val tool = BrightnessTool(controller)

            tool.execute(number("delta", -20L), "u1")

            assertEquals(0, controller.percent())
        }
    }

    @Test
    fun brightnessWithoutPermissionExplainsWhatToDo() {
        runBlocking {
            val controller = FakeBrightness(result = SystemResult.NeedsPermission("android.permission.WRITE_SETTINGS"))
            val tool = BrightnessTool(controller)

            val result = tool.execute(number("percent", 30L), "u1")

            assertFalse(result.ok)
            assertTrue(result.message.contains("разрешения на изменение настроек"))
        }
    }

    @Test
    fun brightnessAsksWhenModeMissing() {
        runBlocking {
            assertNotNull(BrightnessTool(FakeBrightness()).clarify(Args.EMPTY))
        }
    }

    @Test
    fun rotationEnablesAndVerifies() {
        runBlocking {
            val controller = FakeRotation()
            val tool = RotationTool(controller)

            val result = tool.execute(flag("on", true), "u1")

            assertTrue(result.ok)
            assertEquals("Автоповорот включён.", result.message)
            assertTrue(tool.verify(flag("on", true)))
        }
    }

    @Test
    fun rotationWithoutPermissionFails() {
        runBlocking {
            val controller = FakeRotation(result = SystemResult.NeedsPermission("android.permission.WRITE_SETTINGS"))
            val tool = RotationTool(controller)

            val result = tool.execute(flag("on", true), "u1")

            assertFalse(result.ok)
            assertFalse(tool.verify(flag("on", true)))
        }
    }

    @Test
    fun onlyFlashlightAndVolumeWorkOnLockedScreen() {
        assertTrue(FlashlightTool(FakeFlashlight()).spec.allowedWhenLocked)
        assertTrue(VolumeTool(FakeVolume()).spec.allowedWhenLocked)
        assertFalse(BatteryStatusTool(FakeBattery()).spec.allowedWhenLocked)
        assertFalse(WifiTool(FakeWifi()).spec.allowedWhenLocked)
        assertFalse(BrightnessTool(FakeBrightness()).spec.allowedWhenLocked)
        assertFalse(RotationTool(FakeRotation()).spec.allowedWhenLocked)
    }

    @Test
    fun allSystemToolsWorkOffline() {
        val tools = listOf(
            FlashlightTool(FakeFlashlight()),
            BatteryStatusTool(FakeBattery()),
            VolumeTool(FakeVolume()),
            WifiTool(FakeWifi()),
            BrightnessTool(FakeBrightness()),
            RotationTool(FakeRotation()),
        )
        tools.forEach { assertTrue(it.spec.id, it.spec.offline) }
    }
}
