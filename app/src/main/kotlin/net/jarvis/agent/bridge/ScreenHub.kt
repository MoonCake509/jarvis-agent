package net.jarvis.agent.bridge

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.jarvis.agent.tools.server.ScreenOpener

/**
 * Какой экран аналитики открыт: инструмент говорит, приложение рисует.
 * Экран открывается поверх главного экрана и закрывается кнопкой «Назад».
 */
class ScreenHub : ScreenOpener {

    private val current = MutableStateFlow<String?>(null)

    val screen: StateFlow<String?> = current.asStateFlow()

    override fun open(screen: String) {
        current.value = screen
    }

    fun close() {
        current.value = null
    }
}
