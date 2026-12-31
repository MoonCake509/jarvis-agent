package net.jarvis.agent.di

import net.jarvis.agent.core.Agent
import net.jarvis.agent.core.ClarificationResolver
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.Gate
import net.jarvis.agent.core.GateConfig
import net.jarvis.agent.core.Journal
import net.jarvis.agent.core.LowercaseNameNormalizer
import net.jarvis.agent.core.NameNormalizer
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.bridge.BridgeClarificationResolver
import net.jarvis.agent.bridge.LlmAskTool
import net.jarvis.agent.core.tools.AgentCancelTool
import net.jarvis.agent.core.tools.AgentForgetTool
import net.jarvis.agent.llm.LlmRouter
import net.jarvis.agent.nlu.Nlu
import net.jarvis.agent.telegram.TelegramClient
import net.jarvis.agent.telegram.TelegramDeleteTool
import net.jarvis.agent.telegram.TelegramForwardTool
import net.jarvis.agent.telegram.TelegramFromTool
import net.jarvis.agent.telegram.TelegramMarkReadTool
import net.jarvis.agent.telegram.TelegramPinTool
import net.jarvis.agent.telegram.TelegramReadTool
import net.jarvis.agent.telegram.TelegramReplyTool
import net.jarvis.agent.telegram.TelegramRevokeSessionTool
import net.jarvis.agent.telegram.TelegramSearchTool
import net.jarvis.agent.telegram.TelegramSendTool
import net.jarvis.agent.core.tools.AgentInsight
import net.jarvis.agent.core.tools.AgentPlanTool
import net.jarvis.agent.core.tools.AgentRepeatTool
import net.jarvis.agent.core.tools.AgentStopListeningTool
import net.jarvis.agent.core.tools.AgentTtsVolumeTool
import net.jarvis.agent.core.tools.AgentWhyTool
import net.jarvis.agent.core.tools.CalcTool
import net.jarvis.agent.core.tools.CancelHandler
import net.jarvis.agent.core.tools.CapabilitiesTool
import net.jarvis.agent.core.tools.DecisionSnapshot
import net.jarvis.agent.core.tools.JournalShowTool
import net.jarvis.agent.core.tools.VoiceControl
import net.jarvis.agent.tools.a11y.AppCloseTool
import net.jarvis.agent.tools.a11y.AppPreviousTool
import net.jarvis.agent.tools.a11y.ChatScreenshotTool
import net.jarvis.agent.tools.a11y.ScreenApps
import net.jarvis.agent.tools.a11y.ScreenCapture
import net.jarvis.agent.tools.a11y.ScreenDescribeTool
import net.jarvis.agent.tools.a11y.ScreenLockTool
import net.jarvis.agent.tools.a11y.ScreenReadTextTool
import net.jarvis.agent.tools.a11y.ScreenReader
import net.jarvis.agent.tools.a11y.ScreenLocker
import net.jarvis.agent.tools.a11y.ScreenRecordStartTool
import net.jarvis.agent.tools.a11y.ScreenRecordStopTool
import net.jarvis.agent.tools.a11y.ScreenRecorder
import net.jarvis.agent.tools.a11y.ScreenshotTool
import net.jarvis.agent.tools.a11y.UnreadSource
import net.jarvis.agent.tools.local.AlarmCreateTool
import net.jarvis.agent.tools.local.AlarmDisableTool
import net.jarvis.agent.tools.local.AlarmEnableTool
import net.jarvis.agent.tools.local.AlarmListTool
import net.jarvis.agent.tools.local.AlarmRemoveTool
import net.jarvis.agent.tools.local.AlarmScheduler
import net.jarvis.agent.tools.local.DataExportTool
import net.jarvis.agent.tools.local.ExportSink
import net.jarvis.agent.tools.local.ListAddTool
import net.jarvis.agent.tools.local.ListClearTool
import net.jarvis.agent.tools.local.ListCreateTool
import net.jarvis.agent.tools.local.ListRemoveTool
import net.jarvis.agent.tools.local.ListShowTool
import net.jarvis.agent.tools.local.LocalStore
import net.jarvis.agent.tools.local.NoteAppendTool
import net.jarvis.agent.tools.local.NoteCreateTool
import net.jarvis.agent.tools.local.NoteDeleteTool
import net.jarvis.agent.tools.local.NoteListTool
import net.jarvis.agent.tools.local.NoteRestoreTool
import net.jarvis.agent.tools.local.NoteSearchTool
import net.jarvis.agent.tools.local.ReminderCancelTool
import net.jarvis.agent.tools.local.ReminderCreateTool
import net.jarvis.agent.tools.local.ReminderListTool
import net.jarvis.agent.tools.local.ReminderSnoozeTool
import net.jarvis.agent.tools.local.TaskAddTool
import net.jarvis.agent.tools.local.TaskDeleteTool
import net.jarvis.agent.tools.local.TaskDoneTool
import net.jarvis.agent.tools.local.TaskListTool
import net.jarvis.agent.tools.local.TaskRescheduleTool
import net.jarvis.agent.tools.local.TimerCancelTool
import net.jarvis.agent.tools.local.TimerCreateTool
import net.jarvis.agent.tools.local.TimerListTool
import net.jarvis.agent.tools.system.AndroidVersionTool
import net.jarvis.agent.tools.system.AtmTool
import net.jarvis.agent.tools.system.ConnectedDevicesReader
import net.jarvis.agent.tools.system.ConnectedDevicesTool
import net.jarvis.agent.tools.system.AppLauncher
import net.jarvis.agent.tools.system.AppOpenTool
import net.jarvis.agent.tools.system.BatteryReader
import net.jarvis.agent.tools.system.BatteryStatusTool
import net.jarvis.agent.tools.system.BrightnessController
import net.jarvis.agent.tools.system.BrightnessTool
import net.jarvis.agent.tools.system.CalendarAddTool
import net.jarvis.agent.tools.system.CalendarCancelTool
import net.jarvis.agent.tools.system.CalendarMoveTool
import net.jarvis.agent.tools.system.CalendarProvider
import net.jarvis.agent.tools.system.CalendarQueryTool
import net.jarvis.agent.tools.system.CallAnswerTool
import net.jarvis.agent.tools.system.CallControl
import net.jarvis.agent.tools.system.CallDialTool
import net.jarvis.agent.tools.system.CallRejectTool
import net.jarvis.agent.tools.system.CameraPhotoTool
import net.jarvis.agent.tools.system.CameraPort
import net.jarvis.agent.tools.system.ContactAddTool
import net.jarvis.agent.tools.system.ContactDeleteTool
import net.jarvis.agent.tools.system.ContactDirectory
import net.jarvis.agent.tools.system.ContactEditor
import net.jarvis.agent.tools.system.ContactShowTool
import net.jarvis.agent.tools.system.DeviceInfoReader
import net.jarvis.agent.tools.system.Dialer
import net.jarvis.agent.tools.system.DndController
import net.jarvis.agent.tools.system.DndTool
import net.jarvis.agent.tools.system.FlashlightController
import net.jarvis.agent.tools.system.FlashlightTool
import net.jarvis.agent.tools.system.LocationProvider
import net.jarvis.agent.tools.system.LocationTool
import net.jarvis.agent.tools.system.MediaAction
import net.jarvis.agent.tools.system.MediaController
import net.jarvis.agent.tools.system.MediaTool
import net.jarvis.agent.tools.system.MemoryStatusTool
import net.jarvis.agent.tools.system.Navigator
import net.jarvis.agent.tools.system.NotificationCenter
import net.jarvis.agent.tools.system.NotificationReadTool
import net.jarvis.agent.tools.system.PermissionInspector
import net.jarvis.agent.tools.system.PermissionsTool
import net.jarvis.agent.tools.system.PhotoGallery
import net.jarvis.agent.tools.system.PlacesService
import net.jarvis.agent.tools.system.PhotosLastTool
import net.jarvis.agent.tools.system.RouteHomeTool
import net.jarvis.agent.tools.system.RotationController
import net.jarvis.agent.tools.system.RotationTool
import net.jarvis.agent.tools.system.SettingsLauncher
import net.jarvis.agent.tools.system.SmsSender
import net.jarvis.agent.tools.system.SmsSendTool
import net.jarvis.agent.tools.system.SettingsOpenTool
import net.jarvis.agent.tools.system.SystemToggle
import net.jarvis.agent.tools.system.SystemTogglePort
import net.jarvis.agent.tools.system.TimeZoneTool
import net.jarvis.agent.tools.system.ToggleTool
import net.jarvis.agent.tools.system.VolumeController
import net.jarvis.agent.tools.system.VolumeTool
import net.jarvis.agent.tools.system.WeatherService
import net.jarvis.agent.tools.system.WeatherTool
import net.jarvis.agent.tools.system.WifiController
import net.jarvis.agent.tools.system.WifiTool
import net.jarvis.agent.tools.system.WorldClock
import net.jarvis.agent.tools.system.WorldClockTool
import net.jarvis.agent.core.tools.AgentMemory
import net.jarvis.agent.core.tools.AgentMemoryTool
import net.jarvis.agent.telegram.TelegramSendChannelTool
import net.jarvis.agent.telegram.TelegramSendFileTool
import net.jarvis.agent.tools.a11y.BatteryUsageTool
import net.jarvis.agent.tools.a11y.OrderStatusTool
import net.jarvis.agent.tools.a11y.OrderTool
import net.jarvis.agent.tools.a11y.ScreenDriver
import net.jarvis.agent.tools.a11y.ScreenFindTool
import net.jarvis.agent.tools.a11y.ScreenInspector
import net.jarvis.agent.tools.a11y.ScreenShareTool
import net.jarvis.agent.tools.a11y.ScreenTranslateTool
import net.jarvis.agent.tools.a11y.SettingsModeTool
import net.jarvis.agent.tools.a11y.SkillControl
import net.jarvis.agent.tools.a11y.SkillRunner
import net.jarvis.agent.tools.a11y.StoreTool
import net.jarvis.agent.tools.a11y.SystemUpdateTool
import net.jarvis.agent.tools.a11y.TextTranslator
import net.jarvis.agent.tools.a11y.VideoCallTool
import net.jarvis.agent.tools.a11y.VoiceMessageTool
import net.jarvis.agent.tools.a11y.WhatsAppReplyTool
import net.jarvis.agent.tools.a11y.WhatsAppSendTool
import net.jarvis.agent.tools.system.CallLogReader
import net.jarvis.agent.tools.system.ClearDownloadsTool
import net.jarvis.agent.tools.system.CompressPhotoTool
import net.jarvis.agent.tools.system.CreateGeofenceTool
import net.jarvis.agent.tools.system.DeleteGeofenceTool
import net.jarvis.agent.tools.system.FileStore
import net.jarvis.agent.tools.system.FindFileTool
import net.jarvis.agent.tools.system.GeofenceRegistrar
import net.jarvis.agent.tools.system.GeofenceStore
import net.jarvis.agent.tools.system.ListGeofencesTool
import net.jarvis.agent.tools.system.ParkingMemory
import net.jarvis.agent.tools.system.ParkingWhereTool
import net.jarvis.agent.tools.system.PhotosSizeTool
import net.jarvis.agent.tools.system.RecentFilesTool
import net.jarvis.agent.tools.system.RememberPlaceTool
import net.jarvis.agent.tools.system.UnknownCallersTool

/**
 * Порты инструментов этапа 1б. Собраны в один класс, чтобы сборка реестра
 * не превращалась в двадцать отдельных параметров: на телефоне здесь адаптеры
 * модулей, в тестах — двойники.
 */
data class Stage1bPorts(
    val toggles: SystemTogglePort,
    val dnd: DndController,
    val deviceInfo: DeviceInfoReader,
    val settings: SettingsLauncher,
    val apps: AppLauncher,
    val contactEditor: ContactEditor,
    val notifications: NotificationCenter,
    val media: MediaController,
    val camera: CameraPort,
    val gallery: PhotoGallery,
    val location: LocationProvider,
    val navigator: Navigator,
    val weather: WeatherService,
    val worldClock: WorldClock,
    val calendar: CalendarProvider,
    val permissions: PermissionInspector,
    val screenReader: ScreenReader,
    val screenLocker: ScreenLocker,
    val screenApps: ScreenApps,
    val recorder: ScreenRecorder,
    val unread: UnreadSource,
    val exportSink: ExportSink,
    val insight: AgentInsight,
    val voice: VoiceControl,
)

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
    stage1b: Stage1bPorts,
    clock: Clock = SystemClock,
    normalizer: NameNormalizer = LowercaseNameNormalizer,
): ToolRegistry {
    val registry = ToolRegistry()

    // Блок 1: будильники, таймеры, напоминания, заметки, устройство, звонки, снимок.
    registry.register(AlarmCreateTool(store, scheduler, clock))
    registry.register(AlarmListTool(store))
    registry.register(AlarmDisableTool(store, scheduler, clock))
    registry.register(AlarmEnableTool(store, scheduler))
    registry.register(AlarmRemoveTool(store, scheduler))
    registry.register(TimerCreateTool(store, scheduler, clock))
    registry.register(TimerCancelTool(store, scheduler))
    registry.register(TimerListTool(store))
    registry.register(ReminderCreateTool(store, scheduler, clock))
    registry.register(ReminderCancelTool(store, scheduler, clock))
    registry.register(ReminderListTool(store, clock))
    registry.register(NoteCreateTool(store, clock))
    registry.register(NoteDeleteTool(store, clock))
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

    // Этап 1б: задачи, списки, заметки, напоминания, экспорт данных.
    registry.register(TaskAddTool(store, clock))
    registry.register(TaskDoneTool(store))
    registry.register(TaskListTool(store, clock))
    registry.register(TaskRescheduleTool(store))
    registry.register(TaskDeleteTool(store))
    registry.register(ListAddTool(store, clock))
    registry.register(ListShowTool(store))
    registry.register(ListClearTool(store))
    registry.register(ListCreateTool(store))
    registry.register(ListRemoveTool(store))
    registry.register(NoteListTool(store, clock))
    registry.register(NoteAppendTool(store, clock))
    registry.register(NoteRestoreTool(store))
    registry.register(NoteSearchTool(store))
    registry.register(ReminderSnoozeTool(store, scheduler))
    registry.register(DataExportTool(store, journal, stage1b.exportSink, clock))

    // Этап 1б: система, связь, медиа, навигация, информация, календарь.
    for (toggle in SystemToggle.entries) registry.register(ToggleTool(stage1b.toggles, toggle))
    registry.register(DndTool(stage1b.dnd))
    registry.register(MemoryStatusTool(stage1b.deviceInfo))
    registry.register(AndroidVersionTool(stage1b.deviceInfo))
    registry.register(PermissionsTool(stage1b.permissions))
    registry.register(SettingsOpenTool(stage1b.settings))
    registry.register(AppOpenTool(stage1b.apps))
    registry.register(ContactShowTool(contacts))
    registry.register(ContactAddTool(stage1b.contactEditor, contacts))
    registry.register(ContactDeleteTool(stage1b.contactEditor, contacts))
    registry.register(NotificationReadTool(stage1b.notifications, clock))
    for (action in MediaAction.entries) registry.register(MediaTool(stage1b.media, action))
    registry.register(CameraPhotoTool(stage1b.camera))
    registry.register(PhotosLastTool(stage1b.gallery))
    registry.register(LocationTool(stage1b.location))
    registry.register(RouteHomeTool(stage1b.navigator))
    registry.register(WeatherTool(stage1b.weather))
    registry.register(WorldClockTool(stage1b.worldClock))
    registry.register(CalendarQueryTool(stage1b.calendar))
    registry.register(CalendarAddTool(stage1b.calendar))
    registry.register(CalendarMoveTool(stage1b.calendar))
    registry.register(CalendarCancelTool(stage1b.calendar))

    // Этап 1б: экран и приложения.
    registry.register(ScreenDescribeTool(stage1b.screenReader))
    registry.register(ScreenReadTextTool(stage1b.screenReader))
    registry.register(ScreenLockTool(stage1b.screenLocker))
    registry.register(ChatScreenshotTool(capture, stage1b.screenReader, stage1b.unread, normalizer))
    registry.register(ScreenRecordStartTool(stage1b.recorder))
    registry.register(ScreenRecordStopTool(stage1b.recorder))
    registry.register(AppCloseTool(stage1b.screenApps))
    registry.register(AppPreviousTool(stage1b.screenApps))

    // Этап 1б: расчёты и управление агентом.
    registry.register(CalcTool())
    registry.register(AgentPlanTool(stage1b.insight))
    registry.register(AgentWhyTool(stage1b.insight))
    registry.register(AgentRepeatTool(stage1b.voice))
    registry.register(AgentTtsVolumeTool(stage1b.voice))
    registry.register(AgentStopListeningTool(stage1b.voice))
    registry.register(CapabilitiesTool(registry))
    return registry
}

fun buildAgent(
    registry: ToolRegistry,
    journal: Journal,
    clock: Clock = SystemClock,
    gateConfig: GateConfig = GateConfig(),
    clarifications: ClarificationResolver? = null,
): Agent = Agent(registry, journal, clock, Gate(registry, gateConfig), clarifications = clarifications)

/**
 * Сборка агента приложения: с резолвером уточнений, чтобы короткий ответ
 * продолжал начатую команду (ADR-078). Без резолвера «через минуту» после
 * «Поставь будильник» даёт «Не понял» (найдено приёмкой на эмуляторе, блок 10).
 */
fun buildAppAgent(
    registry: ToolRegistry,
    journal: Journal,
    nlu: Nlu,
    clock: Clock = SystemClock,
    gateConfig: GateConfig = GateConfig(),
): Agent = buildAgent(registry, journal, clock, gateConfig, BridgeClarificationResolver(nlu))

/**
 * Отмена из голоса: останавливает микрофон и синтез.
 * Сборщик реестра и контроллер связываются через этот хаб.
 */
class CancelHub : CancelHandler {

    private var stopVoice: () -> Unit = {}
    private var idle: () -> Boolean = { true }
    private var stopSkill: () -> Boolean = { false }

    fun bind(stopVoice: () -> Unit, idle: () -> Boolean) {
        this.stopVoice = stopVoice
        this.idle = idle
    }

    /**
     * Отмена навыка: «Отмена» и «Стоп» останавливают шаги навыка, который
     * сейчас идёт. true — навык шёл и остановлен.
     */
    fun bindSkill(stop: () -> Boolean) {
        this.stopSkill = stop
    }

    override fun cancel(): String {
        val stopped = stopSkill()
        stopVoice()
        return if (stopped) "Остановил навык. Дальше ничего не делаю." else "Отменил. Ничего не делаю."
    }

    override fun isIdle(): Boolean = idle()
}

/** Ответы агента о себе: «что собираешься делать» и «почему так решил». */
class InsightHub : AgentInsight {

    private var pending: () -> String? = { null }
    private var last: () -> DecisionSnapshot? = { null }

    fun bind(pending: () -> String?, last: () -> DecisionSnapshot?) {
        this.pending = pending
        this.last = last
    }

    override fun pendingPlan(): String? = pending()

    override fun lastDecision(): DecisionSnapshot? = last()
}

/** Голос агента: микрофон и синтез появляются позже сборки реестра. */
class VoiceHub : VoiceControl {

    private var stop: () -> String = { "Голос уже выключен." }
    private var listening: () -> Boolean = { false }
    private var repeat: () -> String? = { null }
    private var volume: () -> Int? = { null }
    private var changeVolume: (Int) -> Int? = { null }

    fun bind(
        stop: () -> String,
        listening: () -> Boolean,
        repeat: () -> String?,
        volume: () -> Int?,
        changeVolume: (Int) -> Int?,
    ) {
        this.stop = stop
        this.listening = listening
        this.repeat = repeat
        this.volume = volume
        this.changeVolume = changeVolume
    }

    override fun stopListening(): String = stop()

    override fun isListening(): Boolean = listening()

    override fun repeatLast(): String? = repeat()

    override fun volumeLevel(): Int? = volume()

    override fun setVolumeDelta(delta: Int): Int? = changeVolume(delta)
}

/**
 * Порты этапа 2: Telegram, SMS, банкоматы, подключённые устройства и модель.
 * На телефоне здесь адаптеры модулей, в тестах — двойники.
 */
data class Stage2Ports(
    val telegram: TelegramClient,
    val sms: SmsSender,
    val places: PlacesService,
    val devices: ConnectedDevicesReader,
    val router: LlmRouter? = null,
)

/**
 * Инструменты этапа 2. Реестр блоков 1–2 не меняется: новые команды добавляются
 * отдельной функцией, поэтому старые сборки и тесты остаются как есть.
 */
fun registerStage2(
    registry: ToolRegistry,
    journal: Journal,
    contacts: ContactDirectory,
    worldClock: WorldClock,
    stage2: Stage2Ports,
) {
    registry.register(AgentForgetTool(journal))
    registry.register(TelegramReadTool(stage2.telegram))
    registry.register(TelegramFromTool(stage2.telegram))
    registry.register(TelegramSendTool(stage2.telegram))
    registry.register(TelegramReplyTool(stage2.telegram))
    registry.register(TelegramForwardTool(stage2.telegram))
    registry.register(TelegramDeleteTool(stage2.telegram))
    registry.register(TelegramMarkReadTool(stage2.telegram))
    registry.register(TelegramPinTool(stage2.telegram))
    registry.register(TelegramSearchTool(stage2.telegram))
    registry.register(TelegramRevokeSessionTool(stage2.telegram))
    registry.register(SmsSendTool(contacts, stage2.sms))
    registry.register(AtmTool(stage2.places))
    registry.register(TimeZoneTool(worldClock))
    registry.register(ConnectedDevicesTool(stage2.devices))
    val router = stage2.router
    if (router != null) registry.register(LlmAskTool(router))
}

/**
 * Порты этапа 3: навыки для чужих приложений, геозоны, файлы, неизвестные
 * звонящие, парковка, Telegram и память о владельце. На телефоне здесь
 * адаптеры модулей, в тестах — двойники.
 */
data class Stage3Ports(
    val driver: ScreenDriver,
    val translator: TextTranslator,
    /** Отмена навыка голосом приходит через этот флаг. */
    val skillControl: SkillControl,
    val geofences: GeofenceStore,
    val geofenceRegistrar: GeofenceRegistrar,
    val files: FileStore,
    val callLog: CallLogReader,
    val parking: ParkingMemory,
    val location: LocationProvider,
    val telegram: TelegramClient,
    val memory: AgentMemory,
)

/**
 * Инструменты этапа 3. Реестр блоков 1–2 не меняется: новые команды добавляются
 * отдельной функцией, поэтому старые сборки и тесты остаются как есть.
 */
fun registerStage3(
    registry: ToolRegistry,
    capture: ScreenCapture,
    stage3: Stage3Ports,
    clock: Clock = SystemClock,
) {
    val runner = SkillRunner(stage3.driver, clock, control = stage3.skillControl)
    val inspector = ScreenInspector(stage3.driver)

    // Навыки для чужих приложений: WhatsApp, настройки, магазин, заказ, система.
    registry.register(WhatsAppSendTool(runner))
    registry.register(WhatsAppReplyTool(runner))
    registry.register(VoiceMessageTool(runner))
    registry.register(VideoCallTool(runner))
    registry.register(SettingsModeTool(runner))
    registry.register(StoreTool(runner))
    registry.register(OrderTool(runner))
    registry.register(SystemUpdateTool(runner))
    registry.register(BatteryUsageTool(runner))

    // Экран вне навыка: только чтение, без действий.
    registry.register(ScreenFindTool(inspector))
    registry.register(ScreenTranslateTool(inspector, stage3.translator))
    registry.register(OrderStatusTool(inspector))
    registry.register(ScreenShareTool(capture))

    // Геозоны, файлы, неизвестные звонящие и парковка.
    registry.register(RememberPlaceTool(stage3.location, stage3.geofences))
    registry.register(CreateGeofenceTool(stage3.geofences, stage3.geofenceRegistrar))
    registry.register(ListGeofencesTool(stage3.geofences))
    registry.register(DeleteGeofenceTool(stage3.geofences, stage3.geofenceRegistrar))
    registry.register(RecentFilesTool(stage3.files))
    registry.register(FindFileTool(stage3.files))
    registry.register(PhotosSizeTool(stage3.files))
    registry.register(ClearDownloadsTool(stage3.files))
    registry.register(CompressPhotoTool(stage3.files))
    registry.register(UnknownCallersTool(stage3.callLog))
    registry.register(ParkingWhereTool(stage3.parking))

    // Telegram этапа 3 и память о владельце.
    registry.register(TelegramSendFileTool(stage3.telegram))
    registry.register(TelegramSendChannelTool(stage3.telegram))
    registry.register(AgentMemoryTool(stage3.memory))
}
