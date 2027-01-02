package net.jarvis.agent

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import net.jarvis.agent.assistant.AndroidAssistantRoleStatus
import net.jarvis.agent.assistant.AssistantController
import net.jarvis.agent.bridge.AppAttachmentSink
import net.jarvis.agent.bridge.AppHomeSettings
import net.jarvis.agent.bridge.AppHomeTransport
import net.jarvis.agent.bridge.AppNoteSource
import net.jarvis.agent.bridge.AppReminderPort
import net.jarvis.agent.bridge.AppServerSettings
import net.jarvis.agent.bridge.AppSyncStateStore
import net.jarvis.agent.bridge.IntentFactory
import net.jarvis.agent.bridge.LastEntryJournal
import net.jarvis.agent.bridge.NotificationUnreadSource
import net.jarvis.agent.bridge.NluNameNormalizer
import net.jarvis.agent.bridge.SafStatementSource
import net.jarvis.agent.bridge.ScreenHub
import net.jarvis.agent.bridge.SharedPreferencesSyncPrefs
import net.jarvis.agent.bridge.SummaryProvider
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.GateConfig
import net.jarvis.agent.core.JarvisLog
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.core.tools.DecisionSnapshot
import net.jarvis.agent.di.CancelHub
import net.jarvis.agent.di.CleanupPorts
import net.jarvis.agent.di.InsightHub
import net.jarvis.agent.di.Stage1bPorts
import net.jarvis.agent.di.Stage2Ports
import net.jarvis.agent.di.Stage3Ports
import net.jarvis.agent.di.Stage4Ports
import net.jarvis.agent.di.Stage5Ports
import net.jarvis.agent.di.VoiceHub
import net.jarvis.agent.di.buildAppAgent
import net.jarvis.agent.di.buildRegistry
import net.jarvis.agent.di.registerStage2
import net.jarvis.agent.di.registerStage3
import net.jarvis.agent.di.registerStage4
import net.jarvis.agent.di.registerCleanup
import net.jarvis.agent.di.registerStage5
import net.jarvis.agent.export.SafExportSink
import net.jarvis.agent.health.HealthConnectSource
import net.jarvis.agent.health.HealthSummary
import net.jarvis.agent.health.registerHealth
import net.jarvis.agent.log.LogcatSink
import net.jarvis.agent.nlu.Nlu
import net.jarvis.agent.proactive.AndroidProactiveNotifier
import net.jarvis.agent.proactive.PrefsProactiveShownStore
import net.jarvis.agent.proactive.ProactivePlanner
import net.jarvis.agent.proactive.ProactiveRunner
import net.jarvis.agent.proactive.ProactiveWorker
import net.jarvis.agent.server.HttpJarvisServerClient
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.server.ServerSettings
import net.jarvis.agent.settings.AppLlmSettings
import net.jarvis.agent.settings.AppSettings
import net.jarvis.agent.settings.KeystoreTokenStore
import net.jarvis.agent.settings.SettingsController
import net.jarvis.agent.settings.SettingsStore
import net.jarvis.agent.settings.SharedPreferencesSettingsStore
import net.jarvis.agent.settings.TelegramSecrets
import net.jarvis.agent.settings.TokenStore
import net.jarvis.agent.settings.homeTokenStore
import net.jarvis.agent.settings.serverTokenStore
import net.jarvis.agent.settings.telegramApiHashStore
import net.jarvis.agent.sync.HttpSyncRemote
import net.jarvis.agent.sync.SyncEngine
import net.jarvis.agent.tools.a11y.SkillControl
import net.jarvis.agent.tools.a11y.android.A11yScreenApps
import net.jarvis.agent.tools.a11y.android.A11yScreenLocker
import net.jarvis.agent.tools.a11y.android.A11yScreenDriver
import net.jarvis.agent.tools.a11y.android.A11yScreenReader
import net.jarvis.agent.tools.a11y.android.AccessibilityScreenCapture
import net.jarvis.agent.tools.a11y.android.MediaProjectionRecorder
import net.jarvis.agent.tools.home.HomeAssistantHub
import net.jarvis.agent.tools.home.SmartHomeHub
import net.jarvis.agent.tools.local.AlarmScheduler
import net.jarvis.agent.tools.local.LocalStore
import net.jarvis.agent.tools.local.android.SystemAlarmScheduler
import net.jarvis.agent.tools.local.AesGcmExportCipher
import net.jarvis.agent.tools.local.EncryptingExportSink
import net.jarvis.agent.tools.local.db.DatabaseSecurity
import net.jarvis.agent.tools.local.db.EncryptedDatabaseOpener
import net.jarvis.agent.tools.local.db.JarvisDatabase
import net.jarvis.agent.tools.local.db.KeystoreDbKey
import net.jarvis.agent.tools.local.db.RoomJournal
import net.jarvis.agent.tools.local.db.RoomLocalStore
import net.jarvis.agent.tools.local.db.RoomSyncLocalPort
import net.jarvis.agent.tools.server.NoTrackerSource
import net.jarvis.agent.tools.system.CallState
import net.jarvis.agent.tools.system.android.AndroidAppLauncher
import net.jarvis.agent.tools.system.android.AndroidBatteryReader
import net.jarvis.agent.tools.system.android.AndroidBrightnessController
import net.jarvis.agent.tools.system.android.AndroidCalendarProvider
import net.jarvis.agent.tools.system.android.AndroidCallControl
import net.jarvis.agent.tools.system.android.AndroidCallLogReader
import net.jarvis.agent.tools.system.android.AndroidCamera
import net.jarvis.agent.tools.system.android.AndroidContactDirectory
import net.jarvis.agent.tools.system.android.AndroidContactEditor
import net.jarvis.agent.tools.system.android.AndroidDeviceInfo
import net.jarvis.agent.tools.system.android.AndroidDialer
import net.jarvis.agent.tools.system.android.AndroidDndController
import net.jarvis.agent.tools.system.android.AndroidFileStore
import net.jarvis.agent.tools.system.android.AndroidFlashlightController
import net.jarvis.agent.tools.system.android.AndroidGeofenceRegistrar
import net.jarvis.agent.tools.system.android.AndroidGeofenceStore
import net.jarvis.agent.tools.system.android.AndroidLocationProvider
import net.jarvis.agent.tools.system.android.AndroidMediaController
import net.jarvis.agent.tools.system.android.AndroidMusicLibrary
import net.jarvis.agent.tools.system.android.AndroidUsageStats
import net.jarvis.agent.tools.system.android.AndroidNavigator
import net.jarvis.agent.tools.system.android.AndroidNotificationCenter
import net.jarvis.agent.tools.system.android.AndroidParkingMemory
import net.jarvis.agent.tools.system.android.AndroidPermissionInspector
import net.jarvis.agent.tools.system.android.AndroidPhotoGallery
import net.jarvis.agent.tools.system.android.AndroidRotationController
import net.jarvis.agent.tools.system.android.AndroidSettingsLauncher
import net.jarvis.agent.tools.system.android.AndroidSms
import net.jarvis.agent.tools.system.android.AndroidVolumeController
import net.jarvis.agent.tools.system.android.AndroidWorldClock
import net.jarvis.agent.tools.system.android.OpenMeteoWeather
import net.jarvis.agent.tools.system.android.ShizukuSystemPower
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
import net.jarvis.agent.telegram.TelegramClientRouter
import net.jarvis.agent.telegram.TelegramGateway
import net.jarvis.agent.tools.system.android.AndroidConnectedDevices
import net.jarvis.agent.tools.system.android.OverpassPlaces
import net.jarvis.agent.stt.TinyAsrLauncher
import net.jarvis.agent.ui.analytics.AnalyticsLoader
import net.jarvis.agent.voice.SwitchingSpeechToText
import net.jarvis.agent.voice.android.AndroidSpeechRecognizer
import net.jarvis.agent.voice.android.SystemTextToSpeech
import net.jarvis.agent.work.SyncDecision
import net.jarvis.agent.work.SyncPlanner
import net.jarvis.agent.work.SyncWorker
import net.jarvis.agent.work.UpdatePolicy
import net.jarvis.agent.work.WorkManagerPeriodicQueue

class JarvisApp : Application() {

    /**
     * Контейнер строится при первом обращении, а не в onCreate: после
     * перезагрузки система поднимает процесс ради directBootAware-приёмника
     * будильника ещё до разблокировки, когда credential-encrypted хранилище
     * (настройки и база) недоступно. Ленивое создание не даёт приложению
     * упасть в этот момент и позволяет восстановить расписание из
     * device-protected кэша.
     */
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        JarvisLog.sink = LogcatSink()
        LlmLog.sink = JarvisLlmLogSink()
    }
}

/** Сборка приложения: база, инструменты, агент и голосовая петля. */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext
    /** База открывается с шифрованием SQLCipher; ключ — в AndroidKeyStore (блок 18). */
    private val opened = EncryptedDatabaseOpener.open(appContext)
    private val database = opened.database
    private val dao = database.dao()
    /** Ключ экспорта — тот же, что у базы; новый создаётся только если база не зашифрована. */
    private val dbKey = opened.key ?: (KeystoreDbKey.load(appContext) ?: KeystoreDbKey.create(appContext))

    /** Что показать в настройках о шифровании базы. */
    val databaseSecurity: String = when (val security = opened.security) {
        is DatabaseSecurity.Encrypted ->
            "База данных зашифрована (SQLCipher, ключ в AndroidKeyStore)."
        is DatabaseSecurity.MigratedToEncrypted ->
            "База данных переведена на шифрование (SQLCipher, ключ в AndroidKeyStore)."
        is DatabaseSecurity.Plaintext ->
            "ВНИМАНИЕ: база данных не зашифрована: " + security.reason
    }

    private val settingsStore = SharedPreferencesSettingsStore(appContext)
    val settings: SettingsStore = settingsStore
    /** api_hash Telegram — в Keystore; из настроек прежней версии переносится при первом чтении (блок 21, M4). */
    val telegramSecrets = TelegramSecrets(telegramApiHashStore(appContext), settingsStore)

    private val syncPrefs = SharedPreferencesSyncPrefs(
        appContext.getSharedPreferences("jarvis-state", Context.MODE_PRIVATE),
    )
    val syncState = AppSyncStateStore(settings, syncPrefs)
    private val deviceId = syncState.deviceId()

    val store: LocalStore = RoomLocalStore(dao, SystemClock, deviceId)
    val journal = LastEntryJournal(RoomJournal(dao, SystemClock, deviceId))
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
    private val callLogReader = AndroidCallLogReader(appContext)
    private val mediaController = AndroidMediaController(appContext)
    private val cameraPort = AndroidCamera(appContext)
    private val navigatorPort = AndroidNavigator(appContext)
    private val placesService = OverpassPlaces(appContext, location)
    private val musicLibrary = AndroidMusicLibrary(appContext)
    private val usageStats = AndroidUsageStats(appContext)
    private val systemPower = ShizukuSystemPower()

    val tokens: TokenStore = KeystoreTokenStore(appContext)
    val llmSettings: LlmSettings = AppLlmSettings(settings, tokens)
    private val llmRouter = LlmRouter(HttpLlmClient(llmSettings))

    /** Токен сервера Jarvis лежит в Keystore под отдельным ключом. */
    val serverTokens: TokenStore = serverTokenStore(appContext)
    val serverSettings: ServerSettings = AppServerSettings(settings, serverTokens)
    val serverClient: JarvisServerClient = HttpJarvisServerClient(serverSettings)
    val screens = ScreenHub()
    val analytics = AnalyticsLoader(serverClient)

    /** Токен умного дома — тоже отдельный ключ Keystore. */
    val homeTokens: TokenStore = homeTokenStore(appContext)
    private val homeSettings = AppHomeSettings(settings, homeTokens)
    private val homeHub: SmartHomeHub = HomeAssistantHub(AppHomeTransport(homeSettings), homeSettings)

    val syncEngine = SyncEngine(
        local = RoomSyncLocalPort(dao, deviceId, SystemClock),
        remote = HttpSyncRemote(serverClient),
        state = syncState,
        deviceId = deviceId,
        clock = SystemClock,
    )

    val tts = SystemTextToSpeech(appContext, settings.load().volume, settings.load().voice)
    val exportSink = EncryptingExportSink(SafExportSink(appContext, settings), AesGcmExportCipher(dbKey))

    /** Данные здоровья из Health Connect (блок 18, пункт 6). */
    val health = HealthConnectSource(appContext)
    private val healthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val capture = AccessibilityScreenCapture(appContext)
    /** Сеанс Telegram: библиотека стартует, когда в настройках есть ключи (блок 18, пункт 3). */
    val telegram = TelegramGateway(appContext, settings, telegramSecrets)
    private val telegramClient = TelegramClientRouter { telegram.client() }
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
            media = mediaController,
            camera = cameraPort,
            gallery = AndroidPhotoGallery(appContext),
            location = location,
            navigator = navigatorPort,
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
            places = placesService,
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
            callLog = callLogReader,
            parking = AndroidParkingMemory(appContext),
            location = location,
            telegram = telegramClient,
            memory = AppAgentMemory(geofenceStore),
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

    private val stage5Registered = registerStage5(
        registry = registry,
        stage5 = Stage5Ports(
            client = serverClient,
            hub = homeHub,
            engine = syncEngine,
            callHistory = callLogReader,
            tracker = NoTrackerSource,
            clock = SystemClock,
        ),
    )

    private val cleanupRegistered = registerCleanup(
        registry = registry,
        cleanup = CleanupPorts(
            power = systemPower,
            usage = usageStats,
            library = musicLibrary,
            media = mediaController,
            camera = cameraPort,
            navigator = navigatorPort,
            places = placesService,
            geofences = geofenceStore,
        ),
    )

    private val healthRegistered = registerHealth(registry, health)

    val proactive = ProactiveRunner(
        registry = registry,
        settings = settings,
        shown = PrefsProactiveShownStore(syncPrefs),
        notifier = AndroidProactiveNotifier(appContext),
        clock = SystemClock,
    )

    private val syncQueue = WorkManagerPeriodicQueue(appContext, SyncWorker::class.java)
    private val proactiveQueue = WorkManagerPeriodicQueue(appContext, ProactiveWorker::class.java)

    private val nlu = Nlu()
    private val agent = buildAppAgent(registry, journal, nlu, SystemClock, gateConfig)

    /** Офлайн-распознавание: нативная библиотека, модель на диске, выбор движка (блок 18). */
    val tinyAsr = TinyAsrLauncher(appContext)
    val tinyAsrProgress = tinyAsr.progress
    private val systemStt = AndroidSpeechRecognizer(appContext)
    val stt = SwitchingSpeechToText(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) {
        if (settings.load().sttEngine == AppSettings.STT_TINYASR) tinyAsr.recognizer() else systemStt
    }

    val settingsController = SettingsController(
        settings,
        tts,
        gateConfig,
        registry,
        tokens,
        serverTokens,
        homeTokens,
        syncState,
        ::applySyncSchedule,
        AndroidAssistantRoleStatus(appContext),
        databaseSecurity,
        tinyAsrStatus = { tinyAsr.status() },
        telegramStatusText = { telegram.summary() },
        healthStatusText = { HealthSummary.statusText(health.cachedStatus()) },
        telegramSecrets = telegramSecrets,
    )

    val controller = AssistantController(
        agent = agent,
        nlu = nlu,
        factory = IntentFactory(),
        stt = stt,
        tts = tts,
        journal = journal,
        summary = SummaryProvider(store, battery, SystemClock),
        deviceState = { deviceState(appContext, callControl) },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        fallback = FallbackRouter(llmRouter, registry),
    )

    /**
     * Применить настройки синхронизации к фоновой работе: включение и интервал.
     * Вызывается при старте приложения и сразу после изменения настроек.
     */
    fun applySyncSchedule() {
        val saved = settings.load()
        when (val decision = SyncPlanner.decide(
            saved.syncEnabled,
            saved.syncIntervalMinutes,
            syncState.appliedIntervalMinutes(),
        )) {
            is SyncDecision.Cancel -> {
                syncQueue.cancel(SyncPlanner.WORK_NAME)
                syncState.setAppliedIntervalMinutes(null)
            }
            is SyncDecision.Enqueue -> {
                syncQueue.enqueue(SyncPlanner.WORK_NAME, decision.intervalMinutes.toLong(), decision.policy)
                syncState.setAppliedIntervalMinutes(decision.intervalMinutes)
            }
        }
    }

    /** Обновить статус Health Connect для экрана настроек: разрешения читаются асинхронно. */
    suspend fun refreshHealthStatus() {
        health.refresh()
    }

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
        applySyncSchedule()
        proactiveQueue.enqueue(ProactivePlanner.WORK_NAME, ProactivePlanner.INTERVAL_MINUTES, UpdatePolicy.KEEP)
        healthScope.launch { health.refresh() }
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
