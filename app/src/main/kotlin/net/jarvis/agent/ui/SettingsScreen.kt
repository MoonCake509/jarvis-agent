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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.jarvis.agent.settings.SettingsUiState

/**
 * Экран настроек: голос и громкость синтеза, режим подтверждений, папка экспорта
 * и разделы команд из реестра. Всё меняется сразу и запоминается.
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onBack: () -> Unit,
    onSelectVoice: (String?) -> Unit,
    onVolumeDelta: (Int) -> Unit,
    onStrictChange: (Boolean) -> Unit,
    onPickExportFolder: () -> Unit,
    onExportNow: () -> Unit,
    onSaveLlm: (String, String, String) -> Unit,
) {
    var llmBaseUrl by remember { mutableStateOf(state.llmBaseUrl) }
    var llmModel by remember { mutableStateOf(state.llmModel) }
    var llmToken by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Neutral)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = JarvisSpace.Lg),
    ) {
        Spacer(modifier = Modifier.height(JarvisSpace.Xl))
        Text(text = "Настройки", style = JarvisType.Display, color = JarvisColors.Primary)
        Spacer(modifier = Modifier.height(JarvisSpace.Md))

        LazyColumn(modifier = Modifier.weight(1f)) {
            item { SectionTitle("Голос синтеза") }
            item {
                SettingRow(
                    text = "Системный голос",
                    selected = state.selectedVoice == null,
                    onClick = { onSelectVoice(null) },
                )
            }
            items(state.voices) { voice ->
                SettingRow(
                    text = voice,
                    selected = state.selectedVoice == voice,
                    onClick = { onSelectVoice(voice) },
                )
            }
            if (state.voices.isEmpty()) {
                item { Hint("Движок синтеза не отдал список голосов.") }
            }

            item { SectionTitle("Громкость синтеза: " + state.volume + "%") }
            item {
                Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                    ActionButton(text = "Тише", onClick = { onVolumeDelta(-10) })
                    Spacer(modifier = Modifier.width(JarvisSpace.Sm))
                    ActionButton(text = "Громче", onClick = { onVolumeDelta(10) })
                }
            }

            item { SectionTitle("Режим подтверждений") }
            item {
                SettingRow(
                    text = "Обычный",
                    selected = !state.strictMode,
                    onClick = { onStrictChange(false) },
                )
            }
            item {
                SettingRow(
                    text = "Строгий: спрашиваю и на лёгких действиях",
                    selected = state.strictMode,
                    onClick = { onStrictChange(true) },
                )
            }

            item { SectionTitle("Модель: шлюз LLM") }
            item {
                OutlinedTextField(
                    value = llmBaseUrl,
                    onValueChange = { llmBaseUrl = it },
                    label = { Text("Адрес шлюза") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                OutlinedTextField(
                    value = llmModel,
                    onValueChange = { llmModel = it },
                    label = { Text("Модель") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                OutlinedTextField(
                    value = llmToken,
                    onValueChange = { llmToken = it },
                    label = { Text("Токен: хранится в Keystore") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                    ActionButton(
                        text = "Сохранить шлюз",
                        onClick = {
                            onSaveLlm(llmBaseUrl, llmModel, llmToken)
                            llmToken = ""
                        },
                    )
                }
            }
            item {
                Hint(
                    if (state.llmConfigured) {
                        "Шлюз настроен: справочные вопросы и запасной разбор работают."
                    } else {
                        "Шлюз не настроен: без адреса, модели и токена модель недоступна."
                    },
                )
            }

            item { SectionTitle("Экспорт данных") }
            item {
                Hint(
                    if (state.exportFolder == null) {
                        "Папка не выбрана: без неё экспорт не сохранится."
                    } else {
                        "Папка выбрана."
                    },
                )
            }
            item {
                Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                    ActionButton(text = "Выбрать папку", onClick = onPickExportFolder)
                    Spacer(modifier = Modifier.width(JarvisSpace.Sm))
                    ActionButton(text = "Экспортировать", onClick = onExportNow)
                }
            }

            item { SectionTitle("Что я умею: команд " + state.toolCount) }
            items(state.tools) { line -> Hint(line) }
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
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = JarvisType.BodyLarge,
        color = JarvisColors.Primary,
        modifier = Modifier.padding(top = JarvisSpace.Md, bottom = JarvisSpace.Xs),
    )
}

/** Строка выбора: выбранная отмечена тёплой линией слева. */
@Composable
private fun SettingRow(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = JarvisSpace.Xs)
            .clickable { onClick() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(JarvisSize.Hairline)
                .height(20.dp)
                .background(if (selected) JarvisColors.Tertiary else JarvisColors.Hairline),
        )
        Spacer(modifier = Modifier.width(JarvisSpace.Sm))
        Text(
            text = text,
            style = JarvisType.Body,
            color = if (selected) JarvisColors.Primary else JarvisColors.Secondary,
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = JarvisType.Caption,
        color = JarvisColors.Muted,
        modifier = Modifier.padding(vertical = JarvisSpace.Xs),
    )
}
