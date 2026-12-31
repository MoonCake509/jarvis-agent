package net.jarvis.agent.tools.system

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeContacts(var result: ContactLookup = ContactLookup.Found(emptyList())) : ContactDirectory {
    val keys = mutableListOf<String>()

    override suspend fun find(nameKey: String): ContactLookup {
        keys += nameKey
        return result
    }
}

class FakeDialer(
    var result: DialResult = DialResult.Placed,
    var last: String? = "+70001112233",
) : Dialer {
    val calls = mutableListOf<Pair<String, Boolean>>()

    override suspend fun dial(number: String, video: Boolean): DialResult {
        calls += number to video
        return result
    }

    override suspend fun lastNumber(): String? = last
}

class FakeCallControl(
    var state: CallState = CallState.IDLE,
    var answerOk: Boolean = true,
    var rejectOk: Boolean = true,
) : CallControl {
    var answers = 0
    var rejects = 0

    override fun state(): CallState = state

    override suspend fun answer(): Boolean {
        answers++
        if (answerOk) state = CallState.OFFHOOK
        return answerOk
    }

    override suspend fun reject(): Boolean {
        rejects++
        if (rejectOk) state = CallState.IDLE
        return rejectOk
    }
}

class CallToolsTest {

    private val mama = Contact("Мама", "+79990001122", "мама")

    private fun dialTool(
        contacts: FakeContacts = FakeContacts(ContactLookup.Found(listOf(mama))),
        dialer: FakeDialer = FakeDialer(),
        callControl: FakeCallControl = FakeCallControl(state = CallState.OFFHOOK),
    ) = CallDialTool(contacts, dialer, callControl)

    private fun nameArgs(name: String, key: String, video: Boolean = false): Args = Args.of(
        "name" to ArgValue.Text(name),
        "nameKey" to ArgValue.Text(key),
        "video" to ArgValue.Flag(video),
    )

    @Test
    fun dialResolvesContactAndVerifiesByCallState() {
        runBlocking {
            val contacts = FakeContacts(ContactLookup.Found(listOf(mama)))
            val dialer = FakeDialer()
            val control = FakeCallControl(state = CallState.OFFHOOK)
            val tool = CallDialTool(contacts, dialer, control)
            val args = nameArgs("маме", "мама")

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals("Звоню: Мама.", result.message)
            assertEquals(listOf("+79990001122" to false), dialer.calls)
            assertEquals(listOf("мама"), contacts.keys)
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun dialIsLevelTwoAndVideoIsLevelThree() {
        val tool = dialTool()
        assertEquals(2, tool.spec.level(nameArgs("маме", "мама"), DeviceState()))
        assertEquals(3, tool.spec.level(nameArgs("маме", "мама", video = true), DeviceState()))
    }

    @Test
    fun dialDescribeMentionsVideo() {
        val tool = dialTool()
        assertTrue(tool.describe(nameArgs("маме", "мама", video = true)).contains("по видеосвязи"))
        assertEquals("позвонить маме", tool.describe(nameArgs("маме", "мама")))
    }

    @Test
    fun dialAsksWhenSeveralContactsMatch() {
        runBlocking {
            val second = Contact("Мама рабочая", "+79990003344", "мама")
            val tool = dialTool(contacts = FakeContacts(ContactLookup.Found(listOf(mama, second))))

            val clarification = tool.clarify(nameArgs("маме", "мама"))

            assertNotNull(clarification)
            assertTrue(clarification!!.question.contains("Кому позвонить"))
            assertEquals(2, clarification.options.size)
        }
    }

    @Test
    fun dialAsksWhenContactNotFound() {
        runBlocking {
            val tool = dialTool(contacts = FakeContacts(ContactLookup.Found(emptyList())))

            val clarification = tool.clarify(nameArgs("Ольге", "ольг"))

            assertNotNull(clarification)
            assertTrue(clarification!!.question.contains("Не нашёл контакт"))
        }
    }

    @Test
    fun dialAsksWhenContactsPermissionMissing() {
        runBlocking {
            val tool = dialTool(contacts = FakeContacts(ContactLookup.NoPermission))

            val clarification = tool.clarify(nameArgs("маме", "мама"))

            assertNotNull(clarification)
            assertTrue(clarification!!.question.contains("Нет доступа к контактам"))
        }
    }

    @Test
    fun dialAsksWhenNoTargetAtAll() {
        runBlocking {
            val tool = dialTool()
            val clarification = tool.clarify(Args.EMPTY)
            assertNotNull(clarification)
            assertEquals("Кому позвонить?", clarification!!.question)
        }
    }

    @Test
    fun dialUsesLastNumber() {
        runBlocking {
            val dialer = FakeDialer(last = "+70005556677")
            val tool = dialTool(dialer = dialer)
            val args = Args.of("lastNumber" to ArgValue.Flag(true))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("последний номер"))
            assertEquals(listOf("+70005556677" to false), dialer.calls)
            assertNull(tool.clarify(args))
        }
    }

    @Test
    fun dialLastNumberUnavailableFailsHonestly() {
        runBlocking {
            val tool = dialTool(dialer = FakeDialer(last = null))

            val result = tool.execute(Args.of("lastNumber" to ArgValue.Flag(true)), "u1")

            assertFalse(result.ok)
            assertTrue(result.message.contains("журналу звонков"))
        }
    }

    @Test
    fun dialExplicitNumberSkipsContacts() {
        runBlocking {
            val contacts = FakeContacts(ContactLookup.NoPermission)
            val dialer = FakeDialer()
            val tool = dialTool(contacts = contacts, dialer = dialer)
            val args = Args.of("number" to ArgValue.Text("+79991112233"))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertTrue(contacts.keys.isEmpty())
            assertEquals(listOf("+79991112233" to false), dialer.calls)
        }
    }

    @Test
    fun dialManualFallbackSaysOwnerMustPressCall() {
        runBlocking {
            val dialer = FakeDialer(result = DialResult.Manual("нет разрешения на звонки"))
            val tool = dialTool(dialer = dialer)
            val args = nameArgs("маме", "мама")

            val result = tool.execute(args, "u1")

            assertFalse(result.ok)
            assertTrue(result.message.contains("нажми вызов"))
            assertFalse(tool.verify(args))
        }
    }

    @Test
    fun dialVideoOpensDialerInsteadOfPlacingCall() {
        runBlocking {
            val dialer = FakeDialer(result = DialResult.Manual("видеозвонок агент сам не запускает"))
            val tool = dialTool(dialer = dialer)

            val result = tool.execute(nameArgs("маме", "мама", video = true), "u1")

            assertFalse(result.ok)
            assertTrue(result.message.contains("видеозвонок"))
            assertEquals(listOf("+79990001122" to true), dialer.calls)
        }
    }

    @Test
    fun dialVerifyFailsWhenCallDidNotStart() {
        runBlocking {
            val control = FakeCallControl(state = CallState.IDLE)
            val tool = CallDialTool(
                FakeContacts(ContactLookup.Found(listOf(mama))),
                FakeDialer(),
                control,
                verifyWindowMillis = 40L,
                verifyStepMillis = 10L,
            )
            val args = nameArgs("маме", "мама")

            tool.execute(args, "u1")

            assertFalse(tool.verify(args))
        }
    }

    @Test
    fun dialVerifyWaitsUntilCallGoesOffhook() {
        runBlocking {
            val control = object : CallControl {
                var polls = 0
                override fun state(): CallState {
                    polls++
                    return if (polls < 4) CallState.IDLE else CallState.OFFHOOK
                }
                override suspend fun answer(): Boolean = false
                override suspend fun reject(): Boolean = false
            }
            val tool = CallDialTool(
                FakeContacts(ContactLookup.Found(listOf(mama))),
                FakeDialer(),
                control,
                verifyWindowMillis = 1_000L,
                verifyStepMillis = 20L,
            )
            val args = nameArgs("маме", "мама")

            tool.execute(args, "u1")

            assertTrue(tool.verify(args))
            assertEquals(4, control.polls)
        }
    }

    @Test
    fun dialVerifyFailsWithoutPlacedCall() {
        runBlocking {
            val tool = dialTool()
            assertFalse(tool.verify(nameArgs("маме", "мама")))
        }
    }

    @Test
    fun answerRingsAndVerifies() {
        runBlocking {
            val control = FakeCallControl(state = CallState.RINGING)
            val tool = CallAnswerTool(control)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals("Ответил на звонок.", result.message)
            assertEquals(1, control.answers)
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun answerIsImmediateWhenCallIsIncoming() {
        val tool = CallAnswerTool(FakeCallControl())
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState(incomingCall = true)))
        assertEquals(1, tool.spec.level(Args.EMPTY, DeviceState()))
    }

    @Test
    fun answerWithoutCallSaysSo() {
        runBlocking {
            val control = FakeCallControl(state = CallState.IDLE)
            val tool = CallAnswerTool(control)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals("Звонка нет.", result.message)
            assertEquals(0, control.answers)
        }
    }

    @Test
    fun answerFailsWhenStateUnknown() {
        runBlocking {
            val control = FakeCallControl(state = CallState.UNKNOWN)
            val tool = CallAnswerTool(control)

            val result = tool.execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertTrue(result.message.contains("нет доступа к состоянию вызова"))
        }
    }

    @Test
    fun answerFailsWithoutCallPermission() {
        runBlocking {
            val control = FakeCallControl(state = CallState.RINGING, answerOk = false)
            val tool = CallAnswerTool(control)

            val result = tool.execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertFalse(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun rejectDropsIncomingCall() {
        runBlocking {
            val control = FakeCallControl(state = CallState.RINGING)
            val tool = CallRejectTool(control)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals("Звонок сброшен.", result.message)
            assertEquals(1, control.rejects)
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun rejectWithoutCallSaysSo() {
        runBlocking {
            val control = FakeCallControl(state = CallState.OFFHOOK)
            val tool = CallRejectTool(control)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals("Звонка нет.", result.message)
            assertEquals(0, control.rejects)
        }
    }

    @Test
    fun rejectIsImmediateWhenCallIsIncoming() {
        val tool = CallRejectTool(FakeCallControl())
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState(incomingCall = true)))
        assertEquals(1, tool.spec.level(Args.EMPTY, DeviceState()))
    }

    @Test
    fun callToolsNeedUnlockedScreen() {
        assertFalse(dialTool().spec.allowedWhenLocked)
        assertFalse(CallAnswerTool(FakeCallControl()).spec.allowedWhenLocked)
        assertFalse(CallRejectTool(FakeCallControl()).spec.allowedWhenLocked)
    }
}
