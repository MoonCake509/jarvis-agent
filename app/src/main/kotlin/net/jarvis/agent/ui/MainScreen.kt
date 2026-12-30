package net.jarvis.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.jarvis.agent.assistant.AssistantUiState

/**
 * Главный экран «Ореол»: сводка сверху, кнопка голоса снизу,
 * всё остальное — по запросу.
 */
@Composable
fun MainScreen(
    state: AssistantUiState,
    onPressStart: () -> Unit,
    onPressEnd: () -> Unit,
    onUndo: () -> Unit,
    onToggleDetails: () -> Unit,
    onOpenJournal: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onRequestShizuku: () -> Unit,
    exactAlarmGranted: Boolean,
    onOpenExactAlarmSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Neutral)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = JarvisSpace.Lg),
    ) {
        Spacer(modifier = Modifier.height(JarvisSpace.Xl))
        Text(text = state.summary.title, style = JarvisType.Display, color = JarvisColors.Primary)
        Spacer(modifier = Modifier.height(JarvisSpace.Sm))
        state.summary.lines.forEach { line ->
            Text(
                text = line,
                style = JarvisType.BodyLarge,
                color = JarvisColors.Secondary,
                modifier = Modifier.padding(top = JarvisSpace.Xs),
            )
        }
        if (!exactAlarmGranted) {
            Text(
                text = "Точные будильники выключены: будильник и таймер не сработают",
                style = JarvisType.Caption,
                color = JarvisColors.Tertiary,
                modifier = Modifier
                    .padding(top = JarvisSpace.Sm)
                    .clickable { onOpenExactAlarmSettings() },
            )
        }
        Text(
            text = if (state.detailsExpanded) "Скрыть" else "Показать ещё",
            style = JarvisType.Caption,
            color = JarvisColors.Muted,
            modifier = Modifier
                .padding(top = JarvisSpace.Md)
                .clickable { onToggleDetails() },
        )
        if (state.detailsExpanded) {
            Spacer(modifier = Modifier.height(JarvisSpace.Sm))
            state.summary.details.forEach { detail -> DetailRow(detail) }
            DetailRow("Журнал действий", onClick = onOpenJournal)
            DetailRow("Настройки", onClick = onOpenSettings)
            DetailRow("Служба доступности", onClick = onOpenAccessibility)
            DetailRow("Права Shizuku", onClick = onRequestShizuku)
            DetailRow(
                "Разрешение: точные будильники — " + if (exactAlarmGranted) "есть" else "нет",
                onClick = onOpenExactAlarmSettings,
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        if (state.result.isNotEmpty()) {
            Text(text = state.result, style = JarvisType.Body, color = JarvisColors.Primary)
            if (state.undoAvailable) {
                Spacer(modifier = Modifier.height(JarvisSpace.Sm))
                ActionButton(text = "Отменить", onClick = onUndo)
            }
            if (state.exactAlarmPermissionNeeded) {
                Spacer(modifier = Modifier.height(JarvisSpace.Sm))
                ActionButton(text = "Выдать разрешение", onClick = onOpenExactAlarmSettings)
            }
            Spacer(modifier = Modifier.height(JarvisSpace.Md))
        }

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            VoiceOrb(listening = state.listening, onPressStart = onPressStart, onPressEnd = onPressEnd)
        }
        Spacer(modifier = Modifier.height(JarvisSpace.Sm))
        Text(
            text = if (state.listening) state.partial.ifEmpty { "Слушаю" } else "Удерживай и говори",
            style = JarvisType.Caption,
            color = if (state.listening) JarvisColors.Tertiary else JarvisColors.Muted,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(JarvisSpace.Lg))
    }
}

/** Деталь по запросу: волосяная линия слева, текст справа. */
@Composable
private fun DetailRow(text: String, onClick: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = JarvisSpace.Xs)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
    ) {
        Box(
            modifier = Modifier
                .width(JarvisSize.Hairline)
                .height(20.dp)
                .background(JarvisColors.Hairline),
        )
        Spacer(modifier = Modifier.width(JarvisSpace.Sm))
        Text(text = text, style = JarvisType.Body, color = JarvisColors.Secondary)
    }
}

/** Кнопка действия: поверхность, радиус 10, высота 32. */
@Composable
fun ActionButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(JarvisSize.Control)
            .clip(RoundedCornerShape(JarvisShape.Sm))
            .background(JarvisColors.Surface)
            .clickable { onClick() }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = JarvisType.Caption, color = JarvisColors.Primary)
    }
}
