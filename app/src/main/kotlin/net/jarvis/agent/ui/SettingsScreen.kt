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
import net.jarvis.agent.core.AddressVerdict
import net.jarvis.agent.core.NetworkAddress
import net.jarvis.agent.settings.AppSettings
import net.jarvis.agent.settings.SettingsUiState

/** Интервалы фоновой синхронизации: меньше 15 минут WorkManager не примет. */
private val SYNC_INTERVALS = listOf(15, 30, 60)

/**
 * Экран настроек: голос и громкость синтеза, режим подтверждений, шлюз LLM,
 * сервер Jarvis, синхронизация, умный дом, тихие часы, файл выписки, папка
 * экспорта и разделы команд из реестра. Всё меняется сразу и запоминается.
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
    onSaveServer: (String, String) -> Unit,
    onPickStatement: () -> Unit,
    onSyncEnabledChange: (Boolean) -> Unit,
    onSyncIntervalChange: (Int) -> Unit,
    onSaveHome: (String, String) -> Unit,
    onQuietChange: (Boolean, Int, Int) -> Unit,
    onRequestAssistant: () -> Unit,
    onSttEngineChange: (String) -> Unit,
    onDownloadTinyAsr: () -> Unit,
    onOpenTelegram: () -> Unit,
    onRequestHealth: () -> Unit,
    tinyAsrProgress: String = "",
) {
    var llmBaseUrl by remember { mutableStateOf(state.llmBaseUrl) }
    var llmModel by remember { mutableStateOf(state.llmModel) }
    var llmToken by remember { mutableStateOf("") }
    var serverBaseUrl by remember { mutableStateOf(state.serverBaseUrl) }
    var serverToken by remember { mutableStateOf("") }
    var homeBaseUrl by remember { mutableStateOf(state.homeBaseUrl) }
    var homeToken by remember { mutableStateOf("") }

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

            item { SectionTitle("Распознавание речи") }
            item {
                SettingRow(
                    text = "Системное распознавание",
                    selected = state.sttEngine != AppSettings.STT_TINYASR,
                    onClick = { onSttEngineChange(AppSettings.STT_SYSTEM) },
                )
            }
            item {
                SettingRow(
                    text = "TinyASR: офлайн, без сети",
                    selected = state.sttEngine == AppSettings.STT_TINYASR,
                    onClick = { onSttEngineChange(AppSettings.STT_TINYASR) },
                )
            }
            if (state.tinyAsrStatus.isNotBlank()) {
                item { Hint(state.tinyAsrStatus) }
            }
            if (tinyAsrProgress.isNotBlank()) {
                item { Hint(tinyAsrProgress) }
            }
            item {
                Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                    ActionButton(text = "Скачать модель", onClick = onDownloadTinyAsr)
                }
            }
            item {
                Hint(
                    "Модель (около 33 МиБ) скачивается с HuggingFace в папку приложения " +
                        "и в APK не входит. Пока модели нет, работает системное распознавание.",
                )
            }

            item { SectionTitle("Ассистент и плитка") }
            item { Hint(state.assistantStatus) }
            item {
                Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                    ActionButton(
                        text = "Назначить ассистентом",
                        onClick = onRequestAssistant,
                    )
                }
            }
            item {
                Hint(
                    "Плитку «Джарвис» можно добавить в быстрые настройки шторки: " +
                        "она запускает тот же голосовой ввод и показывает, слушает ли агент.",
                )
            }

            if (state.databaseSecurity.isNotBlank()) {
                item { SectionTitle("Шифрование данных") }
                item { Hint(state.databaseSecurity) }
                item {
                    Hint(
                        "Экспорт данных тоже шифруется (AES-256-GCM, файл .jrvx): " +
                            "ключ лежит в AndroidKeyStore.",
                    )
                }
            }

            item { SectionTitle("Telegram") }
            item { Hint(state.telegramStatus) }
            item {
                Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                    ActionButton(text = "Telegram: вход", onClick = onOpenTelegram)
                }
            }
            item {
                Hint(
                    "Ключи api_id и api_hash лежат в настройках телефона и в APK не попадают. " +
                        "Сеанс и база TDLib — в приватной папке приложения.",
                )
            }

            item { SectionTitle("Health Connect") }
            item { Hint(state.healthStatus) }
            item {
                Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                    ActionButton(text = "Разрешить Health Connect", onClick = onRequestHealth)
                }
            }
            item {
                Hint(
                    "Читаю шаги, калории, сон и пульс только с телефона. Без Health Connect " +
                        "и без разрешений команды здоровья отвечают честным отказом.",
                )
            }

            item { SectionTitle("Модель: шлюз LLM") }
            item {
                OutlinedTextField(
                    value = llmBaseUrl,
                    onValueChange = { llmBaseUrl = it },
                    label = { Text("Адрес шлюза (https://)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            httpHint(llmBaseUrl, "токен и запросы")?.let { text ->
                item { Hint(text) }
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
            if (state.llmError.isNotBlank()) {
                item { Hint(state.llmError) }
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

            item { SectionTitle("Сервер Jarvis") }
            item {
                OutlinedTextField(
                    value = serverBaseUrl,
                    onValueChange = { serverBaseUrl = it },
                    label = { Text("Адрес сервера (https://; дома — http:// к .local или localhost)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            httpHint(serverBaseUrl, "токен и данные")?.let { text ->
                item { Hint(text) }
            }
            item {
                OutlinedTextField(
                    value = serverToken,
                    onValueChange = { serverToken = it },
                    label = { Text("Токен сервера: хранится в Keystore") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                    ActionButton(
                        text = "Сохранить сервер",
                        onClick = {
                            onSaveServer(serverBaseUrl, serverToken)
                            serverToken = ""
                        },
                    )
                }
            }
            if (state.serverError.isNotBlank()) {
                item { Hint(state.serverError) }
            }
            item {
                Hint(
                    if (state.serverConfigured) {
                        "Сервер настроен: финансы, здоровье, почта и документы работают."
                    } else {
                        "Сервер не настроен: без адреса и токена команды данных не работают."
                    },
                )
            }

            item { SectionTitle("Синхронизация") }
            item {
                SettingRow(
                    text = "Выключена",
                    selected = !state.syncEnabled,
                    onClick = { onSyncEnabledChange(false) },
                )
            }
            item {
                SettingRow(
                    text = "Включена: заметки, журнал, напоминания, будильники, задачи и списки",
                    selected = state.syncEnabled,
                    onClick = { onSyncEnabledChange(true) },
                )
            }
            item { SectionTitle("Интервал обмена: " + state.syncIntervalMinutes + " мин") }
            item {
                Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                    for (minutes in SYNC_INTERVALS) {
                        ActionButton(text = minutes.toString() + " мин", onClick = { onSyncIntervalChange(minutes) })
                        Spacer(modifier = Modifier.width(JarvisSpace.Sm))
                    }
                }
            }
            if (state.syncStatus.isNotBlank()) {
                item { Hint(state.syncStatus) }
            }
            item {
                Hint(
                    "Фоновый обмен работает не чаще чем раз в 15 минут. Honor и MagicOS " +
                        "могут откладывать фоновые задачи: добавь приложение в список без " +
                        "ограничений батареи.",
                )
            }

            item { SectionTitle("Умный дом") }
            item {
                OutlinedTextField(
                    value = homeBaseUrl,
                    onValueChange = { homeBaseUrl = it },
                    label = { Text("Адрес Home Assistant (https://; дома — http:// к .local или localhost)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            httpHint(homeBaseUrl, "токен")?.let { text ->
                item { Hint(text) }
            }
            item {
                OutlinedTextField(
                    value = homeToken,
                    onValueChange = { homeToken = it },
                    label = { Text("Токен умного дома: хранится в Keystore") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                    ActionButton(
                        text = "Сохранить умный дом",
                        onClick = {
                            onSaveHome(homeBaseUrl, homeToken)
                            homeToken = ""
                        },
                    )
                }
            }
            if (state.homeError.isNotBlank()) {
                item { Hint(state.homeError) }
            }
            item {
                Hint(
                    if (state.homeConfigured) {
                        "Умный дом настроен: свет, климат, шторы, замки, гараж и сценарии работают."
                    } else {
                        "Умный дом не настроен: без адреса и токена команды дома отвечают отказом."
                    },
                )
            }

            item { SectionTitle("Тихие часы") }
            item {
                SettingRow(
                    text = "Выключены",
                    selected = !state.quietEnabled,
                    onClick = { onQuietChange(false, state.quietFromHour, state.quietToHour) },
                )
            }
            item {
                SettingRow(
                    text = "С 22 до 8",
                    selected = state.quietEnabled && state.quietFromHour == 22 && state.quietToHour == 8,
                    onClick = { onQuietChange(true, 22, 8) },
                )
            }
            item {
                SettingRow(
                    text = "С 23 до 7",
                    selected = state.quietEnabled && state.quietFromHour == 23 && state.quietToHour == 7,
                    onClick = { onQuietChange(true, 23, 7) },
                )
            }
            item {
                Hint("В тихие часы проактивные уведомления не показываются: сводки и сигналы ждут до утра.")
            }

            item { SectionTitle("Выписка банка") }
            item {
                Hint(
                    if (state.statementUri == null) {
                        "Файл не выбран: без него импорт выписки не сработает."
                    } else {
                        "Файл выбран."
                    },
                )
            }
            item {
                Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                    ActionButton(text = "Выбрать файл выписки", onClick = onPickStatement)
                }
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

/**
 * Честная подсказка про http://: отклонённый адрес сразу получает причину,
 * принятый — предупреждение, что трафик идёт открыто. Правило берётся из
 * NetworkAddress, то есть совпадает с тем, что пропускает платформа.
 */
private fun httpHint(raw: String, what: String): String? {
    val text = raw.trim()
    if (!text.startsWith("http://", ignoreCase = true)) return null
    val verdict = NetworkAddress.check(text)
    if (verdict is AddressVerdict.Reject) return verdict.message
    return "http:// без шифрования: " + what + " идут открыто. Android пропускает http:// " +
        "только к localhost, 127.0.0.1 и домашним именам (*.local, *.lan, *.home.arpa)."
}
