package net.jarvis.agent

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.bridge.IntentFactory
import net.jarvis.agent.bridge.NluNameNormalizer
import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.core.ConfirmationAnswer
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.GateConfig
import net.jarvis.agent.core.InMemoryJournal
import net.jarvis.agent.bridge.LastEntryJournal
import net.jarvis.agent.core.Utterance
import net.jarvis.agent.core.tools.CancelHandler
import net.jarvis.agent.core.tools.DecisionSnapshot
import net.jarvis.agent.di.InsightHub
import net.jarvis.agent.di.Stage1bPorts
import net.jarvis.agent.di.VoiceHub
import net.jarvis.agent.di.buildAppAgent
import net.jarvis.agent.di.buildRegistry
import net.jarvis.agent.nlu.Nlu
import net.jarvis.agent.tools.a11y.AppActionResult
import net.jarvis.agent.tools.a11y.CaptureResult
import net.jarvis.agent.tools.a11y.LockResult
import net.jarvis.agent.tools.a11y.RecordResult
import net.jarvis.agent.tools.a11y.ScreenApps
import net.jarvis.agent.tools.a11y.ScreenCapture
import net.jarvis.agent.tools.a11y.ScreenContent
import net.jarvis.agent.tools.a11y.ScreenReadResult
import net.jarvis.agent.tools.a11y.ScreenReader
import net.jarvis.agent.tools.a11y.ScreenLocker
import net.jarvis.agent.tools.a11y.ScreenRecorder
import net.jarvis.agent.tools.a11y.StopResult
import net.jarvis.agent.tools.a11y.UnreadSource
import net.jarvis.agent.tools.local.Alarm
import net.jarvis.agent.tools.local.AlarmScheduler
import net.jarvis.agent.tools.local.ExportSink
import net.jarvis.agent.tools.local.FileExportSink
import net.jarvis.agent.tools.local.InMemoryLocalStore
import net.jarvis.agent.tools.local.Reminder
import net.jarvis.agent.tools.local.ScheduleResult
import net.jarvis.agent.tools.local.TimerItem
import net.jarvis.agent.tools.system.AppLauncher
import net.jarvis.agent.tools.system.BatteryReader
import net.jarvis.agent.tools.system.BatteryStatus
import net.jarvis.agent.tools.system.BrightnessController
import net.jarvis.agent.tools.system.CalendarEvent
import net.jarvis.agent.tools.system.CalendarProvider
import net.jarvis.agent.tools.system.CalendarResult
import net.jarvis.agent.tools.system.CallControl
import net.jarvis.agent.tools.system.CallState
import net.jarvis.agent.tools.system.CameraPort
import net.jarvis.agent.tools.system.CameraResult
import net.jarvis.agent.tools.system.CityTime
import net.jarvis.agent.tools.system.Contact
import net.jarvis.agent.tools.system.ContactDirectory
import net.jarvis.agent.tools.system.ContactEditResult
import net.jarvis.agent.tools.system.ContactEditor
import net.jarvis.agent.tools.system.ContactLookup
import net.jarvis.agent.tools.system.DeviceInfoReader
import net.jarvis.agent.tools.system.DialResult
import net.jarvis.agent.tools.system.Dialer
import net.jarvis.agent.tools.system.DndController
import net.jarvis.agent.tools.system.FlashlightController
import net.jarvis.agent.tools.system.LaunchResult
import net.jarvis.agent.tools.system.LocationFix
import net.jarvis.agent.tools.system.LocationProvider
import net.jarvis.agent.tools.system.LocationResult
import net.jarvis.agent.tools.system.MediaController
import net.jarvis.agent.tools.system.MediaResult
import net.jarvis.agent.tools.system.MemoryStatus
import net.jarvis.agent.tools.system.Navigator
import net.jarvis.agent.tools.system.NotificationCenter
import net.jarvis.agent.tools.system.NotificationItem
import net.jarvis.agent.tools.system.PermissionInspector
import net.jarvis.agent.tools.system.PermissionState
import net.jarvis.agent.tools.system.PhotoGallery
import net.jarvis.agent.tools.system.PhotoItem
import net.jarvis.agent.tools.system.RotationController
import net.jarvis.agent.tools.system.SettingsLauncher
import net.jarvis.agent.tools.system.SystemResult
import net.jarvis.agent.tools.system.SystemToggle
import net.jarvis.agent.tools.system.SystemTogglePort
import net.jarvis.agent.tools.system.VolumeController
import net.jarvis.agent.tools.system.VolumeStreams
import net.jarvis.agent.tools.system.WeatherDay
import net.jarvis.agent.tools.system.WeatherResult
import net.jarvis.agent.tools.system.WeatherService
import net.jarvis.agent.tools.system.WifiController
import net.jarvis.agent.tools.system.WorldClock
import net.jarvis.agent.voice.SpeechToText
import net.jarvis.agent.voice.SttEvent
import net.jarvis.agent.voice.TextToSpeech
import net.jarvis.agent.voice.VoiceSettings
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

class RecordingScheduler : AlarmScheduler {
    val alarms = mutableListOf<Alarm>()
    val cancelledAlarms = mutableListOf<Long>()
    val timers = mutableListOf<TimerItem>()
    val cancelledTimers = mutableListOf<Long>()
    val reminders = mutableListOf<Reminder>()
    val cancelledReminders = mutableListOf<Long>()

    /** Точные будильники: тест может запретить их и проверить честный отказ. */
    var exactAlarms: Boolean = true

    override fun canScheduleExactAlarms(): Boolean = exactAlarms

    override fun scheduleAlarm(alarm: Alarm): ScheduleResult {
        alarms += alarm
        return ScheduleResult.Scheduled
    }

    override fun cancelAlarm(alarmId: Long) { cancelledAlarms += alarmId }

    override fun scheduleTimer(timer: TimerItem): ScheduleResult {
        timers += timer
        return ScheduleResult.Scheduled
    }

    override fun cancelTimer(timerId: Long) { cancelledTimers += timerId }

    override fun scheduleReminder(reminder: Reminder): ScheduleResult {
        reminders += reminder
        return ScheduleResult.Scheduled
    }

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

class FakeToggles(
    private val states: MutableMap<SystemToggle, Boolean?> = mutableMapOf(),
    var result: SystemResult = SystemResult.Applied,
) : SystemTogglePort {
    val applied = mutableListOf<Pair<SystemToggle, Boolean>>()

    override fun isEnabled(toggle: SystemToggle): Boolean? = states[toggle]

    override fun setEnabled(toggle: SystemToggle, on: Boolean): SystemResult {
        applied += toggle to on
        if (result is SystemResult.Applied) states[toggle] = on
        return result
    }
}

class FakeDnd(
    var enabled: Boolean? = false,
    var result: SystemResult = SystemResult.Applied,
) : DndController {
    val calls = mutableListOf<Pair<Boolean, Long>>()

    override fun isEnabled(): Boolean? = enabled

    override fun setEnabled(on: Boolean, minutes: Long): SystemResult {
        calls += on to minutes
        if (result is SystemResult.Applied) enabled = on
        return result
    }
}

class FakeDeviceInfo(
    var memory: MemoryStatus? = MemoryStatus(2_000_000_000L, 8_000_000_000L, 20_000_000_000L, 128_000_000_000L),
    var version: String = "15",
) : DeviceInfoReader {
    override fun memory(): MemoryStatus? = memory

    override fun androidVersion(): String = version
}

class FakeSettingsLauncher(var result: LaunchResult = LaunchResult.Opened) : SettingsLauncher {
    val opened = mutableListOf<String>()

    override fun open(screen: String): LaunchResult {
        opened += screen
        return result
    }
}

class FakeAppLauncher(var result: LaunchResult = LaunchResult.Opened) : AppLauncher {
    val opened = mutableListOf<String>()

    override fun open(target: String): LaunchResult {
        opened += target
        return result
    }
}

class FakeContactEditor(
    var addResult: ContactEditResult = ContactEditResult.Done("Елена"),
    var deleteResult: ContactEditResult = ContactEditResult.Done("Елена"),
) : ContactEditor {
    val added = mutableListOf<Pair<String, String>>()
    val deleted = mutableListOf<String>()

    override suspend fun add(name: String, number: String): ContactEditResult {
        added += name to number
        return addResult
    }

    override suspend fun delete(nameKey: String): ContactEditResult {
        deleted += nameKey
        return deleteResult
    }
}

class FakeNotifications(
    var available: Boolean = true,
    var items: List<NotificationItem> = emptyList(),
) : NotificationCenter {

    override fun available(): Boolean = available

    override fun messages(limit: Int, sinceMillis: Long): List<NotificationItem> =
        items.filter { it.postedAtMillis >= sinceMillis }
            .sortedByDescending { it.postedAtMillis }
            .take(limit)
}

class FakeMedia(
    var result: MediaResult = MediaResult.Applied,
    var track: String? = null,
) : MediaController {
    val actions = mutableListOf<String>()

    override fun play(): MediaResult {
        actions += "play"
        return result
    }

    override fun pause(): MediaResult {
        actions += "pause"
        return result
    }

    override fun next(): MediaResult {
        actions += "next"
        return result
    }

    override fun previous(): MediaResult {
        actions += "previous"
        return result
    }

    override fun nowPlaying(): String? = track
}

class FakeCamera(
    var result: CameraResult = CameraResult.Shot("/tmp/jarvis-photo.jpg", 1_024L),
) : CameraPort {
    val shots = mutableListOf<Boolean>()

    override suspend fun shoot(selfie: Boolean): CameraResult {
        shots += selfie
        return result
    }
}

class FakeGallery(
    var available: Boolean = true,
    var photos: List<PhotoItem> = listOf(PhotoItem("IMG_0001.jpg", 1_000L)),
) : PhotoGallery {
    override fun available(): Boolean = available

    override fun recent(limit: Int): List<PhotoItem> = photos.take(limit)
}

class FakeLocation(
    var result: LocationResult = LocationResult.Fix(LocationFix(55.75, 37.61, 10f)),
) : LocationProvider {
    override suspend fun current(): LocationResult = result
}

class FakeNavigator(var result: LaunchResult = LaunchResult.Manual("открою карту")) : Navigator {
    var routes = 0

    override fun routeHome(): LaunchResult {
        routes++
        return result
    }
}

class FakeWeather(
    var result: WeatherResult = WeatherResult.Forecast(
        "Москва",
        WeatherDay(5.0, -2.0, 0.0, 12.0, 1),
    ),
) : WeatherService {
    override suspend fun forecast(city: String?, dayOffset: Int): WeatherResult = result
}

class FakeWorldClock(var time: CityTime? = CityTime("Лондон", "Europe/London")) : WorldClock {
    override fun lookup(city: String): CityTime? = time
}

class FakeCalendar(
    var items: List<CalendarEvent> = emptyList(),
    var failure: CalendarResult? = null,
) : CalendarProvider {
    val created = mutableListOf<Triple<String, Long, Long>>()
    val moved = mutableListOf<Triple<String, Long, Long>>()
    val cancelled = mutableListOf<String>()

    override suspend fun events(fromMillis: Long, toMillis: Long): CalendarResult =
        failure ?: CalendarResult.Events(items)

    override suspend fun create(title: String, startMillis: Long, endMillis: Long): CalendarResult {
        created += Triple(title, startMillis, endMillis)
        return failure ?: CalendarResult.Created(CalendarEvent(1L, title, startMillis, endMillis))
    }

    override suspend fun move(selector: String, startMillis: Long, endMillis: Long): CalendarResult {
        moved += Triple(selector, startMillis, endMillis)
        return failure ?: CalendarResult.Updated(CalendarEvent(1L, selector, startMillis, endMillis))
    }

    override suspend fun cancel(selector: String): CalendarResult {
        cancelled += selector
        return failure ?: CalendarResult.Deleted(selector, 0L)
    }
}

class FakePermissions(
    var states: List<PermissionState> = listOf(PermissionState("Микрофон", true)),
) : PermissionInspector {
    override fun runtime(): List<PermissionState> = states
}

class FakeScreenReader(
    var result: ScreenReadResult = ScreenReadResult.Content(
        ScreenContent("Telegram", "org.telegram.messenger", listOf("Мама", "Привет!")),
    ),
) : ScreenReader {
    var reads = 0

    override suspend fun read(): ScreenReadResult {
        reads++
        return result
    }
}

class FakeScreenLocker(
    var result: LockResult = LockResult.Locked,
    var locked: Boolean? = false,
) : ScreenLocker {
    var locks = 0

    override suspend fun lock(): LockResult {
        locks++
        if (result is LockResult.Locked) locked = true
        return result
    }

    override fun isLocked(): Boolean? = locked
}

class FakeScreenApps(
    var current: String? = "Телеграм",
    var closeResult: AppActionResult = AppActionResult.Done,
    var previousResult: AppActionResult = AppActionResult.Done,
    var afterClose: String = "Домой",
    var afterPrevious: String = "Почта",
) : ScreenApps {
    var closes = 0
    var previouses = 0

    override fun foreground(): String? = current

    override suspend fun close(): AppActionResult {
        closes++
        if (closeResult is AppActionResult.Done) current = afterClose
        return closeResult
    }

    override suspend fun previous(): AppActionResult {
        previouses++
        if (previousResult is AppActionResult.Done) current = afterPrevious
        return previousResult
    }
}

class FakeRecorder(
    var startResult: RecordResult = RecordResult.Started,
    var stopResult: StopResult = StopResult.NotRecording,
) : ScreenRecorder {
    var recording = false
    var starts = 0
    var stops = 0

    override fun isRecording(): Boolean = recording

    override suspend fun start(): RecordResult {
        starts++
        if (startResult is RecordResult.Started) recording = true
        return startResult
    }

    override suspend fun stop(): StopResult {
        stops++
        recording = false
        return stopResult
    }
}

class FakeUnread(var count: Int? = 0) : UnreadSource {
    var asked: String? = null

    override fun unreadCount(contact: String): Int? {
        asked = contact
        return count
    }
}

class FakeStt : SpeechToText {
    private val _events = MutableSharedFlow<SttEvent>(extraBufferCapacity = 16)
    override val events: Flow<SttEvent> = _events.asSharedFlow()

    override var listening: Boolean = false
        private set

    var starts = 0
    var helds = 0
    var stops = 0
    var cancels = 0

    override fun start(language: String) {
        starts++
        listening = true
    }

    override fun startHeld(language: String) {
        helds++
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

/** Настройка синтеза: список голосов и громкость, как их отдаёт движок. */
class FakeVoiceSettings(
    var voices: List<String> = listOf("ru-RU-x-voice1", "ru-RU-x-voice2"),
    var known: Boolean = true,
    var level: Int = 80,
) : VoiceSettings {
    var selected: String? = null

    override fun voices(): List<String> = voices

    override fun selectVoice(name: String?): Boolean {
        if (name != null && (!known || !voices.contains(name))) return false
        selected = name
        return true
    }

    override fun selectedVoice(): String? = selected

    override fun volume(): Int = level

    override fun setVolume(percent: Int): Int {
        level = percent.coerceIn(0, 100)
        return level
    }
}

/**
 * Сквозная сборка: настоящие ядро, разбор и локальные инструменты,
 * системные и доступность — на двойниках.
 */
class Harness(
    val now: LocalDateTime = LocalDateTime.of(2026, 12, 30, 9, 0),
    val gateConfig: GateConfig = GateConfig(),
    cancelHandler: CancelHandler? = null,
    exportSink: ExportSink = FileExportSink(
        File(System.getProperty("java.io.tmpdir"), "jarvis-app-export"),
    ),
) {
    val clock = FixedClock(now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
    val store = InMemoryLocalStore()
    val journal = LastEntryJournal(InMemoryJournal())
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

    val toggles = FakeToggles()
    val dnd = FakeDnd()
    val deviceInfo = FakeDeviceInfo()
    val settingsLauncher = FakeSettingsLauncher()
    val appLauncher = FakeAppLauncher()
    val contactEditor = FakeContactEditor()
    val notifications = FakeNotifications()
    val media = FakeMedia()
    val camera = FakeCamera()
    val gallery = FakeGallery()
    val location = FakeLocation()
    val navigator = FakeNavigator()
    val weather = FakeWeather()
    val worldClock = FakeWorldClock()
    val calendar = FakeCalendar()
    val permissions = FakePermissions()
    val screenReader = FakeScreenReader()
    val screenLocker = FakeScreenLocker()
    val screenApps = FakeScreenApps()
    val recorder = FakeRecorder()
    val unread = FakeUnread()
    val insight = InsightHub()
    val voice = VoiceHub()
    val exportSink: ExportSink = exportSink

    var ttsVolume = 50
    var listening = false
    var lastPhrase: String? = "Фонарик включён."
    var stopCalls = 0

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
        stage1b = Stage1bPorts(
            toggles = toggles,
            dnd = dnd,
            deviceInfo = deviceInfo,
            settings = settingsLauncher,
            apps = appLauncher,
            contactEditor = contactEditor,
            notifications = notifications,
            media = media,
            camera = camera,
            gallery = gallery,
            location = location,
            navigator = navigator,
            weather = weather,
            worldClock = worldClock,
            calendar = calendar,
            permissions = permissions,
            screenReader = screenReader,
            screenLocker = screenLocker,
            screenApps = screenApps,
            recorder = recorder,
            unread = unread,
            exportSink = exportSink,
            insight = insight,
            voice = voice,
        ),
        clock = clock,
        normalizer = NluNameNormalizer(),
    )

    val agent = buildAppAgent(registry, journal, nlu, clock, gateConfig)

    init {
        insight.bind(
            pending = { agent.pendingConfirmation()?.request?.prompt },
            last = {
                journal.lastEntry()?.let { entry ->
                    DecisionSnapshot(
                        phrase = entry.phrase,
                        parse = entry.parse,
                        confidence = entry.confidence,
                        level = entry.level,
                        decision = entry.decision,
                        result = entry.result,
                    )
                }
            },
        )
        voice.bind(
            stop = {
                stopCalls++
                listening = false
                "Больше не слушаю."
            },
            listening = { listening },
            repeat = { lastPhrase },
            volume = { ttsVolume },
            changeVolume = { delta ->
                ttsVolume = (ttsVolume + delta).coerceIn(0, 100)
                ttsVolume
            },
        )
    }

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
