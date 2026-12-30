package net.jarvis.agent.di

import net.jarvis.agent.core.Agent
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.Gate
import net.jarvis.agent.core.GateConfig
import net.jarvis.agent.core.Journal
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.core.tools.AgentCancelTool
import net.jarvis.agent.core.tools.CancelHandler
import net.jarvis.agent.core.tools.JournalShowTool
import net.jarvis.agent.tools.a11y.ScreenCapture
import net.jarvis.agent.tools.a11y.ScreenshotTool
import net.jarvis.agent.tools.local.AlarmCreateTool
import net.jarvis.agent.tools.local.AlarmDisableTool
import net.jarvis.agent.tools.local.AlarmEnableTool
import net.jarvis.agent.tools.local.AlarmListTool
import net.jarvis.agent.tools.local.AlarmRemoveTool
import net.jarvis.agent.tools.local.AlarmScheduler
import net.jarvis.agent.tools.local.LocalStore
import net.jarvis.agent.tools.local.NoteCreateTool
import net.jarvis.agent.tools.local.NoteDeleteTool
import net.jarvis.agent.tools.local.ReminderCancelTool
import net.jarvis.agent.tools.local.ReminderCreateTool
import net.jarvis.agent.tools.local.TimerCancelTool
import net.jarvis.agent.tools.local.TimerCreateTool
import net.jarvis.agent.tools.system.BatteryReader
import net.jarvis.agent.tools.system.BatteryStatusTool
import net.jarvis.agent.tools.system.BrightnessController
import net.jarvis.agent.tools.system.BrightnessTool
import net.jarvis.agent.tools.system.CallAnswerTool
import net.jarvis.agent.tools.system.CallControl
import net.jarvis.agent.tools.system.CallDialTool
import net.jarvis.agent.tools.system.CallRejectTool
import net.jarvis.agent.tools.system.ContactDirectory
import net.jarvis.agent.tools.system.Dialer
import net.jarvis.agent.tools.system.FlashlightController
import net.jarvis.agent.tools.system.FlashlightTool
import net.jarvis.agent.tools.system.RotationController
import net.jarvis.agent.tools.system.RotationTool
import net.jarvis.agent.tools.system.VolumeController
import net.jarvis.agent.tools.system.VolumeTool
import net.jarvis.agent.tools.system.WifiController
import net.jarvis.agent.tools.system.WifiTool

/**
 * Сборка реестра и агента. Android здесь нет: тем же кодом пользуются
 * сквозные тесты с двойниками системных инструментов.
 */
fun buildRegistry(
    store: LocalStore,
    scheduler: AlarmScheduler,
    journal: Journal,
    flashlight: FlashlightController,
    battery: BatteryReader,
    volume: VolumeController,
    wifi: WifiController,
    brightness: BrightnessController,
    rotation: RotationController,
    contacts: ContactDirectory,
    dialer: Dialer,
    callControl: CallControl,
    capture: ScreenCapture,
    cancelHandler: CancelHandler,
    clock: Clock = SystemClock,
): ToolRegistry {
    val registry = ToolRegistry()
    registry.register(AlarmCreateTool(store, scheduler, clock))
    registry.register(AlarmListTool(store))
    registry.register(AlarmDisableTool(store, scheduler, clock))
    registry.register(AlarmEnableTool(store, scheduler))
    registry.register(AlarmRemoveTool(store, scheduler))
    registry.register(TimerCreateTool(store, scheduler, clock))
    registry.register(TimerCancelTool(store, scheduler))
    registry.register(ReminderCreateTool(store, scheduler, clock))
    registry.register(ReminderCancelTool(store, scheduler))
    registry.register(NoteCreateTool(store, clock))
    registry.register(NoteDeleteTool(store))
    registry.register(FlashlightTool(flashlight))
    registry.register(BatteryStatusTool(battery))
    registry.register(VolumeTool(volume))
    registry.register(WifiTool(wifi))
    registry.register(BrightnessTool(brightness))
    registry.register(RotationTool(rotation))
    registry.register(CallDialTool(contacts, dialer, callControl))
    registry.register(CallAnswerTool(callControl))
    registry.register(CallRejectTool(callControl))
    registry.register(ScreenshotTool(capture))
    registry.register(JournalShowTool(journal))
    registry.register(AgentCancelTool(cancelHandler))
    return registry
}

fun buildAgent(
    registry: ToolRegistry,
    journal: Journal,
    clock: Clock = SystemClock,
    gateConfig: GateConfig = GateConfig(),
): Agent = Agent(registry, journal, clock, Gate(registry, gateConfig))

/**
 * Отмена из голоса: останавливает микрофон и синтез.
 * Сборщик реестра и контроллер связываются через этот хаб.
 */
class CancelHub : CancelHandler {

    private var stopVoice: () -> Unit = {}
    private var idle: () -> Boolean = { true }

    fun bind(stopVoice: () -> Unit, idle: () -> Boolean) {
        this.stopVoice = stopVoice
        this.idle = idle
    }

    override fun cancel(): String {
        stopVoice()
        return "Отменил. Ничего не делаю."
    }

    override fun isIdle(): Boolean = idle()
}
