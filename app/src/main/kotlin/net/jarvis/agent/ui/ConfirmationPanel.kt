package net.jarvis.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import net.jarvis.agent.assistant.ConfirmationUi
import net.jarvis.agent.core.ConfirmMode

/**
 * Экран подтверждения: что прочитано вслух, уровень и кнопки ответа.
 * Ответить можно и голосом — кнопка голоса остаётся на месте.
 */
@Composable
fun ConfirmationPanel(
    confirmation: ConfirmationUi,
    listening: Boolean,
    partial: String,
    onYes: () -> Unit,
    onNo: () -> Unit,
    onPressStart: () -> Unit,
    onPressEnd: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Neutral)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = JarvisSpace.Lg),
        verticalArrangement = Arrangement.Bottom,
    ) {
        Text(
            text = if (confirmation.mode == ConfirmMode.YES) {
                "Уровень " + confirmation.level + " · жду «да»"
            } else {
                "Уровень " + confirmation.level + " · отсчёт"
            },
            style = JarvisType.Caption,
            color = JarvisColors.Muted,
        )
        Spacer(modifier = Modifier.height(JarvisSpace.Sm))
        Text(text = confirmation.prompt, style = JarvisType.BodyLarge, color = JarvisColors.Primary)
        Spacer(modifier = Modifier.height(JarvisSpace.Md))
        Row(horizontalArrangement = Arrangement.spacedBy(JarvisSpace.Sm)) {
            if (confirmation.mode == ConfirmMode.YES) {
                ActionButton(text = "Да", onClick = onYes)
            }
            ActionButton(text = "Отмена", onClick = onNo)
        }
        Spacer(modifier = Modifier.height(JarvisSpace.Lg))
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            VoiceOrb(listening = listening, onPressStart = onPressStart, onPressEnd = onPressEnd)
        }
        Spacer(modifier = Modifier.height(JarvisSpace.Sm))
        Text(
            text = if (listening) partial.ifEmpty { "Слушаю" } else "Скажи «да» или «отмена»",
            style = JarvisType.Caption,
            color = if (listening) JarvisColors.Tertiary else JarvisColors.Muted,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(JarvisSpace.Lg))
    }
}
