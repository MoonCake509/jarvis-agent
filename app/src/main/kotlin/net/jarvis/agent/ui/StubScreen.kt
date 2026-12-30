package net.jarvis.agent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private val Background = Color(0xFF0B0D10)
private val OnBackground = Color(0xFFE8EAED)
private val Muted = Color(0xFF9AA0A6)

private val JarvisDark = darkColorScheme(
    background = Background,
    onBackground = OnBackground,
    surface = Background,
    onSurface = OnBackground,
)

/**
 * Экран-заглушка блока 0: подтверждает, что Compose собирается и запускается.
 * Настоящий главный экран придёт из design/ и DESIGN.md на этапе 1.
 */
@Composable
fun StubScreen() {
    MaterialTheme(colorScheme = JarvisDark) {
        Surface(modifier = Modifier.fillMaxSize(), color = Background) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "Джарвис",
                    style = MaterialTheme.typography.headlineMedium,
                    color = OnBackground,
                )
                Text(
                    text = "Блок 0: каркас собран. Голос и сводка появятся на этапе 1.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}
