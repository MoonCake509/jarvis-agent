package net.jarvis.agent

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import net.jarvis.agent.assistant.AssistantController
import net.jarvis.agent.bridge.AppAttachmentSink
import net.jarvis.agent.bridge.AppNoteSource
import net.jarvis.agent.bridge.AppReminderPort
import net.jarvis.agent.bridge.AppServerSettings
import net.jarvis.agent.bridge.IntentFactory
import net.jarvis.agent.bridge.LastEntryJournal
import net.jarvis.agent.bridge.NotificationUnreadSource
import net.jarvis.agent.bridge.NluNameNormalizer
import net.jarvis.agent.bridge.SafStatementSource
import net.jarvis.agent.bridge.ScreenHub
import net.jarvis.agent.bridge.SummaryProvider
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.GateConfig
import net.jarvis.agent.core.JarvisLog
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.core.tools.DecisionSnapshot
import net.jarvis.agent.di.CancelHub
import net.jarvis.agent.di.InsightHub
import net.jarvis.agent.di.Stage1bPorts
import net.jarvis.agent.di.Stage2Ports
import net.jarvis.agent.di.Stage3Ports
import net.jarvis.agent.di.Stage4Ports
import net.jarvis.agent.di.VoiceHub
import net.jarvis.agent.di.buildAgent
import net.jarvis.agent.di.buildRegistry
import net.jarvis.agent.di.registerStage2
import net.jarvis.agent.di.registerStage3
import net.jarvis.agent.di.registerStage4
import net.jarvis.agent.export.SafExportSink
import net.jarvis.agent.log.LogcatSink
import net.jarvis.agent.nlu.Nlu
import net.jarvis.agent.server.HttpJarvisServerClient
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.server.ServerSettings
import net.jarvis.agent.settings.AppLlmSettings
import net.jarvis.agent.settings.KeystoreTokenStore
import net.jarvis.agent.settings.SettingsController
import net.jarvis.agent.settings.SettingsStore
import net.jarvis.agent.settings.SharedPreferencesSettingsStore
import net.jarvis.agent.settings.TokenStore
import net.jarvis.agent.settings.serverTokenStore
import net.jarvis.agent.tools.a11y.SkillControl
import net.jarvis.agent.tools.a11y.android.A11yScreenApps
import net.jarvis.agent.tools.a11y.android.A11yScreenLocker
import net.jarvis.agent.tools.a11y.android.A11yScreenDriver
import net.jarvis.agent.tools.a11y.android.A11yScreenReader
import net.jarvis.agent.tools.a11y.android.AccessibilityScreenCapture
import net.jarvis.agent.tools.a11y.android.MediaProjectionRecorder
import net.jarvis.agent.tools.local.AlarmScheduler
import net.jarvis.agent.tools.local.LocalStore
import net.jarvis.agent.tools.local.android.SystemAlarmScheduler
import net.jarvis.agent.tools.local.db.JarvisDatabase
import net.jarvis.agent.tools.local.db.RoomJournal
import net.jarvis.agent.tools.local.db.RoomLocalStore
import net.jarvis.agent.tools.system.CallState
import net.jarvis.agent.tools.system.android.AndroidAppLauncher
import net.jarvis.agent.tools.system.android.AndroidBatteryReader
import net.jarvis.agent.tools.system.android.AndroidBrightnessController
import net.jarvis.agent.tools.system.android.AndroidCalendarProvider
import net.jarvis.agent.tools.system.android.AndroidCallControl
import net.jarvis.agent.tools.system.android.AndroidCamera
import net.jarvis.agent.tools.system.android.AndroidContactDirectory
import net.jarvis.agent.tools.system.android.AndroidContactEditor
import net.jarvis.agent.tools.system.android.AndroidDeviceInfo
import net.jarvis.agent.tools.system.android.AndroidDialer
import net.jarvis.agent.tools.system.android.AndroidDndController
import net.jarvis.agent.tools.system.android.AndroidFlashlightController
import net.jarvis.agent.tools.system.android.AndroidLocationProvider
import net.jarvis.agent.tools.system.android.AndroidMediaController
import net.jarvis.agent.tools.system.android.AndroidNavigator
import net.jarvis.agent.tools.system.android.AndroidNotificationCenter
import net.jarvis.agent.tools.system.android.AndroidPermissionInspector
import net.jarvis.agent.tools.system.android.AndroidPhotoGallery
import net.jarvis.agent.tools.system.android.AndroidRotationController
import net.jarvis.agent.tools.system.android.AndroidSettingsLauncher
import net.jarvis.agent.tools.system.android.AndroidVolumeController
import net.jarvis.agent.tools.system.android.AndroidCallLogReader
import net.jarvis.agent.tools.system.android.AndroidFileStore
import net.jarvis.agent.tools.system.android.AndroidGeofenceRegistrar
import net.jarvis.agent.tools.system.android.AndroidGeofenceStore
import net.jarvis.agent.tools.system.android.AndroidParkingMemory
import net.jarvis.agent.tools.system.android.AndroidWorldClock
import net.jarvis.agent.tools.system.android.OpenMeteoWeather
import net.jarvis.agent.tools.system.android.ShizukuSystemToggles
import net.jarvis.agent.tools.system.android.ShizukuWifiController
import net.jarvis.agent.bridge.AppAgentMemory
import net.jarvis.agent.bridge.FallbackRouter
import net.jarvis.agent.bridge.LlmTextTranslator
import net.jarvis.agent.llm.HttpLlmClient
import net.jarvis.agent.llm.LlmLog
import net.jarvis.agent.llm.LlmLogSink
import net.jarvis.agent.llm.LlmRouter
import net.jarvis.agent.llm.LlmSettings
import net.jarvis.agent.telegram.NotConnectedTelegramClient
import net.jarvis.agent.tools.system.android.AndroidConnectedDevices
import net.jarvis.agent.tools.system.android.AndroidSms
import net.jarvis.agent.tools.system.android.OverpassPlaces
import net.jarvis.agent.ui.analytics.AnalyticsLoader
import net.jarvis.agent.voice.android.AndroidSpeechRecognizer
import net.jarvis.agent.voice.android.SystemTextToSpeech

class JarvisApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        JarvisLog.sink = LogcatSink()
        LlmLog.sink = JarvisLlmLogSink()
        container = AppContainer(this)
    }
}

/** Сборка приложения: база, инструменты, агент и голосовая петля. */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext
    private val database = JarvisDatabase.build(appContext)
    private val dao = database.dao()

    val settings: SettingsStore = SharedPreferencesSettingsStore(appContext)
    val store: LocalStore = RoomLocalStore(dao)
    val journal = LastEntryJournal(RoomJournal(dao))
    val scheduler: AlarmScheduler = SystemAlarmScheduler(appContext)

    private val callControl = AndroidCallControl(appContext)
    private val cancelHub = CancelHub()
    private val skillControl = SkillControl()
    private val insightHub = InsightHub()
    private val voiceHub = VoiceHub()
    private val battery = AndroidBatteryReader(appContext)
    private val normalizer = NluNameNormalizer()
    private val location = AndroidLocationProvider(appContext)
    private val gateConfig = GateConfig(strict = settings.load().strictMode)
    private val contacts = AndroidContactDirectory(appContext, normalizer)
    private val worldClock = AndroidWorldClock()

    val tokens: TokenStore = KeystoreTokenStore(appContext)
    val llmSettings: LlmSettings = AppLlmSettings(settings, tokens)
    private val llmRouter = LlmRouter(HttpLlmClient(llmSettings))

    /** Токен сервера Jarvis лежит в Keystore под отдельным ключом. */
    val serverTokens: TokenStore = serverTokenStore(appContext)
    val serverSettings: ServerSettings = AppServerSettings(settings, serverTokens)
    val serverClient: JarvisServerClient = HttpJarvisServerClient(serverSettings)
    val screens = ScreenHub()
    val analytics = AnalyticsLoader(serverClient)

    val tts = SystemTextToSpeech(appContext, settings.load().volume, settings.load().voice)
    val exportSink = SafExportSink(appContext, settings)

    private val capture = AccessibilityScreenCapture(appContext)
    private val telegramClient = NotConnectedTelegramClient()
    private val geofenceStore = AndroidGeofenceStore(appContext)

    val registry: ToolRegistry = buildRegistry(
        store = store,
        scheduler = scheduler,
        journal = journal,
        flashlight = AndroidFlashlightController(appContext),
        battery = battery,
        volume = AndroidVolumeController(appContext),
        wifi = ShizukuWifiController(appContext),
        brightness = AndroidBrightnessController(appContext),
        rotation = AndroidRotationController(appContext),
        contacts = contacts,
        dialer = AndroidDialer(appContext, callControl),
        callControl = callControl,
        capture = capture,
        cancelHandler = cancelHub,
        stage1b = Stage1bPorts(
            toggles = ShizukuSystemToggles(appContext),
            dnd = AndroidDndController(appContext),
            deviceInfo = AndroidDeviceInfo(appContext),
            settings = AndroidSettingsLauncher(appContext),
            apps = AndroidAppLauncher(appContext),
            contactEditor = AndroidContactEditor(appContext, normalizer),
            notifications = AndroidNotificationCenter(),
            media = AndroidMediaController(appContext),
            camera = AndroidCamera(appContext),
            gallery = AndroidPhotoGallery(appContext),
            location = location,
            navigator = AndroidNavigator(appContext),
            weather = OpenMeteoWeather(appContext, location),
            worldClock = worldClock,
            calendar = AndroidCalendarProvider(appContext),
            permissions = AndroidPermissionInspector(appContext),
            screenReader = A11yScreenReader(appContext),
            screenLocker = A11yScreenLocker(appContext),
            screenApps = A11yScreenApps(appContext),
            recorder = MediaProjectionRecorder(appContext),
            unread = NotificationUnreadSource(),
            exportSink = exportSink,
            insight = insightHub,
            voice = voiceHub,
        ),
        clock = SystemClock,
        normalizer = normalizer,
    )

    private val stage2Registered = registerStage2(
        registry = registry,
        journal = journal,
        contacts = contacts,
        worldClock = worldClock,
        stage2 = Stage2Ports(
            telegram = telegramClient,
            sms = AndroidSms(appContext),
            places = OverpassPlaces(appContext, location),
            devices = AndroidConnectedDevices(appContext),
            router = llmRouter,
        ),
    )

    private val stage3Registered = registerStage3(
        registry = registry,
        capture = capture,
        stage3 = Stage3Ports(
            driver = A11yScreenDriver(appContext),
            translator = LlmTextTranslator(llmRouter),
            skillControl = skillControl,
            geofences = geofenceStore,
            geofenceRegistrar = AndroidGeofenceRegistrar(appContext),
            files = AndroidFileStore(appContext),
            callLog = AndroidCallLogReader(appContext),
            parking = AndroidParkingMemory(appContext),
            location = location,
            telegram = telegramClient,
            memory = AppAgentMemory(journal, geofenceStore),
        ),
    )

    private val stage4Registered = registerStage4(
        registry = registry,
        stage4 = Stage4Ports(
            client = serverClient,
            reminders = AppReminderPort(store, scheduler, SystemClock),
            statements = SafStatementSource(appContext) { settings.load().statementUri },
            notes = AppNoteSource(store, journal),
            attachments = AppAttachmentSink(appContext),
            screens = screens,
            clock = SystemClock,
        ),
    )

    private val agent = buildAgent(registry, journal, SystemClock, gateConfig)

    val settingsController = SettingsController(settings, tts, gateConfig, registry, tokens, serverTokens)

    val controller = AssistantController(
        agent = agent,
        nlu = Nlu(),
        factory = IntentFactory(),
        stt = AndroidSpeechRecognizer(appContext),
        tts = tts,
        journal = journal,
        summary = SummaryProvider(store, battery, SystemClock),
        deviceState = { deviceState(appContext, callControl) },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        fallback = FallbackRouter(llmRouter, registry),
    )

    init {
        cancelHub.bind(controller::stopVoice, controller::isIdle)
        cancelHub.bindSkill { skillControl.cancel() }
        insightHub.bind(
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
        voiceHub.bind(
            stop = {
                controller.stopVoice()
                "Больше не слушаю."
            },
            listening = { controller.isListening() },
            repeat = { controller.lastSpoken() },
            volume = { tts.volume() },
            changeVolume = { delta -> tts.setVolume(tts.volume() + delta) },
        )
    }

    private fun deviceState(context: Context, control: AndroidCallControl): DeviceState = DeviceState(
        locked = keyguardLocked(context),
        offline = !networkAvailable(context),
        incomingCall = control.state() == CallState.RINGING,
    )

    private fun keyguardLocked(context: Context): Boolean {
        val manager = context.getSystemService(KeyguardManager::class.java) ?: return false
        return manager.isKeyguardLocked
    }

    private fun networkAvailable(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}

/** Факты о вызовах модели уходят в общий журнал диагностики: без токена и без текстов. */
private class JarvisLlmLogSink : LlmLogSink {

    override fun event(message: String) = JarvisLog.i("llm", message)
}
