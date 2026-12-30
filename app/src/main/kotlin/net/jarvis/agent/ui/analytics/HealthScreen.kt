package net.jarvis.agent.ui.analytics

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import net.jarvis.agent.ui.JarvisColors
import net.jarvis.agent.ui.JarvisType

/** Экран «Здоровье»: шаги, сон и вес. */
@Composable
fun HealthScreen(loader: AnalyticsLoader, onBack: () -> Unit) {
    var state by remember { mutableStateOf<HealthState>(HealthState.Loading) }
    var reloads by remember { mutableIntStateOf(0) }
    LaunchedEffect(reloads) { state = loader.health() }
    HealthScreen(state = state, onBack = onBack, onReload = { reloads += 1 })
}

@Composable
fun HealthScreen(state: HealthState, onBack: () -> Unit, onReload: () -> Unit) {
    AnalyticsScaffold(title = "Здоровье", onBack = onBack) {
        when (state) {
            is HealthState.Loading -> item { LoadingBlock() }
            is HealthState.Failed -> item { FailedBlock(state.message, onReload) }
            is HealthState.Ready -> healthBody(state.value)
        }
    }
}

private fun LazyListScope.healthBody(value: HealthUiState) {
    item {
        Text(
            text = "Данные за " + Format.date(value.date),
            style = JarvisType.BodyLarge,
            color = JarvisColors.Secondary,
        )
    }
    item { SectionTitle("За день") }
    item { MetricRow("Шаги", value.steps.toString()) }
    item { MetricRow("Сон", Format.hours(value.sleepHours)) }
    item { MetricRow("Вес", value.weightKg?.let { Format.number(it) + " кг" } ?: "нет данных") }
    item { MetricRow("Пульс", value.pulseAvg?.let { it.toString() + " уд/мин" } ?: "нет данных") }
    item { MetricRow("Калории", Format.number(value.calories) + " ккал") }
    item { MetricRow("Вода", value.waterMl.toString() + " мл") }

    item { SectionTitle("Шаги за неделю") }
    item {
        if (value.stepsTrend.isEmpty()) Hint("Записей за неделю нет.") else TrendBars(value.stepsTrend)
    }
    item { SectionTitle("Сон за неделю") }
    item {
        if (value.sleepTrend.isEmpty()) Hint("Записей за неделю нет.") else TrendBars(value.sleepTrend)
    }
    item { SectionTitle("Вес за месяц") }
    item {
        if (value.weightTrend.isEmpty()) {
            Hint("Записей веса нет.")
        } else {
            TrendBars(value.weightTrend)
            Hint(weightLine(value.weightDelta))
        }
    }
}

private fun weightLine(delta: Double?): String = when {
    delta == null -> "Изменение веса неизвестно."
    delta == 0.0 -> "Вес не изменился."
    delta < 0 -> "Минус " + Format.number(-delta) + " кг за месяц."
    else -> "Плюс " + Format.number(delta) + " кг за месяц."
}
