package net.jarvis.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import net.jarvis.agent.core.JournalEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Журнал действий агента: фраза, решение, уровень, результат. */
@Composable
fun JournalScreen(entries: List<JournalEntry>, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Neutral)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = JarvisSpace.Lg),
    ) {
        Spacer(modifier = Modifier.height(JarvisSpace.Xl))
        Text(text = "Журнал действий", style = JarvisType.Display, color = JarvisColors.Primary)
        Spacer(modifier = Modifier.height(JarvisSpace.Md))
        if (entries.isEmpty()) {
            Text(text = "Журнал пуст.", style = JarvisType.BodyLarge, color = JarvisColors.Secondary)
        } else {
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(entries) { entry -> JournalRow(entry) }
            }
        }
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
private fun JournalRow(entry: JournalEntry) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = JarvisSpace.Sm),
    ) {
        Text(text = entry.phrase, style = JarvisType.Body, color = JarvisColors.Primary)
        Text(
            text = time(entry.timestampMillis) + " · уровень " + entry.level + " · " + entry.decision,
            style = JarvisType.Caption,
            color = JarvisColors.Muted,
        )
        Text(text = entry.result, style = JarvisType.Caption, color = JarvisColors.Secondary)
    }
}

private fun time(millis: Long): String =
    SimpleDateFormat("HH:mm", Locale.forLanguageTag("ru")).format(Date(millis))
