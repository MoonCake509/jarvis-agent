package net.jarvis.agent.telegram

import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 18, пункт 3: инструменты видят тот сеанс, который есть сейчас. */
class TelegramClientRouterTest {

    private class FakeTransport(private val handler: (TdApi.Function<*>) -> TdApi.Object) : TdTransport {
        override fun send(request: TdApi.Function<*>, onResult: (TdApi.Object) -> Unit) {
            onResult(handler(request))
        }
    }

    private val noFiles = object : TelegramFileSource {
        override fun resolve(name: String?): String? = null
    }

    private fun chat(id: Long, title: String): TdApi.Chat {
        val chat = TdApi.Chat()
        chat.id = id
        chat.title = title
        chat.type = TdApi.ChatTypePrivate()
        chat.unreadCount = 0
        return chat
    }

    @Test
    fun withoutSessionRouterRefuses() = runBlocking {
        val router = TelegramClientRouter { offlineTelegramClient(noFiles) }

        assertFalse(router.connected())
        assertEquals(TelegramResult.NotConnected, router.recentMessages(null, 5))
        assertEquals(TelegramResult.NotConnected, router.send("Мама", "привет"))
        assertEquals(TelegramResult.NotConnected, router.revokeSession())
    }

    @Test
    fun offlineClientNeverCallsTransport() = runBlocking {
        var calls = 0
        val transport = object : TdTransport {
            override fun send(request: TdApi.Function<*>, onResult: (TdApi.Object) -> Unit) {
                calls += 1
                onResult(TdApi.Ok())
            }
        }
        val subject = TdLibTelegramClient(transport, { false }, noFiles)

        assertEquals(TelegramResult.NotConnected, subject.chat("Мама"))
        assertEquals(0, calls)
    }

    @Test
    fun routerFollowsCurrentSession() = runBlocking {
        var current: TelegramClient = offlineTelegramClient(noFiles)
        val router = TelegramClientRouter { current }

        assertFalse(router.connected())

        val transport = FakeTransport { request ->
            when (request) {
                is TdApi.GetChats -> TdApi.Chats().apply { chatIds = longArrayOf(2L) }
                is TdApi.GetChat -> chat(2L, "Мама")
                else -> TdApi.Ok()
            }
        }
        current = TdLibTelegramClient(transport, { true }, noFiles)

        assertTrue(router.connected())
        val result = router.chat("мама")
        assertTrue(result is TelegramResult.Ok)
        assertEquals("Мама", (result as TelegramResult.Ok).value.title)
    }
}
