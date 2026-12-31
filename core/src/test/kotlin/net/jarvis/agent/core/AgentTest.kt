package net.jarvis.agent.core

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.tools.AgentCancelTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTest {

    private fun agentWith(vararg tools: Tool, journal: Journal = InMemoryJournal(), clock: Clock = FixedClock(0L)): Agent =
        Agent(registryOf(*tools), journal, clock)

    @Test
    fun levelZeroExecutesImmediatelyAndWritesJournal() {
        runBlocking {
            val journal = InMemoryJournal()
            val tool = FakeTool(ToolSpec("battery.status", ArgsSchema.EMPTY, { _, _ -> 0 }), result = ToolResult(true, "Заряд 64%."))
            val agent = agentWith(tool, journal = journal)

            val reply = agent.handle(Utterance.Command(intent("battery.status", phrase = "сколько заряда осталось")))

            assertTrue(reply is AgentReply.Done)
            assertEquals("Заряд 64%.", (reply as AgentReply.Done).message)
            assertEquals(1, tool.executions.size)

            val entry = journal.recent(1)[0]
            assertEquals("сколько заряда осталось", entry.phrase)
            assertEquals("battery.status {}", entry.parse)
            assertEquals(0, entry.level)
            assertEquals("выполнено", entry.decision)
            assertEquals("Заряд 64%.", entry.result)
        }
    }

    @Test
    fun levelTwoRunsAfterCountdown() {
        runBlocking {
            val clock = FixedClock(0L)
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val agent = agentWith(tool, clock = clock)

            val ask = agent.handle(Utterance.Command(intent("call.dial")))
            assertTrue(ask is AgentReply.AskConfirmation)
            assertEquals(ConfirmMode.COUNTDOWN, (ask as AgentReply.AskConfirmation).mode)
            assertEquals(0, tool.executions.size)

            clock.advance(3_000L)
            val after = agent.handle(Utterance.Silence("u2"))

            assertTrue(after is AgentReply.Done)
            assertEquals(1, tool.executions.size)
        }
    }

    @Test
    fun silenceInsideWindowKeepsWaiting() {
        runBlocking {
            val clock = FixedClock(0L)
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val agent = agentWith(tool, clock = clock)

            agent.handle(Utterance.Command(intent("call.dial")))
            clock.advance(1_000L)
            val still = agent.handle(Utterance.Silence("u2"))

            assertTrue(still is AgentReply.AskConfirmation)
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun levelTwoCancelledByCancelCommand() {
        runBlocking {
            val clock = FixedClock(0L)
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val handler = FakeCancelHandler()
            val agent = agentWith(tool, AgentCancelTool(handler), clock = clock)

            agent.handle(Utterance.Command(intent("call.dial")))
            val reply = agent.handle(Utterance.Command(intent("agent.cancel", utteranceId = "u2", phrase = "отмена")))

            assertTrue(reply is AgentReply.Done)
            assertTrue(handler.cancelled)
            assertEquals(0, tool.executions.size)
            assertNull(agent.pendingConfirmation())
        }
    }

    @Test
    fun levelThreeExecutesExactlyWhatWasRead() {
        runBlocking {
            val tool = FakeTool(
                ToolSpec("note.delete", ArgsSchema.of(ArgField("selector", ArgType.TEXT, required = false)), { _, _ -> 3 }),
                describeText = "удалить заметку про ремонт",
            )
            val agent = agentWith(tool)
            val args = textArgs("selector", "про ремонт")

            val ask = agent.handle(Utterance.Command(intent("note.delete", args, phrase = "удали заметку про ремонт")))
            assertTrue(ask is AgentReply.AskConfirmation)

            val reply = agent.handle(Utterance.Answer("u2", "да", ConfirmationAnswer.YES))

            assertTrue(reply is AgentReply.Done)
            assertEquals(1, tool.executions.size)
            assertEquals(args, tool.executions[0].first)
        }
    }

    @Test
    fun levelThreeCancelledByNo() {
        runBlocking {
            val tool = FakeTool(ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }))
            val agent = agentWith(tool)

            agent.handle(Utterance.Command(intent("note.delete")))
            val reply = agent.handle(Utterance.Answer("u2", "нет", ConfirmationAnswer.NO))

            assertTrue(reply is AgentReply.Cancelled)
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun levelThreeCancelledBySilence() {
        runBlocking {
            val clock = FixedClock(0L)
            val tool = FakeTool(ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }))
            val agent = agentWith(tool, clock = clock)

            agent.handle(Utterance.Command(intent("note.delete")))
            clock.advance(10_000L)
            val reply = agent.handle(Utterance.Silence("u2"))

            assertTrue(reply is AgentReply.Cancelled)
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun sameUtteranceIdDoesNotExecuteTwice() {
        runBlocking {
            val tool = FakeTool(ToolSpec("alarm.create", ArgsSchema.EMPTY, { _, _ -> 1 }))
            val agent = agentWith(tool)
            val command = Utterance.Command(intent("alarm.create", utteranceId = "u1"))

            val first = agent.handle(command)
            val second = agent.handle(command)

            assertTrue(first is AgentReply.Done)
            assertTrue(second is AgentReply.Repeated)
            assertEquals(1, tool.executions.size)
        }
    }

    @Test
    fun verifyFailureStopsChain() {
        runBlocking {
            val first = FakeTool(ToolSpec("step.one", ArgsSchema.EMPTY, { _, _ -> 1 }), verifyResult = false)
            val second = FakeTool(ToolSpec("step.two", ArgsSchema.EMPTY, { _, _ -> 1 }))
            val agent = agentWith(first, second)

            val reply = agent.handle(
                Utterance.Command(intent("step.one", then = listOf(intent("step.two", utteranceId = "u1")))),
            )

            assertTrue(reply is AgentReply.Failed)
            assertEquals(1, first.executions.size)
            assertEquals(0, second.executions.size)
        }
    }

    @Test
    fun chainContinuesWhenVerifyPasses() {
        runBlocking {
            val first = FakeTool(
                ToolSpec("step.one", ArgsSchema.EMPTY, { _, _ -> 1 }),
                result = ToolResult(true, "первый шаг"),
            )
            val second = FakeTool(
                ToolSpec("step.two", ArgsSchema.EMPTY, { _, _ -> 1 }),
                result = ToolResult(true, "второй шаг"),
            )
            val agent = agentWith(first, second)

            val reply = agent.handle(
                Utterance.Command(intent("step.one", then = listOf(intent("step.two", utteranceId = "u1")))),
            )

            assertTrue(reply is AgentReply.Done)
            assertEquals("второй шаг", (reply as AgentReply.Done).message)
            assertEquals(1, first.executions.size)
            assertEquals(1, second.executions.size)
        }
    }

    @Test
    fun undoUsesInverseTool() {
        runBlocking {
            val create = FakeTool(
                ToolSpec("note.create", ArgsSchema.of(ArgField("text", ArgType.TEXT)), { _, _ -> 1 }, inverse = "note.delete"),
                result = ToolResult(
                    ok = true,
                    message = "Записал заметку.",
                    inverse = InverseAction("note.delete", Args.of("id" to ArgValue.Number(7L))),
                ),
            )
            val delete = FakeTool(
                ToolSpec("note.delete", ArgsSchema.of(ArgField("id", ArgType.NUMBER)), { _, _ -> 3 }),
                result = ToolResult(true, "Заметка удалена."),
            )
            val agent = agentWith(create, delete)

            val done = agent.handle(Utterance.Command(intent("note.create", textArgs("text", "купить хлеб"))))
            assertTrue(done is AgentReply.Done)
            assertTrue((done as AgentReply.Done).undoAvailable)

            val undone = agent.handle(Utterance.Meta("u2", "отмени последнее действие", MetaKind.UNDO_LAST))

            assertTrue(undone is AgentReply.Done)
            assertEquals(1, delete.executions.size)
            assertEquals(7L, delete.executions[0].first.number("id"))
        }
    }

    @Test
    fun undoOnEmptyStackSaysNothingToCancel() {
        runBlocking {
            val agent = agentWith()
            val reply = agent.handle(Utterance.Meta("u1", "отмени последнее действие", MetaKind.UNDO_LAST))
            assertTrue(reply is AgentReply.Nothing)
        }
    }

    @Test
    fun silenceJournalSkipsExactlyOnePhrase() {
        runBlocking {
            val journal = InMemoryJournal()
            val tool = FakeTool(ToolSpec("note.create", ArgsSchema.EMPTY, { _, _ -> 1 }))
            val agent = agentWith(tool, journal = journal)

            agent.handle(Utterance.Meta("u1", "не записывай это", MetaKind.SILENCE_JOURNAL))
            assertEquals(1, journal.size())

            agent.handle(Utterance.Command(intent("note.create", utteranceId = "u2")))
            assertEquals(1, journal.size())

            agent.handle(Utterance.Command(intent("note.create", utteranceId = "u3")))
            assertEquals(2, journal.size())
        }
    }

    @Test
    fun silenceJournalSkipsModelAnswer() {
        runBlocking {
            val journal = InMemoryJournal()
            val agent = agentWith(journal = journal)

            agent.handle(Utterance.Meta("u1", "не записывай это", MetaKind.SILENCE_JOURNAL))
            assertEquals(1, journal.size())

            agent.recordModelReply("u2", "свари мне борщ", "llm: ответ", "Борщ варится около часа.")
            assertEquals(1, journal.size())

            agent.recordModelReply("u3", "свари мне суп", "llm: ответ", "Суп варится быстрее.")
            assertEquals(2, journal.size())
            assertEquals("ответ модели", journal.recent(1)[0].decision)
        }
    }

    @Test
    fun newCommandCancelsPendingConfirmation() {
        runBlocking {
            val note = FakeTool(ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }))
            val battery = FakeTool(ToolSpec("battery.status", ArgsSchema.EMPTY, { _, _ -> 0 }))
            val agent = agentWith(note, battery)

            agent.handle(Utterance.Command(intent("note.delete")))
            assertNotNull(agent.pendingConfirmation())

            val reply = agent.handle(Utterance.Command(intent("battery.status", utteranceId = "u2")))

            assertTrue(reply is AgentReply.Done)
            assertNull(agent.pendingConfirmation())
            assertEquals(0, note.executions.size)
        }
    }

    @Test
    fun failedExecutionIsReportedAndNotRepeated() {
        runBlocking {
            val tool = FakeTool(
                ToolSpec("wifi.set", ArgsSchema.EMPTY, { _, _ -> 1 }),
                result = ToolResult(ok = false, message = "Не могу переключить Wi-Fi."),
            )
            val agent = agentWith(tool)

            val reply = agent.handle(Utterance.Command(intent("wifi.set")))

            assertTrue(reply is AgentReply.Failed)
            assertEquals("Не могу переключить Wi-Fi.", (reply as AgentReply.Failed).message)
        }
    }

    @Test
    fun notUnderstoodAsksAgain() {
        runBlocking {
            val agent = agentWith()
            val reply = agent.handle(Utterance.NotUnderstood("u1", "включи что-нибудь", 0.3))
            assertTrue(reply is AgentReply.AskAgain)
            assertEquals(AskReason.NOT_UNDERSTOOD, (reply as AgentReply.AskAgain).reason)
        }
    }

    @Test
    fun clarificationQuestionIsReturned() {
        runBlocking {
            val agent = agentWith()
            val reply = agent.handle(
                Utterance.Clarify("u1", "поставь будильник", "На какое время поставить будильник?", listOf("время"), 0.9),
            )
            assertTrue(reply is AgentReply.AskAgain)
            assertEquals("На какое время поставить будильник?", (reply as AgentReply.AskAgain).message)
        }
    }

    @Test
    fun answerWithoutPendingConfirmationDoesNothing() {
        runBlocking {
            val agent = agentWith()
            val reply = agent.handle(Utterance.Answer("u1", "да", ConfirmationAnswer.YES))
            assertTrue(reply is AgentReply.Nothing)
        }
    }

    @Test
    fun lockScreenRefusalIsReported() {
        runBlocking {
            val tool = FakeTool(ToolSpec("note.create", ArgsSchema.EMPTY, { _, _ -> 1 }))
            val agent = agentWith(tool)
            val reply = agent.handle(Utterance.Command(intent("note.create")), DeviceState(locked = true))
            assertTrue(reply is AgentReply.Refused)
            assertEquals(0, tool.executions.size)
        }
    }
}
