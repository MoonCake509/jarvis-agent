package net.jarvis.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.assistant.AssistantController
import net.jarvis.agent.bridge.FallbackRouter
import net.jarvis.agent.bridge.SummaryProvider
import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.ConfirmationAnswer
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.GateConfig
import net.jarvis.agent.core.RefuseReason
import net.jarvis.agent.core.Utterance
import net.jarvis.agent.di.Stage2Ports
import net.jarvis.agent.di.registerStage2
import net.jarvis.agent.llm.ChatMessage
import net.jarvis.agent.llm.LlmAnswer
import net.jarvis.agent.llm.LlmClient
import net.jarvis.agent.llm.LlmFailure
import net.jarvis.agent.llm.LlmProvider
import net.jarvis.agent.llm.LlmResult
import net.jarvis.agent.llm.LlmRouter
import net.jarvis.agent.llm.PhraseOrigin
import net.jarvis.agent.llm.ProposedCommand
import net.jarvis.agent.llm.RouterOutcome
import net.jarvis.agent.llm.RouterRefusal
import net.jarvis.agent.settings.AppLlmSettings
import net.jarvis.agent.settings.AppSettings
import net.jarvis.agent.settings.InMemorySettingsStore
import net.jarvis.agent.settings.InMemoryTokenStore
import net.jarvis.agent.settings.LlmProviderEntry
import net.jarvis.agent.settings.SettingsController
import net.jarvis.agent.settings.TelegramSecrets
import net.jarvis.agent.telegram.TelegramChat
import net.jarvis.agent.telegram.TelegramClient
import net.jarvis.agent.telegram.TelegramMessage
import net.jarvis.agent.telegram.TelegramResult
import net.jarvis.agent.tools.system.ConnectedDevice
import net.jarvis.agent.tools.system.ConnectedDevicesReader
import net.jarvis.agent.tools.system.DevicesResult
import net.jarvis.agent.tools.system.PlaceItem
import net.jarvis.agent.tools.system.PlacesResult
import net.jarvis.agent.tools.system.PlacesService
import net.jarvis.agent.tools.system.SentSms
import net.jarvis.agent.tools.system.SmsResult
import net.jarvis.agent.tools.system.SmsSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Сквозные сценарии этапа 2: Telegram, SMS, банкоматы, часовой пояс, устройства, «Забудь это», модель. */
class Stage2AppTest {

    private class FakeTelegram : TelegramClient {

        var connected = true
        var markReadCalls = 0
        val sent = mutableListOf<Pair<String, String>>()
        private var lastText = ""
        private val incoming = TelegramMessage(1L, 10L, "Мама", "Мама", "Привет, ты дома?", 1_000L)

        private fun <T> no(): TelegramResult<T> = TelegramResult.NotConnected

        override fun connected(): Boolean = connected

        override suspend fun chat(name: String): TelegramResult<TelegramChat> =
            if (connected) TelegramResult.Ok(TelegramChat(10L, name, pinned = true)) else no()

        override suspend fun recentMessages(chat: String?, limit: Int): TelegramResult<List<TelegramMessage>> =
            if (connected) TelegramResult.Ok(listOf(incoming).take(limit)) else no()

        override suspend fun messagesFrom(sender: String, limit: Int): TelegramResult<List<TelegramMessage>> =
            if (connected) TelegramResult.Ok(listOf(incoming).take(limit)) else no()

        override suspend fun lastMessage(chat: String?): TelegramResult<TelegramMessage> =
            if (connected) TelegramResult.Ok(incoming.copy(outgoing = true, text = lastText)) else no()

        override suspend fun send(chat: String, text: String): TelegramResult<TelegramMessage> {
            if (!connected) return no()
            sent += chat to text
            lastText = text
            return TelegramResult.Ok(TelegramMessage(2L, 10L, chat, "Я", text, 2_000L, outgoing = true))
        }

        override suspend fun reply(chat: String?, text: String): TelegramResult<TelegramMessage> =
            send(chat ?: "Мама", text)

        override suspend fun forward(fromChat: String, toChat: String): TelegramResult<TelegramMessage> =
            send(toChat, incoming.text)

        override suspend fun deleteLast(chat: String?): TelegramResult<TelegramMessage> =
            if (connected) TelegramResult.Ok(incoming.copy(id = 99L)) else no()

        override suspend fun markRead(chat: String?): TelegramResult<Int> {
            if (!connected) return no()
            markReadCalls++
            return TelegramResult.Ok(1)
        }

        override suspend fun pin(chat: String?): TelegramResult<TelegramChat> =
            if (connected) TelegramResult.Ok(TelegramChat(10L, chat ?: "Мама", pinned = true)) else no()

        override suspend fun search(query: String, chat: String?): TelegramResult<List<TelegramMessage>> =
            if (connected) TelegramResult.Ok(listOf(incoming).filter { it.text.contains(query) }) else no()

        override suspend fun sendFile(chat: String?, name: String?): TelegramResult<TelegramMessage> =
            if (connected) {
                lastText = "Файл: " + (name ?: "файл")
                TelegramResult.Ok(TelegramMessage(3L, 10L, chat ?: "Мама", "Я", lastText, 3_000L, outgoing = true))
            } else {
                no()
            }

        override suspend fun sendToChannel(channel: String?, text: String?): TelegramResult<TelegramMessage> =
            if (connected) {
                lastText = text ?: ""
                TelegramResult.Ok(TelegramMessage(4L, 10L, channel ?: "Канал", "Я", lastText, 4_000L, outgoing = true))
            } else {
                no()
            }

        override suspend fun revokeSession(): TelegramResult<String> {
            if (!connected) return no()
            connected = false
            return TelegramResult.Ok("Сеанс отозван.")
        }
    }

    private class FakeSms(var result: SmsResult = SmsResult.Sent) : SmsSender {
        val sent = mutableListOf<SentSms>()

        override suspend fun send(number: String, text: String): SmsResult {
            if (result is SmsResult.Sent) sent += SentSms(number, text)
            return result
        }

        override fun lastSent(): SentSms? = sent.lastOrNull()
    }

    private class FakePlaces(var result: PlacesResult) : PlacesService {
        override suspend fun nearestAtms(limit: Int): PlacesResult = result
    }

    private class FakeDevices(var result: DevicesResult) : ConnectedDevicesReader {
        override fun read(): DevicesResult = result
    }

    private class RecordingLlmClient(var result: LlmResult = LlmResult.Ok(LlmAnswer("В банане около 90 калорий.", "test"))) : LlmClient {
        val requests = mutableListOf<List<ChatMessage>>()

        override fun chat(messages: List<ChatMessage>, model: String?): LlmResult {
            requests += messages
            return result
        }

        fun payload(): String = requests.joinToString("\n") { list -> list.joinToString(" ") { it.content } }
    }

    private class Rig(
        val harness: Harness = Harness(),
        val telegram: FakeTelegram = FakeTelegram(),
        val sms: FakeSms = FakeSms(),
        val places: FakePlaces = FakePlaces(
            PlacesResult.Found(listOf(PlaceItem("Банкомат Сбербанка", 320, 55.75, 37.61))),
        ),
        val devices: FakeDevices = FakeDevices(
            DevicesResult.Devices(listOf(ConnectedDevice("Наушники Sony", "bluetooth"))),
        ),
        val client: RecordingLlmClient = RecordingLlmClient(),
    ) {
        val router = LlmRouter(client)
        val fallback = FallbackRouter(router, harness.registry)

        init {
            registerStage2(
                registry = harness.registry,
                journal = harness.journal,
                contacts = harness.contacts,
                worldClock = harness.worldClock,
                stage2 = Stage2Ports(telegram, sms, places, devices, router),
            )
        }

        fun say(phrase: String, device: DeviceState = DeviceState()): AgentReply =
            harness.say(phrase, device)

        fun controller(device: DeviceState = DeviceState()): AssistantController = AssistantController(
            agent = harness.agent,
            nlu = harness.nlu,
            factory = harness.factory,
            stt = FakeStt(),
            tts = FakeTts(),
            journal = harness.journal,
            summary = SummaryProvider(harness.store, harness.battery, harness.clock),
            deviceState = { device },
            scope = CoroutineScope(Dispatchers.Unconfined),
            clock = harness.clock,
            fallback = fallback,
        )
    }

    private fun awaitResult(controller: AssistantController, timeoutMillis: Long = 5_000L): String {
        var waited = 0L
        while (controller.state.value.result.isEmpty() && waited < timeoutMillis) {
            Thread.sleep(20L)
            waited += 20L
        }
        return controller.state.value.result
    }

    private fun awaitConfirmation(controller: AssistantController, timeoutMillis: Long = 5_000L) {
        var waited = 0L
        while (controller.state.value.confirmation == null && waited < timeoutMillis) {
            Thread.sleep(20L)
            waited += 20L
        }
        assertNotNull("ожидалось подтверждение", controller.state.value.confirmation)
    }

    // --- Telegram ---

    @Test
    fun telegramSendAsksConfirmationAndSends() {
        val rig = Rig()

        val asked = rig.say("Отправь сообщение Елене: буду в 8")
        val confirmation = asked as AgentReply.AskConfirmation
        assertEquals(3, confirmation.level)
        assertTrue(confirmation.prompt.contains("елене"))
        assertTrue(rig.telegram.sent.isEmpty())

        val done = rig.harness.answer(ConfirmationAnswer.YES)
        assertTrue(done is AgentReply.Done)
        assertEquals(listOf("елене" to "буду в 8"), rig.telegram.sent)
    }

    @Test
    fun telegramReadSpeaksAndDoesNotMarkRead() {
        val rig = Rig()

        val reply = rig.say("Прочитай последние сообщения в Telegram")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Привет, ты дома?"))
        assertEquals(0, rig.telegram.markReadCalls)
    }

    @Test
    fun telegramFromReadsSender() {
        val rig = Rig()

        val reply = rig.say("Что написала мама")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("мама"))
    }

    @Test
    fun telegramMarkReadAsksConfirmation() {
        val rig = Rig()

        val asked = rig.say("Отметь сообщение прочитанным")
        assertEquals(3, (asked as AgentReply.AskConfirmation).level)
        assertEquals(0, rig.telegram.markReadCalls)

        rig.harness.answer(ConfirmationAnswer.YES)
        assertEquals(1, rig.telegram.markReadCalls)
    }

    @Test
    fun telegramRevokeSessionAsksConfirmation() {
        val rig = Rig()

        val asked = rig.say("Отзови сеанс Telegram")
        assertEquals(3, (asked as AgentReply.AskConfirmation).level)

        rig.harness.answer(ConfirmationAnswer.YES)
        assertFalse(rig.telegram.connected)
    }

    @Test
    fun telegramNotConnectedIsHonest() {
        val rig = Rig()
        rig.telegram.connected = false

        val reply = rig.say("Прочитай последние сообщения в Telegram")

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("Telegram"))
    }

    @Test
    fun telegramSearchFindsMessages() {
        val rig = Rig()

        val reply = rig.say("Найди в Telegram переписку про дома")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Привет"))
    }

    // --- SMS, банкоматы, часовой пояс, устройства ---

    @Test
    fun smsSendAsksConfirmationAndSends() {
        val rig = Rig()

        val asked = rig.say("Отправь SMS маме: буду в 8")
        val confirmation = asked as AgentReply.AskConfirmation
        assertEquals(3, confirmation.level)
        assertTrue(confirmation.prompt.contains("маме"))
        assertTrue(rig.sms.sent.isEmpty())

        rig.harness.answer(ConfirmationAnswer.YES)
        assertEquals(listOf(SentSms("+79990001122", "буду в 8")), rig.sms.sent)
    }

    @Test
    fun smsWithoutPermissionIsHonest() {
        val rig = Rig()
        rig.sms.result = SmsResult.NeedsPermission("SEND_SMS")

        val asked = rig.say("Отправь SMS маме: буду в 8")
        val reply = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("SMS"))
    }

    @Test
    fun atmActsAtLevelZero() {
        val rig = Rig()

        val reply = rig.say("Где ближайший банкомат")

        assertTrue(reply is AgentReply.Done)
        assertEquals(0, (reply as AgentReply.Done).level)
        assertTrue(reply.message.contains("Банкомат Сбербанка"))
    }

    @Test
    fun atmRefusesWithoutNetwork() {
        val rig = Rig()

        val reply = rig.say("Где ближайший банкомат", DeviceState(offline = true))

        assertEquals(RefuseReason.NEEDS_NETWORK, (reply as AgentReply.Refused).reason)
    }

    @Test
    fun timeZoneActsOffline() {
        val rig = Rig()

        val reply = rig.say("Покажи часовой пояс города Лондон", DeviceState(offline = true))

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Лондон"))
    }

    @Test
    fun connectedDevicesActs() {
        val rig = Rig()

        val reply = rig.say("Покажи подключённые устройства")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Наушники Sony"))
    }

    // --- «Забудь это» ---

    @Test
    fun forgetThisAsksConfirmationAndForgets() {
        val rig = Rig()
        rig.say("Включи фонарик")

        val asked = rig.say("Забудь это")
        assertEquals(3, (asked as AgentReply.AskConfirmation).level)

        val done = rig.harness.answer(ConfirmationAnswer.YES)
        assertTrue(done is AgentReply.Done)
        assertTrue((done as AgentReply.Done).message.contains("Забыл последнюю фразу"))
    }

    // --- Модель: справочный вопрос ---

    @Test
    fun llmAskAnswersText() {
        val rig = Rig()

        val reply = rig.say("Сколько калорий в банане")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("90 калорий"))
        assertEquals(1, rig.client.requests.size)
    }

    @Test
    fun llmAskRefusesWithoutNetwork() {
        val rig = Rig()

        val reply = rig.say("Сколько калорий в банане", DeviceState(offline = true))

        assertEquals(RefuseReason.NEEDS_NETWORK, (reply as AgentReply.Refused).reason)
        assertTrue(rig.client.requests.isEmpty())
    }

    @Test
    fun llmAskIsHonestAboutUnconfiguredGateway() {
        val rig = Rig()
        rig.client.result = LlmResult.Failed(LlmFailure.NotConfigured)

        val reply = rig.say("Сколько калорий в банане")

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("не настроен"))
    }

    @Test
    fun telegramTextNeverReachesModel() {
        val rig = Rig()

        rig.say("Прочитай последние сообщения в Telegram")
        rig.say("Сколько калорий в банане")

        val payload = rig.client.payload()
        assertFalse(payload.contains("Привет, ты дома?"))
        assertFalse(payload.contains("Мама"))
        assertTrue(payload.contains("Сколько калорий в банане"))
    }

    // --- Запасной разбор ---

    @Test
    fun fallbackProposalGoesThroughGateWithConfirmation() {
        val rig = Rig()
        val outcome = RouterOutcome.Command(
            ProposedCommand("flashlight.set", mapOf("on" to "true"), 0.9),
            "включи фонарь",
        )

        val intent = rig.fallback.toIntent(outcome, "u-fallback")
        assertTrue(intent.proposedByAgent)

        val reply = runBlocking { rig.harness.agent.handle(Utterance.Command(intent), DeviceState()) }
        val confirmation = reply as AgentReply.AskConfirmation
        assertTrue(confirmation.prompt.contains("Предлагаю"))
        assertFalse(rig.harness.flashlight.on)

        rig.harness.answer(ConfirmationAnswer.YES)
        assertTrue(rig.harness.flashlight.on)
    }

    @Test
    fun fallbackConvertsArgumentsBySchemaAndDropsUnknown() {
        val rig = Rig()
        val outcome = RouterOutcome.Command(
            ProposedCommand("flashlight.set", mapOf("on" to "да", "лишний" to "мусор"), 0.9),
            "включи фонарь",
        )

        val intent = rig.fallback.toIntent(outcome, "u-fallback")

        assertEquals(ArgValue.Flag(true), intent.args.values["on"])
        assertNull(intent.args.values["лишний"])
    }

    @Test
    fun fallbackRefusesForeignTextWithoutCallingModel() {
        val rig = Rig()

        val outcome = runBlocking { rig.fallback.route("Привет, ты дома?", PhraseOrigin.TELEGRAM) }

        assertEquals(RouterRefusal.FOREIGN_TEXT, (outcome as RouterOutcome.Refused).reason)
        assertTrue(rig.client.requests.isEmpty())
    }

    @Test
    fun fallbackRejectsUnknownTool() {
        val rig = Rig()
        rig.client.result = LlmResult.Ok(
            LlmAnswer("{\"command\":{\"toolId\":\"nope\",\"args\":{},\"confidence\":0.9}}", "test"),
        )

        val outcome = runBlocking { rig.fallback.route("свари борщ") }

        assertEquals(RouterRefusal.UNKNOWN_TOOL, (outcome as RouterOutcome.Refused).reason)
    }

    @Test
    fun fallbackAnswersText() {
        val rig = Rig()
        rig.client.result = LlmResult.Ok(LlmAnswer("{\"answer\":\"Держи рецепт борща.\"}", "test"))

        val outcome = runBlocking { rig.fallback.route("свари борщ") }

        assertEquals("Держи рецепт борща.", (outcome as RouterOutcome.Answer).text)
    }

    @Test
    fun fallbackHintsListAnnouncedTools() {
        val rig = Rig()

        val ids = rig.fallback.hints().map { it.id }

        assertTrue(ids.contains("flashlight.set"))
        assertTrue(ids.contains("telegram.send"))
        assertTrue(ids.contains("llm.ask"))
    }

    // --- Контроллер с запасным разбором ---

    @Test
    fun controllerAsksModelWhenGrammarDoesNotKnow() {
        val rig = Rig()
        rig.client.result = LlmResult.Ok(LlmAnswer("{\"answer\":\"Борщ варится около часа.\"}", "test"))
        val controller = rig.controller()

        controller.submit("Свари мне борщ")

        assertTrue(awaitResult(controller).contains("Борщ варится"))
    }

    @Test
    fun controllerProposedCommandAsksConfirmation() {
        val rig = Rig()
        rig.client.result = LlmResult.Ok(
            LlmAnswer("{\"command\":{\"toolId\":\"flashlight.set\",\"args\":{\"on\":true},\"confidence\":0.9}}", "test"),
        )
        val controller = rig.controller()

        controller.submit("Свари мне борщ")

        awaitConfirmation(controller)
        assertTrue(controller.state.value.confirmation!!.prompt.contains("Предлагаю"))
    }

    @Test
    fun controllerFallsBackToNotUnderstoodWithoutGateway() {
        val rig = Rig()
        rig.client.result = LlmResult.Failed(LlmFailure.NotConfigured)
        val controller = rig.controller()

        controller.submit("Свари мне борщ")

        assertTrue(awaitResult(controller).contains("Не понял"))
    }

    @Test
    fun controllerSkipsModelOffline() {
        val rig = Rig()
        val controller = rig.controller(DeviceState(offline = true))

        controller.submit("Свари мне борщ")

        assertTrue(awaitResult(controller).contains("Не понял"))
        assertTrue(rig.client.requests.isEmpty())
    }

    // --- Настройки шлюза и токен ---

    @Test
    fun settingsKeepAddressAndModelButNotToken() {
        val store = InMemorySettingsStore()
        val tokens = InMemoryTokenStore()
        val settings = AppLlmSettings(store, tokens)

        settings.add(LlmProvider("шлюз", "https://api.example/v1", "gpt-4o-mini", "secret-token"))

        assertEquals("secret-token", settings.active()?.token)
        assertEquals("secret-token", tokens.token())
        assertEquals(
            listOf(LlmProviderEntry("шлюз", "https://api.example/v1", "gpt-4o-mini")),
            store.load().llmProviders,
        )
    }

    @Test
    fun settingsWithoutProvidersHaveNoActiveGateway() {
        val settings = AppLlmSettings(InMemorySettingsStore(), InMemoryTokenStore())

        assertNull(settings.active())
        assertTrue(settings.providers().isEmpty())
    }

    @Test
    fun settingsSelectSwitchesProvider() {
        val store = InMemorySettingsStore(AppSettings(llmProviders = listOf(
            LlmProviderEntry("первый", "https://one.example/v1", "a"),
            LlmProviderEntry("второй", "https://two.example/v1", "b"),
        )))
        val settings = AppLlmSettings(store, InMemoryTokenStore("tok"))

        assertTrue(settings.select("второй"))
        assertEquals("b", settings.active()?.model)
        assertFalse(settings.select("нет такого"))
    }

    @Test
    fun settingsControllerSavesGatewayAndToken() {
        val store = InMemorySettingsStore()
        val tokens = InMemoryTokenStore()
        val rig = Rig()
        val controller = SettingsController(store, FakeVoiceSettings(), GateConfig(), rig.harness.registry, tokens)

        controller.saveLlm("https://api.example/v1", "gpt-4o-mini", "tok")

        val state = controller.state()
        assertEquals("https://api.example/v1", state.llmBaseUrl)
        assertEquals("gpt-4o-mini", state.llmModel)
        assertTrue(state.llmTokenSaved)
        assertTrue(state.llmConfigured)
        assertEquals("tok", tokens.token())
    }

    @Test
    fun emptyTokenKeepsSavedOne() {
        val store = InMemorySettingsStore()
        val tokens = InMemoryTokenStore("tok")
        val rig = Rig()
        val controller = SettingsController(store, FakeVoiceSettings(), GateConfig(), rig.harness.registry, tokens)

        controller.saveLlm("https://api.example/v1", "gpt-4o-mini", "")

        assertEquals("tok", tokens.token())
        assertTrue(controller.state().llmConfigured)
    }

    /** Блок 21 (M4): api_id — в настройках, api_hash — в Keystore. */
    @Test
    fun telegramApiHashGoesToKeystoreAndApiIdStaysInSettings() {
        val store = InMemorySettingsStore()
        val hashes = InMemoryTokenStore()
        val rig = Rig()
        val controller = SettingsController(
            store,
            FakeVoiceSettings(),
            GateConfig(),
            rig.harness.registry,
            telegramSecrets = TelegramSecrets(hashes),
        )

        controller.saveTelegramKeys("12345", "hash")

        assertEquals("12345", store.load().telegramApiId)
        assertEquals("hash", hashes.token())
    }
}
