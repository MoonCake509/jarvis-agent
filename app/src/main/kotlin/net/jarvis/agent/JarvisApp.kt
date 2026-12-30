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
import net.jarvis.agent.bridge.IntentFactory
import net.jarvis.agent.bridge.NluNameNormalizer
import net.jarvis.agent.bridge.SummaryProvider
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.di.CancelHub
import net.jarvis.agent.di.buildAgent
import net.jarvis.agent.di.buildRegistry
import net.jarvis.agent.nlu.Nlu
import net.jarvis.agent.tools.a11y.android.AccessibilityScreenCapture
import net.jarvis.agent.tools.local.AlarmScheduler
import net.jarvis.agent.tools.local.LocalStore
import net.jarvis.agent.tools.local.android.SystemAlarmScheduler
import net.jarvis.agent.tools.local.db.JarvisDatabase
import net.jarvis.agent.tools.local.db.RoomJournal
import net.jarvis.agent.tools.local.db.RoomLocalStore
import net.jarvis.agent.tools.system.CallState
import net.jarvis.agent.tools.system.android.AndroidBatteryReader
import net.jarvis.agent.tools.system.android.AndroidBrightnessController
import net.jarvis.agent.tools.system.android.AndroidCallControl
import net.jarvis.agent.tools.system.android.AndroidContactDirectory
import net.jarvis.agent.tools.system.android.AndroidDialer
import net.jarvis.agent.tools.system.android.AndroidFlashlightController
import net.jarvis.agent.tools.system.android.AndroidRotationController
import net.jarvis.agent.tools.system.android.AndroidVolumeController
import net.jarvis.agent.tools.system.android.ShizukuWifiController
import net.jarvis.agent.voice.android.AndroidSpeechRecognizer
import net.jarvis.agent.voice.android.SystemTextToSpeech

class JarvisApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Сборка приложения: база, инструменты, агент и голосовая петля. */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext
    private val database = JarvisDatabase.build(appContext)
    private val dao = database.dao()

    val store: LocalStore = RoomLocalStore(dao)
    val journal = RoomJournal(dao)
    val scheduler: AlarmScheduler = SystemAlarmScheduler(appContext)

    private val callControl = AndroidCallControl(appContext)
    private val cancelHub = CancelHub()
    private val battery = AndroidBatteryReader(appContext)

    private val registry = buildRegistry(
        store = store,
        scheduler = scheduler,
        journal = journal,
        flashlight = AndroidFlashlightController(appContext),
        battery = battery,
        volume = AndroidVolumeController(appContext),
        wifi = ShizukuWifiController(appContext),
        brightness = AndroidBrightnessController(appContext),
        rotation = AndroidRotationController(appContext),
        contacts = AndroidContactDirectory(appContext, NluNameNormalizer()),
        dialer = AndroidDialer(appContext, callControl),
        callControl = callControl,
        capture = AccessibilityScreenCapture(appContext),
        cancelHandler = cancelHub,
    )

    private val agent = buildAgent(registry, journal, SystemClock)

    val controller = AssistantController(
        agent = agent,
        nlu = Nlu(),
        factory = IntentFactory(),
        stt = AndroidSpeechRecognizer(appContext),
        tts = SystemTextToSpeech(appContext),
        journal = journal,
        summary = SummaryProvider(store, battery, SystemClock),
        deviceState = { deviceState(appContext, callControl) },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )

    init {
        cancelHub.bind(controller::stopVoice, controller::isIdle)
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
