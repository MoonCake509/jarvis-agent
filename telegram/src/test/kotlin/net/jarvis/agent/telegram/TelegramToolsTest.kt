package net.jarvis.agent.telegram

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ConfirmMode
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.Gate
import net.jarvis.agent.core.GateDecision
import net.jarvis.agent.core.Intent
import net.jarvis.agent.core.RefuseReason
import net.jarvis.agent.core.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Инструменты Telegram: уровни, подтверждения, честный отказ без сеанса. */
class TelegramToolsTest {

    private fun client(): FakeTelegramClient {
        val fake = FakeTelegramClient()
        fake.addChat("мама", unread = 2)
        fake.addMessage("мама", "мама", "буду в 8")
        fake.addChat("Елена")
        fake.addMessage("Елена", "Елена", "привет")
        return fake
    }

    private fun registry(fake: TelegramClient): ToolRegistry {
        val registry = ToolRegistry()
        registry.register(TelegramReadTool(fake))
        registry.register(TelegramFromTool(fake))
        registry.register(TelegramSendTool(fake))
        registry.register(TelegramReplyTool(fake))
        registry.register(TelegramForwardTool(fake))
        registry.register(TelegramDeleteTool(fake))
        registry.register(TelegramMarkReadTool(fake))
        registry.register(TelegramPinTool(fake))
        registry.register(TelegramSearchTool(fake))
        registry.register(TelegramRevokeSessionTool(fake))
        return registry
    }

    private fun intent(toolId: String, vararg pairs: Pair<String, ArgValue>): Intent = Intent(
        toolId = toolId,
        args = Args.of(*pairs),
        confidence = 1.0,
        utteranceId = "u1",
        phrase = toolId,
    )

    private fun text(name: String, value: String): Pair<String, ArgValue> = name to ArgValue.Text(value)

    @Test
    fun readReturnsLastMessages() = runBlocking {
        val fake = client()
        val tool = TelegramReadTool(fake)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("мама: буду в 8"))
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun readDoesNotMarkMessagesRead() = runBlocking {
        val fake = client()

        TelegramReadTool(fake).execute(Args.EMPTY, "u1")

        assertTrue(fake.marked.isEmpty())
        assertEquals(2, fake.chats["мама"]!!.unreadCount)
    }

    @Test
    fun readWithoutSessionSaysNotConnected() = runBlocking {
        val fake = client()
        fake.connectedFlag = false

        val result = TelegramReadTool(fake).execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("Telegram не подключён"))
        assertEquals("not_connected", result.failure)
    }

    @Test
    fun notConnectedClientIsHonestEverywhere() = runBlocking {
        val tool = TelegramReadTool(NotConnectedTelegramClient())

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("Сеанс Telegram не подключён"))
    }

    @Test
    fun fromReturnsMessagesOfSender() = runBlocking {
        val fake = client()
        val tool = TelegramFromTool(fake)

        val result = tool.execute(Args.of(text("sender", "мама")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("буду в 8"))
    }

    @Test
    fun fromWithoutSenderRefuses() = runBlocking {
        val result = TelegramFromTool(client()).execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_sender", result.failure)
    }

    @Test
    fun sendDeliversTextAndVerifies() = runBlocking {
        val fake = client()
        val tool = TelegramSendTool(fake)
        val args = Args.of(text("chat", "Елена"), text("text", "буду в 8"))

        val result = tool.execute(args, "u1")

        assertTrue(result.ok)
        assertEquals(listOf("Елена" to "буду в 8"), fake.sent)
        assertTrue(tool.verify(args))
    }

    @Test
    fun sendVerifyFailsWhenTextDiffers() = runBlocking {
        val fake = client()
        val tool = TelegramSendTool(fake)
        tool.execute(Args.of(text("chat", "Елена"), text("text", "буду в 8")), "u1")

        assertFalse(tool.verify(Args.of(text("chat", "Елена"), text("text", "буду в 9"))))
    }

    @Test
    fun replyAnswersInLastChat() = runBlocking {
        val fake = client()
        val tool = TelegramReplyTool(fake)
        val args = Args.of(text("text", "да, буду"))

        val result = tool.execute(args, "u1")

        assertTrue(result.ok)
        assertEquals("Елена", fake.sent.single().first)
        assertTrue(tool.verify(args))
    }

    @Test
    fun forwardMovesLastMessage() = runBlocking {
        val fake = client()
        val tool = TelegramForwardTool(fake)
        val args = Args.of(text("fromChat", "мама"), text("toChat", "Елена"))

        val result = tool.execute(args, "u1")

        assertTrue(result.ok)
        assertTrue(fake.messages.any { it.chatTitle == "Елена" && it.text == "буду в 8" && it.outgoing })
        assertTrue(tool.verify(args))
    }

    @Test
    fun deleteRemovesLastMessage() = runBlocking {
        val fake = client()
        val tool = TelegramDeleteTool(fake)
        val args = Args.of(text("chat", "мама"))

        val result = tool.execute(args, "u1")

        assertTrue(result.ok)
        assertTrue(fake.messages.none { it.chatTitle == "мама" })
        assertTrue(tool.verify(args))
    }

    @Test
    fun markReadClearsUnreadAndVerifies() = runBlocking {
        val fake = client()
        val tool = TelegramMarkReadTool(fake)
        val args = Args.of(text("chat", "мама"))

        val result = tool.execute(args, "u1")

        assertTrue(result.ok)
        assertEquals(0, fake.chats["мама"]!!.unreadCount)
        assertTrue(tool.verify(args))
    }

    @Test
    fun markReadDescribesThatSenderSeesIt() {
        val description = TelegramMarkReadTool(client()).describe(Args.of(text("chat", "мама")))

        assertTrue(description.contains("собеседник увидит"))
    }

    @Test
    fun pinPinsChatAndVerifies() = runBlocking {
        val fake = client()
        val tool = TelegramPinTool(fake)
        val args = Args.of(text("chat", "Елена"))

        val result = tool.execute(args, "u1")

        assertTrue(result.ok)
        assertTrue(fake.chats["Елена"]!!.pinned)
        assertTrue(tool.verify(args))
    }

    @Test
    fun searchFindsByQuery() = runBlocking {
        val fake = client()
        val tool = TelegramSearchTool(fake)
        val args = Args.of(text("query", "буду"))

        val result = tool.execute(args, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("буду в 8"))
        assertTrue(tool.verify(args))
    }

    @Test
    fun searchWithoutQueryRefuses() = runBlocking {
        val result = TelegramSearchTool(client()).execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_query", result.failure)
    }

    @Test
    fun revokeSessionDisconnectsAndVerifies() = runBlocking {
        val fake = client()
        val tool = TelegramRevokeSessionTool(fake)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertFalse(fake.connected())
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun notFoundIsReportedHonestly() = runBlocking {
        val fake = client()
        val result = TelegramSendTool(fake).execute(Args.of(text("chat", "нет такого"), text("text", "x")), "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("Не нашёл в Telegram"))
    }

    @Test
    fun failureIsReportedHonestly() = runBlocking {
        val fake = client()
        fake.failWith = "сеть недоступна"

        val result = TelegramReadTool(fake).execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("сеть недоступна"))
    }

    @Test
    fun spokenTextIsLimited() {
        val fake = FakeTelegramClient()
        fake.addChat("чат")
        for (index in 1..50) fake.addMessage("чат", "собеседник", "очень длинное сообщение номер " + index)

        val text = spoken(fake.messages)

        assertTrue(text.length <= 1_000)
    }

    @Test
    fun gateConfirmsSendAndReply() = runBlocking {
        val gate = Gate(registry(client()))

        val send = gate.decide(
            intent("telegram.send", text("chat", "Елена"), text("text", "буду в 8")),
            DeviceState(),
        )
        val reply = gate.decide(intent("telegram.reply", text("text", "да")), DeviceState())

        for (decision in listOf(send, reply)) {
            assertTrue(decision is GateDecision.Confirm)
            val request = (decision as GateDecision.Confirm).request
            assertEquals(3, request.level)
            assertEquals(ConfirmMode.YES, request.mode)
        }
    }

    @Test
    fun gateConfirmsMarkReadAndDelete() = runBlocking {
        val gate = Gate(registry(client()))

        val mark = gate.decide(intent("telegram.mark_read", text("chat", "мама")), DeviceState())
        val delete = gate.decide(intent("telegram.delete", text("chat", "мама")), DeviceState())

        assertEquals(3, (mark as GateDecision.Confirm).request.level)
        assertEquals(3, (delete as GateDecision.Confirm).request.level)
    }

    @Test
    fun gateActsOnReading() = runBlocking {
        val gate = Gate(registry(client()))

        val read = gate.decide(intent("telegram.read"), DeviceState())
        val search = gate.decide(intent("telegram.search", text("query", "отпуск")), DeviceState())

        assertTrue(read is GateDecision.Act)
        assertEquals(0, (read as GateDecision.Act).level)
        assertTrue(search is GateDecision.Act)
    }

    @Test
    fun gateActsOnPinAtLevelOne() = runBlocking {
        val decision = Gate(registry(client())).decide(intent("telegram.pin", text("chat", "мама")), DeviceState())

        assertTrue(decision is GateDecision.Act)
        assertEquals(1, (decision as GateDecision.Act).level)
    }

    @Test
    fun gateRefusesWithoutNetwork() = runBlocking {
        val gate = Gate(registry(client()))

        val decision = gate.decide(intent("telegram.read"), DeviceState(offline = true))

        assertTrue(decision is GateDecision.Refuse)
        assertEquals(RefuseReason.NEEDS_NETWORK, (decision as GateDecision.Refuse).reason)
    }

    @Test
    fun gateRefusesWhenLocked() = runBlocking {
        val decision = Gate(registry(client())).decide(intent("telegram.send", text("chat", "x"), text("text", "y")), DeviceState(locked = true))

        assertTrue(decision is GateDecision.Refuse)
        assertEquals(RefuseReason.LOCKED_SCREEN, (decision as GateDecision.Refuse).reason)
    }

    @Test
    fun toolsAreNotOfflineAndNotAllowedWhenLocked() {
        val all = registry(client()).all()

        assertEquals(10, all.size)
        assertTrue(all.all { !it.spec.offline })
        assertTrue(all.all { !it.spec.allowedWhenLocked })
    }
}
