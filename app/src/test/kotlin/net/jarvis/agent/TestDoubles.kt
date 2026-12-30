package net.jarvis.agent

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.bridge.IntentFactory
import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.core.ConfirmationAnswer
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.GateConfig
import net.jarvis.agent.core.InMemoryJournal
import net.jarvis.agent.core.Utterance
import net.jarvis.agent.core.tools.CancelHandler
import net.jarvis.agent.di.buildAgent
import net.jarvis.agent.di.buildRegistry
import net.jarvis.agent.nlu.Nlu
import net.jarvis.agent.tools.a11y.CaptureResult
import net.jarvis.agent.tools.a11y.ScreenCapture
import net.jarvis.agent.tools.local.Alarm
import net.jarvis.agent.tools.local.AlarmScheduler
import net.jarvis.agent.tools.local.InMemoryLocalStore
import net.jarvis.agent.tools.local.Reminder
import net.jarvis.agent.tools.local.TimerItem
import net.jarvis.agent.tools.system.BatteryReader
import net.jarvis.agent.tools.system.BatteryStatus
import net.jarvis.agent.tools.system.BrightnessController
import net.jarvis.agent.tools.system.CallControl
import net.jarvis.agent.tools.system.CallState
import net.jarvis.agent.tools.system.Contact
import net.jarvis.agent.tools.system.ContactDirectory
import net.jarvis.agent.tools.system.ContactLookup
import net.jarvis.agent.tools.system.DialResult
import net.jarvis.agent.tools.system.Dialer
import net.jarvis.agent.tools.system.FlashlightController
import net.jarvis.agent.tools.system.RotationController
import net.jarvis.agent.tools.system.SystemResult
import net.jarvis.agent.tools.system.VolumeController
import net.jarvis.agent.tools.system.VolumeStreams
import net.jarvis.agent.tools.system.WifiController
import net.jarvis.agent.voice.SpeechToText
import net.jarvis.agent.voice.SttEvent
import net.jarvis.agent.voice.TextToSpeech
import java.time.LocalDateTime
import java.time.ZoneId

class RecordingScheduler : AlarmScheduler {
    val alarms = mutableListOf<Alarm>()
    val cancelledAlarms = mutableListOf<Long>()
    val timers = mutableListOf<TimerItem>()
    val cancelledTimers = mutableListOf<Long>()
    val reminders = mutableListOf<Reminder>()
    val cancelledReminders = mutableListOf<Long>()

    override fun scheduleAlarm(alarm: Alarm) { alarms += alarm }
    override fun cancelAlarm(alarmId: Long) { cancelledAlarms += alarmId }
    override fun scheduleTimer(timer: TimerItem) { timers += timer }
    override fun cancelTimer(timerId: Long) { cancelledTimers += timerId }
    override fun scheduleReminder(reminder: Reminder) { reminders += reminder }
    override fun cancelReminder(reminderId: Long) { cancelledReminders += reminderId }
}

class FakeFlashlight(
    var on: Boolean = false,
    var result: SystemResult = SystemResult.Applied,
) : FlashlightController {
    override fun setOn(on: Boolean): SystemResult {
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
) : VolumeController {
    override fun percent(stream: String): Int = levels[stream] ?: 0

    override fun setPercent(stream: String, percent: Int): SystemResult {
        levels[stream] = percent
        return SystemResult.Applied
    }
}

class FakeWifi(
    var enabled: Boolean = false,
    var result: SystemResult = SystemResult.Applied,
) : WifiController {
    override fun setEnabled(on: Boolean): SystemResult {
        if (result is SystemResult.Applied) enabled = on
        return result
    }

    override fun isEnabled(): Boolean = enabled
}

class FakeBrightness(var level: Int = 50) : BrightnessController {
    override fun percent(): Int = level

    override fun setPercent(percent: Int): SystemResult {
        level = percent
        return SystemResult.Applied
    }
}

class FakeRotation(var enabled: Boolean = false) : RotationController {
    override fun setEnabled(on: Boolean): SystemResult {
        enabled = on
        return SystemResult.Applied
    }

    override fun isEnabled(): Boolean = enabled
}

class FakeContacts(
    var result: ContactLookup = ContactLookup.Found(
        listOf(Contact("Мама", "+79990001122", "мама")),
    ),
) : ContactDirectory {
    override suspend fun find(nameKey: String): ContactLookup = result
}

class FakeDialer(
    var result: DialResult = DialResult.Placed,
    var last: String? = "+70001112233",
) : Dialer {
    val calls = mutableListOf<Pair<String, Boolean>>()

    override suspend fun dial(number: String, video: Boolean): DialResult {
        calls += number to video
        return result
    }

    override suspend fun lastNumber(): String? = last
}

class FakeCallControl(var state: CallState = CallState.OFFHOOK) : CallControl {
    var answers = 0
    var rejects = 0

    override fun state(): CallState = state

    override suspend fun answer(): Boolean {
        answers++
        state = CallState.OFFHOOK
        return true
    }

    override suspend fun reject(): Boolean {
        rejects++
        state = CallState.IDLE
        return true
    }
}

class FakeCapture(var result: CaptureResult = CaptureResult.ServiceUnavailable) : ScreenCapture {
    var calls = 0
    private var last: CaptureResult.Frame? = null

    override suspend fun capture(): CaptureResult {
        calls++
        val current = result
        if (current is CaptureResult.Frame) last = current
        return current
    }

    override fun lastFrame(): CaptureResult.Frame? = last
}

class RecordingCancel : CancelHandler {
    var cancels = 0

    override fun cancel(): String {
        cancels++
        return "Отменил. Ничего не делаю."
    }

    override fun isIdle(): Boolean = true
}

class FakeStt : SpeechToText {
    private val _events = MutableSharedFlow<SttEvent>(extraBufferCapacity = 16)
    override val events: Flow<SttEvent> = _events.asSharedFlow()

    override var listening: Boolean = false
        private set

    var starts = 0
    var stops = 0
    var cancels = 0

    override fun start(language: String) {
        starts++
        listening = true
    }

    override fun stop() {
        stops++
        listening = false
    }

    override fun cancel() {
        cancels++
        listening = false
    }

    fun emit(event: SttEvent) {
        _events.tryEmit(event)
    }
}

class FakeTts : TextToSpeech {
    val spoken = mutableListOf<String>()
    var stops = 0

    override val ready: Boolean = true

    override fun speak(text: String) {
        spoken += text
    }

    override fun stop() {
        stops++
    }

    override fun release() = Unit
}

/**
 * Сквозная сборка: настоящие ядро, разбор и локальные инструменты,
 * системные и доступность — на двойниках.
 */
class Harness(
    val now: LocalDateTime = LocalDateTime.of(2026, 12, 30, 9, 0),
    gateConfig: GateConfig = GateConfig(),
    cancelHandler: CancelHandler? = null,
) {
    val clock = FixedClock(now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
    val store = InMemoryLocalStore()
    val journal = InMemoryJournal()
    val scheduler = RecordingScheduler()
    val flashlight = FakeFlashlight()
    val battery = FakeBattery()
    val volume = FakeVolume()
    val wifi = FakeWifi()
    val brightness = FakeBrightness()
    val rotation = FakeRotation()
    val contacts = FakeContacts()
    val dialer = FakeDialer()
    val callControl = FakeCallControl()
    val capture = FakeCapture()
    val cancel = RecordingCancel()
    private val handler: CancelHandler = cancelHandler ?: cancel
    val nlu = Nlu { now }
    val factory = IntentFactory()

    val registry = buildRegistry(
        store = store,
        scheduler = scheduler,
        journal = journal,
        flashlight = flashlight,
        battery = battery,
        volume = volume,
        wifi = wifi,
        brightness = brightness,
        rotation = rotation,
        contacts = contacts,
        dialer = dialer,
        callControl = callControl,
        capture = capture,
        cancelHandler = handler,
        clock = clock,
    )

    val agent = buildAgent(registry, journal, clock, gateConfig)

    private var counter = 0

    fun say(
        phrase: String,
        device: DeviceState = DeviceState(),
        confidence: Double = 1.0,
        utteranceId: String? = null,
    ): AgentReply = runBlocking {
        counter += 1
        val id = utteranceId ?: ("u" + counter)
        val parsed = nlu.parse(phrase, confidence)
        agent.handle(factory.toUtterance(parsed, phrase, id), device)
    }

    fun answer(answer: ConfirmationAnswer, device: DeviceState = DeviceState()): AgentReply = runBlocking {
        val pending = agent.pendingConfirmation() ?: error("Нет подтверждения")
        val phrase = if (answer == ConfirmationAnswer.YES) "да" else "нет"
        agent.handle(Utterance.Answer(pending.intent.utteranceId, phrase, answer), device)
    }

    fun silence(device: DeviceState = DeviceState()): AgentReply = runBlocking {
        val pending = agent.pendingConfirmation() ?: error("Нет подтверждения")
        agent.handle(Utterance.Silence(pending.intent.utteranceId), device)
    }
}
