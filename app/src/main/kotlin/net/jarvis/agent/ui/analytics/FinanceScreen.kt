package net.jarvis.agent.ui.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import net.jarvis.agent.ui.JarvisColors
import net.jarvis.agent.ui.JarvisSize
import net.jarvis.agent.ui.JarvisSpace
import net.jarvis.agent.ui.JarvisType

/** Экран «Финансы»: сводка за период, категории и динамика по дням. */
@Composable
fun FinanceScreen(loader: AnalyticsLoader, period: String = "month", onBack: () -> Unit) {
    var state by remember { mutableStateOf<FinanceState>(FinanceState.Loading) }
    var reloads by remember { mutableIntStateOf(0) }
    LaunchedEffect(period, reloads) { state = loader.finance(period) }
    FinanceScreen(state = state, onBack = onBack, onReload = { reloads += 1 })
}

@Composable
fun FinanceScreen(state: FinanceState, onBack: () -> Unit, onReload: () -> Unit) {
    AnalyticsScaffold(title = "Финансы", onBack = onBack) {
        when (state) {
            is FinanceState.Loading -> item { LoadingBlock() }
            is FinanceState.Failed -> item { FailedBlock(state.message, onReload) }
            is FinanceState.Ready -> financeBody(state.value)
        }
    }
}

private fun LazyListScope.financeBody(value: FinanceUiState) {
    item {
        Text(text = value.label, style = JarvisType.BodyLarge, color = JarvisColors.Secondary)
        Spacer(modifier = Modifier.height(JarvisSpace.Xs))
        Text(text = Format.money(value.total), style = JarvisType.Display, color = JarvisColors.Primary)
        Spacer(modifier = Modifier.height(JarvisSpace.Xs))
        Hint("Операций: " + value.count + deltaLine(value))
    }
    item { SectionTitle("Динамика по дням") }
    item {
        if (value.trend.isEmpty()) {
            Hint("Динамика недоступна: сервер не отдал операции за период.")
        } else {
            TrendBars(value.trend)
        }
    }
    item { SectionTitle("Категории") }
    if (value.categories.isEmpty()) {
        item { Hint("Расходов за период нет.") }
    } else {
        items(value.categories) { row -> CategoryLine(row) }
    }
}

@Composable
private fun CategoryLine(row: FinanceCategoryRow) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = JarvisSpace.Xs),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = row.category, style = JarvisType.Body, color = JarvisColors.Primary)
            Text(text = Format.money(row.amount), style = JarvisType.Body, color = JarvisColors.Secondary)
        }
        Spacer(modifier = Modifier.height(JarvisSpace.Xs))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(JarvisSize.Hairline)
                .background(JarvisColors.Hairline),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(row.sharePercent.coerceIn(0.0, 100.0).toFloat() / 100f)
                .height(JarvisSize.Hairline)
                .background(JarvisColors.Tertiary),
        )
        Hint(Format.percent(row.sharePercent) + " от расходов")
    }
}

private fun deltaLine(value: FinanceUiState): String {
    val percent = value.deltaPercent ?: return ""
    val previous = value.previousTotal ?: return ""
    if (percent == 0.0) return ". Как в прошлом периоде: " + Format.money(previous)
    val direction = if (percent > 0) "больше" else "меньше"
    return ". К прошлому периоду (" + Format.money(previous) + ") — " + direction +
        " на " + Format.percent(Math.abs(percent))
}
