package net.jarvis.agent

import android.Manifest
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.health.connect.client.PermissionController
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.jarvis.agent.assistant.AssistantController
import net.jarvis.agent.assistant.AssistantRole
import net.jarvis.agent.core.JarvisLog
import net.jarvis.agent.debug.DebugActions
import net.jarvis.agent.debug.DebugEntry
import net.jarvis.agent.debug.DebugExtras
import net.jarvis.agent.settings.SettingsController
import net.jarvis.agent.health.HealthConnectSource
import net.jarvis.agent.telegram.TelegramAuthStep
import net.jarvis.agent.telegram.TelegramGateway
import net.jarvis.agent.tools.a11y.android.ProjectionHub
import net.jarvis.agent.tools.server.ScreenOpener
import net.jarvis.agent.tools.system.android.ShizukuAccess
import net.jarvis.agent.ui.ConfirmationPanel
import net.jarvis.agent.ui.JournalScreen
import net.jarvis.agent.ui.MainScreen
import net.jarvis.agent.ui.SettingsScreen
import net.jarvis.agent.ui.TelegramLoginScreen
import net.jarvis.agent.ui.analytics.AnalyticsLoader
import net.jarvis.agent.ui.analytics.FinanceScreen
import net.jarvis.agent.ui.analytics.HealthScreen
import net.jarvis.agent.ui.analytics.MailScreen
import androidx.lifecycle.lifecycleScope

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as JarvisApp).container
        val projectionManager = getSystemService(MediaProjectionManager::class.java)
        setContent {
            var settingsVersion by remember { mutableIntStateOf(0) }
            var pendingConsent by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }

            val permissions = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions(),
            ) { }
            LaunchedEffect(Unit) { permissions.launch(RUNTIME_PERMISSIONS) }

            var exactAlarmGranted by remember { mutableStateOf(container.scheduler.canScheduleExactAlarms()) }

            val exactAlarmSettings = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult(),
            ) { exactAlarmGranted = container.scheduler.canScheduleExactAlarms() }

            val folderPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocumentTree(),
            ) { uri: Uri? ->
                if (uri == null) return@rememberLauncherForActivityResult
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                } catch (e: Exception) {
                    // доступ не сохранится — папку придётся выбрать заново
                }
                container.settingsController.setExportFolder(uri.toString())
                settingsVersion += 1
            }

            val statementPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument(),
            ) { uri: Uri? ->
                if (uri == null) return@rememberLauncherForActivityResult
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (e: Exception) {
                    // доступ не сохранится — файл придётся выбрать заново
                }
                container.settingsController.setStatementUri(uri.toString())
                settingsVersion += 1
            }

            val projection = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                val data = result.data
                var granted = false
                if (result.resultCode == RESULT_OK && data != null && projectionManager != null) {
                    try {
                        ProjectionHub.store(projectionManager.getMediaProjection(result.resultCode, data))
                        granted = ProjectionHub.hasToken()
                    } catch (e: Exception) {
                        // система отозвала согласие — инструмент скажет об этом
                    }
                }
                val callback = pendingConsent
                pendingConsent = null
                callback?.invoke(granted)
            }

            LaunchedEffect(Unit) {
                ProjectionHub.consentRequester = { onResult ->
                    val intent = projectionManager?.createScreenCaptureIntent()
                    if (intent == null) {
                        onResult(false)
                    } else {
                        pendingConsent = onResult
                        projection.launch(intent)
                    }
                }
            }

            val assistantRole = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult(),
            ) { settingsVersion += 1 }

            val scope = rememberCoroutineScope()

            val healthPermissions = rememberLauncherForActivityResult(
                PermissionController.createRequestPermissionResultContract(),
            ) {
                scope.launch {
                    container.refreshHealthStatus()
                    settingsVersion += 1
                }
            }
            val tinyAsrProgress by container.tinyAsrProgress.collectAsState()

            val openScreen by container.screens.screen.collectAsState()

            JarvisRoot(
                controller = container.controller,
                settings = container.settingsController,
                settingsVersion = settingsVersion,
                analytics = container.analytics,
                openScreen = openScreen,
                onCloseScreen = container.screens::close,
                onOpenAccessibility = { openAccessibilitySettings() },
                onRequestShizuku = { ShizukuAccess.request() },
                exactAlarmGranted = exactAlarmGranted,
                onOpenExactAlarmSettings = {
                    runCatching { exactAlarmSettings.launch(exactAlarmIntent()) }
                },
                onPickExportFolder = { folderPicker.launch(null) },
                onPickStatement = { statementPicker.launch(STATEMENT_MIME_TYPES) },
                onRequestAssistant = {
                    val intent = AssistantRole.requestIntent(this@MainActivity)
                    if (intent != null) assistantRole.launch(intent)
                },
                tinyAsrProgress = tinyAsrProgress,
                onSttEngineChange = { engine ->
                    container.settingsController.setSttEngine(engine)
                    settingsVersion += 1
                },
                onDownloadTinyAsr = {
                    scope.launch {
                        container.tinyAsr.download()
                        settingsVersion += 1
                    }
                },
                telegram = container.telegram,
                onRequestHealth = {
                    if (container.health.installed()) {
                        runCatching { healthPermissions.launch(HealthConnectSource.PERMISSIONS) }
                    } else {
                        JarvisLog.i("health", "Health Connect не установлен: запрос разрешений не отправлен")
                        settingsVersion += 1
                    }
                },
            )
        }
        handleDebugIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDebugIntent(intent)
    }

    /**
     * Отладочный вход фразой (ADR-079): работает только в debug-сборке.
     * Фраза, ответ «да/нет» и отмена приходят extras intent — так приёмка
     * обходится без микрофона.
     */
    private fun handleDebugIntent(intent: Intent?) {
        if (intent == null) return
        val extras = DebugExtras(
            phrase = intent.getStringExtra(DebugEntry.EXTRA_PHRASE),
            answer = intent.getStringExtra(DebugEntry.EXTRA_ANSWER),
            cancel = intent.getStringExtra(DebugEntry.EXTRA_CANCEL)
                ?: if (intent.getBooleanExtra(DebugEntry.EXTRA_CANCEL, false)) "voice" else null,
        )
        val done = DebugEntry.handle(BuildConfig.DEBUG, extras, debugActions)
        if (done > 0) JarvisLog.i("debug", "отладочный вход: команд " + done)
        if (BuildConfig.DEBUG) handleTinyAsrDebug(intent)
    }

    /**
     * Отладочная проверка офлайн-распознавания (блок 18): по extras
     * `jarvis_tinyasr` — самопроверка нативной части, по `jarvis_tinyasr_download` —
     * скачивание модели и проверка после него. Результат уходит в журнал.
     */
    private fun handleTinyAsrDebug(intent: Intent) {
        val download = intent.getStringExtra(EXTRA_TINYASR_DOWNLOAD)
        val check = intent.getStringExtra(EXTRA_TINYASR)
        if (download.isNullOrBlank() && check.isNullOrBlank()) return
        val launcher = (application as JarvisApp).container.tinyAsr
        lifecycleScope.launch {
            if (!download.isNullOrBlank()) {
                val failure = launcher.download()
                JarvisLog.i("tinyasr", "скачивание модели: " + (failure ?: "готово"))
            }
            if (!check.isNullOrBlank() || !download.isNullOrBlank()) {
                JarvisLog.i("tinyasr", launcher.selfCheck())
            }
        }
    }

    private val debugActions: DebugActions by lazy {
        val controller = (application as JarvisApp).container.controller
        object : DebugActions {
            override fun submit(phrase: String) = controller.submit(phrase)
            override fun answerYes() = controller.answerYes()
            override fun answerNo() = controller.answerNo()
            override fun stopVoice() = controller.stopVoice()
            override fun undo() = controller.undo()
        }
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    /**
     * Системный экран выдачи точных будильников. На Android 12+ это
     * «Будильники и напоминания», на более старых — карточка приложения.
     */
    private fun exactAlarmIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + packageName))
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName))
        }

    private companion object {
        const val EXTRA_TINYASR = "jarvis_tinyasr"
        const val EXTRA_TINYASR_DOWNLOAD = "jarvis_tinyasr_download"

        val STATEMENT_MIME_TYPES: Array<String> = arrayOf(
            "text/csv",
            "text/comma-separated-values",
            "text/plain",
            "application/octet-stream",
            "*/*",
        )

        val RUNTIME_PERMISSIONS: Array<String> = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.WRITE_CONTACTS)
            add(Manifest.permission.READ_PHONE_STATE)
            add(Manifest.permission.ANSWER_PHONE_CALLS)
            add(Manifest.permission.READ_CALL_LOG)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.READ_CALENDAR)
            add(Manifest.permission.WRITE_CALENDAR)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // До Android 13 разрешения на уведомления нет: уведомления идут без него.
                add(Manifest.permission.POST_NOTIFICATIONS)
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    // Android 14+: владелец может открыть только выбранные фото.
                    add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                }
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }.toTypedArray()
    }
}

/** Экраны: подтверждение, аналитика, журнал, настройки и главный экран «Ореол». */
@Composable
fun JarvisRoot(
    controller: AssistantController,
    settings: SettingsController,
    settingsVersion: Int,
    analytics: AnalyticsLoader,
    openScreen: String?,
    onCloseScreen: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onRequestShizuku: () -> Unit,
    exactAlarmGranted: Boolean,
    onOpenExactAlarmSettings: () -> Unit,
    onPickExportFolder: () -> Unit,
    onPickStatement: () -> Unit,
    onRequestAssistant: () -> Unit,
    tinyAsrProgress: String,
    onSttEngineChange: (String) -> Unit,
    onDownloadTinyAsr: () -> Unit,
    telegram: TelegramGateway,
    onRequestHealth: () -> Unit,
) {
    val state by controller.state.collectAsState()
    var journalOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var settingsState by remember { mutableStateOf(settings.state()) }
    LaunchedEffect(settingsVersion, settingsOpen) {
        if (settingsOpen) settingsState = settings.state()
    }
    var telegramOpen by remember { mutableStateOf(false) }
    var telegramStep by remember { mutableStateOf(TelegramAuthStep.NONE) }
    var telegramStatus by remember { mutableStateOf("") }
    LaunchedEffect(telegramOpen) {
        while (telegramOpen) {
            telegramStep = telegram.step()
            telegramStatus = telegram.status()
            delay(700)
        }
    }
    val confirmation = state.confirmation
    when {
        confirmation != null -> ConfirmationPanel(
            confirmation = confirmation,
            listening = state.listening,
            partial = state.partial,
            onYes = controller::answerYes,
            onNo = controller::answerNo,
            onPressStart = controller::startListening,
            onPressEnd = controller::stopListening,
        )
        openScreen == ScreenOpener.FINANCE -> FinanceScreen(loader = analytics, onBack = onCloseScreen)
        openScreen == ScreenOpener.HEALTH -> HealthScreen(loader = analytics, onBack = onCloseScreen)
        openScreen == ScreenOpener.MAIL -> MailScreen(loader = analytics, onBack = onCloseScreen)
        journalOpen -> JournalScreen(
            entries = state.journal,
            onBack = { journalOpen = false },
        )
        telegramOpen -> {
            val keys = telegram.keys()
            TelegramLoginScreen(
                step = telegramStep,
                status = telegramStatus,
                apiId = keys.first,
                // Сохранённый api_hash в поле не подставляем: он лежит в Keystore.
                apiHash = "",
                onSaveKeys = { id, hash -> telegram.saveKeys(id, hash) },
                onSubmit = { value -> telegram.submit(value) },
                onRevoke = { telegram.revoke() },
                onBack = {
                    telegramOpen = false
                    settingsState = settings.state()
                },
            )
        }
        settingsOpen -> SettingsScreen(
            state = settingsState,
            onBack = { settingsOpen = false },
            onSelectVoice = { name ->
                settings.selectVoice(name)
                settingsState = settings.state()
            },
            onVolumeDelta = { delta ->
                settings.volumeDelta(delta)
                settingsState = settings.state()
            },
            onStrictChange = { strict ->
                settings.setStrict(strict)
                settingsState = settings.state()
            },
            onPickExportFolder = onPickExportFolder,
            onExportNow = {
                settingsOpen = false
                controller.submit("Экспортируй мои данные")
            },
            onSaveLlm = { baseUrl, model, token ->
                settings.saveLlm(baseUrl, model, token)
                settingsState = settings.state()
            },
            onSaveServer = { baseUrl, token ->
                settings.saveServer(baseUrl, token)
                settingsState = settings.state()
            },
            onPickStatement = onPickStatement,
            onSyncEnabledChange = { enabled ->
                settings.setSyncEnabled(enabled)
                settingsState = settings.state()
            },
            onSyncIntervalChange = { minutes ->
                settings.setSyncInterval(minutes)
                settingsState = settings.state()
            },
            onSaveHome = { baseUrl, token ->
                settings.saveHome(baseUrl, token)
                settingsState = settings.state()
            },
            onQuietChange = { enabled, from, to ->
                settings.setQuietHours(enabled, from, to)
                settingsState = settings.state()
            },
            onRequestAssistant = onRequestAssistant,
            onSttEngineChange = { engine ->
                settings.setSttEngine(engine)
                settingsState = settings.state()
            },
            onDownloadTinyAsr = onDownloadTinyAsr,
            tinyAsrProgress = tinyAsrProgress,
            onOpenTelegram = { telegramOpen = true },
            onRequestHealth = onRequestHealth,
        )
        else -> MainScreen(
            state = state,
            onPressStart = controller::startListening,
            onPressEnd = controller::stopListening,
            onUndo = controller::undo,
            onToggleDetails = controller::toggleDetails,
            onOpenJournal = { journalOpen = true },
            onOpenSettings = {
                settingsState = settings.state()
                settingsOpen = true
            },
            onOpenAccessibility = onOpenAccessibility,
            onRequestShizuku = onRequestShizuku,
            exactAlarmGranted = exactAlarmGranted,
            onOpenExactAlarmSettings = onOpenExactAlarmSettings,
        )
    }
}
