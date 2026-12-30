package net.jarvis.agent

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import net.jarvis.agent.assistant.AssistantController
import net.jarvis.agent.tools.system.android.ShizukuAccess
import net.jarvis.agent.ui.ConfirmationPanel
import net.jarvis.agent.ui.JournalScreen
import net.jarvis.agent.ui.MainScreen

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as JarvisApp).container
        setContent {
            val launcher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions(),
            ) { }
            LaunchedEffect(Unit) { launcher.launch(RUNTIME_PERMISSIONS) }
            JarvisRoot(
                controller = container.controller,
                onOpenAccessibility = { openAccessibilitySettings() },
                onRequestShizuku = { ShizukuAccess.request() },
            )
        }
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private companion object {
        val RUNTIME_PERMISSIONS = arrayOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.CAMERA,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.READ_CALL_LOG,
        )
    }
}

/** Три экрана: подтверждение, журнал и главный экран «Ореол». */
@Composable
fun JarvisRoot(
    controller: AssistantController,
    onOpenAccessibility: () -> Unit,
    onRequestShizuku: () -> Unit,
) {
    val state by controller.state.collectAsState()
    var journalOpen by remember { mutableStateOf(false) }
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
        journalOpen -> JournalScreen(
            entries = state.journal,
            onBack = { journalOpen = false },
        )
        else -> MainScreen(
            state = state,
            onPressStart = controller::startListening,
            onPressEnd = controller::stopListening,
            onUndo = controller::undo,
            onToggleDetails = controller::toggleDetails,
            onOpenJournal = { journalOpen = true },
            onOpenAccessibility = onOpenAccessibility,
            onRequestShizuku = onRequestShizuku,
        )
    }
}
