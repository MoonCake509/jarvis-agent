package net.jarvis.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import net.jarvis.agent.telegram.TelegramAuthStep

/**
 * Экран «Telegram: вход» (блок 18, пункт 3): ключи приложения и шаги
 * авторизации TDLib — телефон, код, пароль. Пока сеанс не авторизован,
 * инструменты telegram.* отвечают «не подключён».
 */
@Composable
fun TelegramLoginScreen(
    step: TelegramAuthStep,
    status: String,
    apiId: String,
    apiHash: String,
    onSaveKeys: (String, String) -> Unit,
    onSubmit: (String) -> Unit,
    onRevoke: () -> Unit,
    onBack: () -> Unit,
) {
    var id by remember { mutableStateOf(apiId) }
    var hash by remember { mutableStateOf(apiHash) }
    var value by remember { mutableStateOf("") }
    val waiting = step == TelegramAuthStep.PHONE ||
        step == TelegramAuthStep.CODE ||
        step == TelegramAuthStep.PASSWORD

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Neutral)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = JarvisSpace.Lg),
    ) {
        Spacer(modifier = Modifier.height(JarvisSpace.Xl))
        Text(text = "Telegram: вход", style = JarvisType.Display, color = JarvisColors.Primary)
        Spacer(modifier = Modifier.height(JarvisSpace.Md))
        Text(text = status, style = JarvisType.Body, color = JarvisColors.Secondary)
        Spacer(modifier = Modifier.height(JarvisSpace.Md))

        OutlinedTextField(
            value = id,
            onValueChange = { id = it },
            label = { Text("api_id") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(JarvisSpace.Xs))
        OutlinedTextField(
            value = hash,
            onValueChange = { hash = it },
            label = { Text("api_hash") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
            ActionButton(text = "Сохранить ключи", onClick = { onSaveKeys(id, hash) })
        }
        Text(
            text = "api_id лежит в настройках телефона, api_hash — в защищённом хранилище (Keystore); " +
                "в APK ключей нет. Сеанс и база TDLib — в приватной папке приложения.",
            style = JarvisType.Caption,
            color = JarvisColors.Muted,
        )

        if (waiting) {
            Spacer(modifier = Modifier.height(JarvisSpace.Md))
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = {
                    Text(
                        when (step) {
                            TelegramAuthStep.PHONE -> "Номер телефона (+7…)"
                            TelegramAuthStep.CODE -> "Код из Telegram"
                            else -> "Пароль двухэтапной проверки"
                        },
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                ActionButton(
                    text = "Отправить",
                    onClick = {
                        onSubmit(value)
                        value = ""
                    },
                )
            }
        }

        if (step == TelegramAuthStep.READY) {
            Spacer(modifier = Modifier.height(JarvisSpace.Md))
            Row(modifier = Modifier.padding(vertical = JarvisSpace.Xs)) {
                ActionButton(text = "Отозвать сеанс", onClick = onRevoke)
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
    }
}
