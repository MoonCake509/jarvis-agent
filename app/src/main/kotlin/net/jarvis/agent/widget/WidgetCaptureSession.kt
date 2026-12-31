package net.jarvis.agent.widget

import net.jarvis.agent.assistant.AssistantUiState

data class WidgetCaptureSnapshot(
    val listening: Boolean,
    val partial: String,
    val result: String,
    val confirmationPrompt: String?,
) {
    companion object {
        fun from(state: AssistantUiState): WidgetCaptureSnapshot = WidgetCaptureSnapshot(
            listening = state.listening,
            partial = state.partial,
            result = state.result,
            confirmationPrompt = state.confirmation?.prompt,
        )
    }
}

/**
 * Решает, когда виджету пора показать ответ. После старта прослушивания
 * состояние должно выйти из listening в result или в вопрос подтверждения;
 * старый result или старый вопрос от прошлой сессии ответом не считаются.
 */
class WidgetCaptureSession(initial: WidgetCaptureSnapshot) {

    private val initialResult: String = initial.result
    private val initialPrompt: String? = initial.confirmationPrompt
    private var sawListening: Boolean = false
    private var finishedText: String? = null

    fun onState(snapshot: WidgetCaptureSnapshot): String? {
        if (finishedText != null) return null
        if (snapshot.listening) {
            sawListening = true
            return null
        }
        val prompt = snapshot.confirmationPrompt
        if (prompt != null && (sawListening || prompt != initialPrompt)) {
            finishedText = prompt
            return prompt
        }
        val result = snapshot.result
        if (result.isNotBlank() && (sawListening || result != initialResult)) {
            finishedText = result
            return result
        }
        return null
    }
}
