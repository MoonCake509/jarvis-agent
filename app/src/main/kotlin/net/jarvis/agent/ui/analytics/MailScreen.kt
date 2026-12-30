package net.jarvis.agent.ui.analytics

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import net.jarvis.agent.ui.ActionButton
import net.jarvis.agent.ui.JarvisColors
import net.jarvis.agent.ui.JarvisSpace
import net.jarvis.agent.ui.JarvisType

/** Экран «Почта»: список писем и поиск по нему. */
@Composable
fun MailScreen(loader: AnalyticsLoader, onBack: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var applied by remember { mutableStateOf("") }
    var state by remember { mutableStateOf<MailState>(MailState.Loading) }
    var reloads by remember { mutableIntStateOf(0) }
    LaunchedEffect(applied, reloads) { state = loader.mail(applied) }
    MailScreen(
        state = state,
        query = query,
        onQueryChange = { query = it },
        onSearch = { applied = query },
        onBack = onBack,
        onReload = { reloads += 1 },
    )
}

@Composable
fun MailScreen(
    state: MailState,
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onBack: () -> Unit,
    onReload: () -> Unit,
) {
    AnalyticsScaffold(title = "Почта", onBack = onBack) {
        item {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                label = { Text("Поиск по письмам") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(JarvisSpace.Xs))
            ActionButton(text = "Найти", onClick = onSearch)
        }
        when (state) {
            is MailState.Loading -> item { LoadingBlock() }
            is MailState.Failed -> item { FailedBlock(state.message, onReload) }
            is MailState.Ready -> {
                val value = state.value
                item {
                    Hint(
                        (if (value.query.isEmpty()) "Последние письма" else "Поиск: «" + value.query + "»") +
                            ". Писем: " + value.messages.size + ", непрочитанных: " + value.unread,
                    )
                }
                if (value.messages.isEmpty()) {
                    item { Hint("Писем нет.") }
                } else {
                    items(value.messages) { row -> MailLine(row) }
                }
            }
        }
    }
}

@Composable
private fun MailLine(row: MailRow) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = JarvisSpace.Sm),
    ) {
        Text(
            text = row.subject.ifBlank { "Без темы" },
            style = JarvisType.Body,
            color = if (row.unread) JarvisColors.Primary else JarvisColors.Secondary,
        )
        Text(
            text = row.from + " · " + Format.date(row.date) + (if (row.hasAttachments) " · вложение" else ""),
            style = JarvisType.Caption,
            color = JarvisColors.Muted,
        )
        if (row.snippet.isNotBlank()) {
            Spacer(modifier = Modifier.height(JarvisSpace.Xs))
            Text(text = row.snippet, style = JarvisType.Caption, color = JarvisColors.Secondary)
        }
        Spacer(modifier = Modifier.height(JarvisSpace.Xs))
        Hairline()
    }
}
