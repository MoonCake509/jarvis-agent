package net.jarvis.agent.ui.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.jarvis.agent.ui.ActionButton
import net.jarvis.agent.ui.JarvisColors
import net.jarvis.agent.ui.JarvisShape
import net.jarvis.agent.ui.JarvisSize
import net.jarvis.agent.ui.JarvisSpace
import net.jarvis.agent.ui.JarvisType

private const val MAX_BARS = 31
private val BAR_HEIGHT = 96.dp

/**
 * Общая рамка экранов аналитики: заголовок, список и кнопка «Назад».
 * Цвета, размеры и радиусы — только из токенов DESIGN.md.
 */
@Composable
internal fun AnalyticsScaffold(
    title: String,
    onBack: () -> Unit,
    content: LazyListScope.() -> Unit,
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
        Text(text = title, style = JarvisType.Display, color = JarvisColors.Primary)
        Spacer(modifier = Modifier.height(JarvisSpace.Md))
        LazyColumn(modifier = Modifier.weight(1f), content = content)
        Spacer(modifier = Modifier.height(JarvisSpace.Sm))
        Text(
            text = "Назад",
            style = JarvisType.Caption,
            color = JarvisColors.Muted,
            modifier = Modifier
                .clickable { onBack() }
                .padding(vertical = JarvisSpace.Sm),
        )
        Spacer(modifier = Modifier.height(JarvisSpace.Lg))
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text = text,
        style = JarvisType.BodyLarge,
        color = JarvisColors.Primary,
        modifier = Modifier.padding(top = JarvisSpace.Md, bottom = JarvisSpace.Xs),
    )
}

@Composable
internal fun Hint(text: String) {
    Text(
        text = text,
        style = JarvisType.Caption,
        color = JarvisColors.Muted,
        modifier = Modifier.padding(vertical = JarvisSpace.Xs),
    )
}

@Composable
internal fun LoadingBlock() {
    Hint("Загружаю данные с сервера…")
}

@Composable
internal fun FailedBlock(message: String, onReload: () -> Unit) {
    Text(
        text = message,
        style = JarvisType.Body,
        color = JarvisColors.Secondary,
        modifier = Modifier.padding(vertical = JarvisSpace.Sm),
    )
    ActionButton(text = "Повторить", onClick = onReload)
}

/** Строка «показатель — значение». */
@Composable
internal fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = JarvisSpace.Xs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = JarvisType.Body, color = JarvisColors.Secondary)
        Text(text = value, style = JarvisType.Body, color = JarvisColors.Primary)
    }
}

/** Столбики по дням: высота — доля от максимума, подписи — даты краёв. */
@Composable
internal fun TrendBars(points: List<TrendPoint>) {
    val shown = points.takeLast(MAX_BARS)
    val max = shown.maxOfOrNull { it.value } ?: 0.0
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(BAR_HEIGHT),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(JarvisSpace.Xs),
        ) {
            shown.forEach { point ->
                val fraction = if (max > 0.0) (point.value / max).toFloat() else 0f
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height((BAR_HEIGHT * fraction).coerceAtLeast(JarvisSize.Hairline))
                        .background(JarvisColors.Tertiary, RoundedCornerShape(JarvisShape.Sm)),
                )
            }
        }
        Spacer(modifier = Modifier.height(JarvisSpace.Xs))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = Format.date(shown.firstOrNull()?.date.orEmpty()),
                style = JarvisType.Caption,
                color = JarvisColors.Muted,
            )
            Text(
                text = Format.date(shown.lastOrNull()?.date.orEmpty()),
                style = JarvisType.Caption,
                color = JarvisColors.Muted,
            )
        }
    }
}

/** Разделитель в списке. */
@Composable
internal fun Hairline() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(JarvisSize.Hairline)
            .background(JarvisColors.Hairline),
    )
}
