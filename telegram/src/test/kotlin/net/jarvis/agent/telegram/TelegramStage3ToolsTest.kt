package net.jarvis.agent.telegram

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.Gate
import net.jarvis.agent.core.GateDecision
import net.jarvis.agent.core.Intent
import net.jarvis.agent.core.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Инструменты этапа 3 в Telegram: отправка файла и публикация в канале.
 * Сеанса на телефоне нет (ADR-036), поэтому без подключения оба отвечают
 * «Telegram не подключён» и не задают уточняющих вопросов.
 */
class TelegramStage3ToolsTest {

    private fun client(): FakeTelegramClient {
        val fake = FakeTelegramClient()
        fake.addChat("Новости", kind = ChatKind.CHANNEL)
        fake.addChat("мама")
        fake.addMessage("мама", "мама", "буду в 8")
        return fake
    }

    private fun text(name: String, value: String): Pair<String, ArgValue> = name to ArgValue.Text(value)

    private fun registry(fake: TelegramClient): ToolRegistry {
        val registry = ToolRegistry()
        registry.register(TelegramSendFileTool(fake))
        registry.register(TelegramSendChannelTool(fake))
        return registry
    }

    private fun intent(toolId: String, vararg pairs: Pair<String, ArgValue>): Intent = Intent(
        toolId = toolId,
        args = Args.of(*pairs),
        confidence = 1.0,
        utteranceId = "u1",
        phrase = toolId,
    )

    // --- файл ---

    @Test
    fun sendFileIsLevelThree() {
        assertEquals(3, TelegramSendFileTool(client()).spec.level(Args.EMPTY, DeviceState()))
    }

    @Test
    fun sendFileWithoutSessionSaysNotConnected() = runBlocking {
        val fake = client()
        fake.connectedFlag = false

        val result = TelegramSendFileTool(fake).execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("Telegram не подключён"))
        assertEquals("not_connected", result.failure)
        assertTrue(fake.files.isEmpty())
    }

    @Test
    fun sendFileWithoutSessionDoesNotAskQuestions() = runBlocking {
        val result = TelegramSendFileTool(NotConnectedTelegramClient()).execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("Telegram не подключён"))
        assertEquals("not_connected", result.failure)
    }

    @Test
    fun sendFileSendsToNamedChat() = runBlocking {
        val fake = client()
        val tool = TelegramSendFileTool(fake)
        val args = Args.of(text("chat", "мама"), text("name", "отчёт"))

        val result = tool.execute(args, "u1")

        assertTrue(result.ok)
        assertEquals(listOf("мама" to "отчёт"), fake.files)
        assertTrue(result.message.contains("отчёт"))
        assertTrue(tool.verify(args))
    }

    @Test
    fun sendFileUsesLastChatWithoutChat() = runBlocking {
        val fake = client()

        val result = TelegramSendFileTool(fake).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("мама", fake.files.single().first)
    }

    @Test
    fun sendFileRefusesUnknownChat() = runBlocking {
        val result = TelegramSendFileTool(client()).execute(Args.of(text("chat", "нет такого")), "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("Не нашёл в Telegram"))
    }

    @Test
    fun sendFileVerifyNeedsExecution() = runBlocking {
        assertFalse(TelegramSendFileTool(client()).verify(Args.EMPTY))
    }

    @Test
    fun sendFileDescribesNameAndChat() {
        val described = TelegramSendFileTool(client()).describe(Args.of(text("chat", "мама"), text("name", "отчёт")))

        assertTrue(described.contains("отчёт"))
        assertTrue(described.contains("мама"))
    }

    @Test
    fun sendFileAcceptsNoArguments() {
        val spec = TelegramSendFileTool(client()).spec

        assertTrue(spec.args.validate(Args.EMPTY).isEmpty())
        assertTrue(spec.args.validate(Args.of(text("chat", "мама"))).isEmpty())
        assertTrue(spec.args.validate(Args.of(text("name", "отчёт"))).isEmpty())
    }

    // --- канал ---

    @Test
    fun sendChannelIsLevelThree() {
        assertEquals(3, TelegramSendChannelTool(client()).spec.level(Args.EMPTY, DeviceState()))
    }

    @Test
    fun sendChannelWithoutSessionSaysNotConnected() = runBlocking {
        val fake = client()
        fake.connectedFlag = false

        val result = TelegramSendChannelTool(fake).execute(
            Args.of(text("channel", "Новости"), text("text", "привет")),
            "u1",
        )

        assertFalse(result.ok)
        assertTrue(result.message.contains("Telegram не подключён"))
        assertTrue(fake.channelPosts.isEmpty())
    }

    @Test
    fun sendChannelPublishes() = runBlocking {
        val fake = client()
        val tool = TelegramSendChannelTool(fake)
        val args = Args.of(text("channel", "Новости"), text("text", "привет"))

        val result = tool.execute(args, "u1")

        assertTrue(result.ok)
        assertEquals(listOf("Новости" to "привет"), fake.channelPosts)
        assertTrue(tool.verify(args))
    }

    @Test
    fun sendChannelRefusesPrivateChat() = runBlocking {
        val result = TelegramSendChannelTool(client()).execute(
            Args.of(text("channel", "мама"), text("text", "привет")),
            "u1",
        )

        assertFalse(result.ok)
        assertTrue(result.message.contains("не канал"))
    }

    @Test
    fun sendChannelRefusesUnknownChannel() = runBlocking {
        val result = TelegramSendChannelTool(client()).execute(
            Args.of(text("channel", "нет такого"), text("text", "привет")),
            "u1",
        )

        assertFalse(result.ok)
        assertTrue(result.message.contains("Не нашёл в Telegram"))
    }

    @Test
    fun sendChannelWithoutTextRefuses() = runBlocking {
        val fake = client()

        val result = TelegramSendChannelTool(fake).execute(Args.of(text("channel", "Новости")), "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("не понял текст"))
        assertTrue(fake.channelPosts.isEmpty())
    }

    @Test
    fun sendChannelUsesOnlyChannelWhenNameIsMissing() = runBlocking {
        val fake = client()

        val result = TelegramSendChannelTool(fake).execute(Args.of(text("text", "привет")), "u1")

        assertTrue(result.ok)
        assertEquals("Новости", fake.channelPosts.single().first)
    }

    @Test
    fun sendChannelVerifyNeedsExecution() = runBlocking {
        assertFalse(TelegramSendChannelTool(client()).verify(Args.EMPTY))
    }

    @Test
    fun sendChannelDescribesChannelAndText() {
        val described = TelegramSendChannelTool(client())
            .describe(Args.of(text("channel", "Новости"), text("text", "привет")))

        assertTrue(described.contains("Новости"))
        assertTrue(described.contains("привет"))
    }

    // --- общее ---

    @Test
    fun gateConfirmsBothTools() = runBlocking {
        val gate = Gate(registry(client()))

        val file = gate.decide(intent("telegram.send_file", text("chat", "мама")), DeviceState())
        val channel = gate.decide(
            intent("telegram.send_channel", text("channel", "Новости"), text("text", "привет")),
            DeviceState(),
        )

        for (decision in listOf(file, channel)) {
            assertTrue(decision is GateDecision.Confirm)
            assertEquals(3, (decision as GateDecision.Confirm).request.level)
        }
    }

    @Test
    fun toolsNeedNetworkAndUnlockedScreen() {
        val all = registry(client()).all()

        assertEquals(2, all.size)
        assertTrue(all.all { !it.spec.offline })
        assertTrue(all.all { !it.spec.allowedWhenLocked })
    }

    @Test
    fun notConnectedClientRefusesNewMethods() = runBlocking {
        val client = NotConnectedTelegramClient()

        assertFalse(client.connected())
        assertTrue(client.sendFile(null, null) is TelegramResult.Failed)
        assertTrue(client.sendToChannel("Новости", "привет") is TelegramResult.Failed)
    }

    @Test
    fun fakeReportsNetworkFailure() = runBlocking {
        val fake = client()
        fake.failWith = "сеть недоступна"

        val result = TelegramSendFileTool(fake).execute(Args.of(text("chat", "мама")), "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("сеть недоступна"))
    }
}