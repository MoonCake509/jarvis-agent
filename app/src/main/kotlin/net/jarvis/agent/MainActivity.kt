package net.jarvis.agent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import net.jarvis.agent.ui.StubScreen

/**
 * Точка входа блока 0: один экран-заглушка на Compose.
 * Экран ассистента, плитка и запуск по долгому нажатию питания появятся на этапе 1.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            StubScreen()
        }
    }
}
