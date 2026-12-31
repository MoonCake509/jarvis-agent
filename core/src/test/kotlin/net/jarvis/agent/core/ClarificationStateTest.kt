package net.jarvis.agent.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ожидание уточнения: короткая фраза продолжает начатую команду. */
class ClarificationStateTest {

    private class ScriptedResolver(private var outcome: ClarificationOutcome) : ClarificationResolver {
        val phrases = mutableListOf<String>()

        override fun resolve(
            pending: PendingClarification,
            phrase: String,
            nowMillis: Long,
        ): ClarificationOutcome {
            phrases += phrase
            return outcome
        }
    }

    private fun alarmTool(): FakeTool = FakeTool(
        ToolSpec(
            "alarm.create",
            ArgsSchema.of(ArgField("hour", ArgType.NUMBER), ArgField("minute", ArgType.NUMBER)),
            { _, _ -> 1 },
        ),
    )

    private fun agentWith(tool: Tool, resolver: ClarificationResolver?, clock: Clock = FixedClock(0L)): Agent =
        Agent(registryOf(tool), InMemoryJournal(), clock, clarifications = resolver)

    private fun clarify(utteranceId: String = "u1"): Utterance.Clarify = Utterance.Clarify(
        utteranceId = utteranceId,
        phrase = "поставь будильник",
        question = "На какое время поставить будильник?",
        missing = listOf("время"),
        confidence = 1.0,
        intent = intent("alarm.create", utteranceId = utteranceId, phrase = "поставь будильник"),
    )

    private fun filled(vararg pairs: Pair<String, ArgValue>): ClarificationOutcome.Filled =
        ClarificationOutcome.Filled(Args.of(*pairs), emptyList(), "")

    @Test
    fun answerCompletesTheCommand() {
        runBlocking {
            val tool = alarmTool()
            val resolver = ScriptedResolver(filled("hour" to ArgValue.Number(9L), "minute" to ArgValue.Number(1L)))
            val agent = agentWith(tool, resolver)

            val ask = agent.handle(clarify())
            assertTrue(ask is AgentReply.AskAgain)
            assertNotNull(agent.pendingClarification())

            val reply = agent.handle(Utterance.NotUnderstood("u2", "через минуту", 1.0))

            assertTrue("ожидалось выполнение, получено: " + reply, reply is AgentReply.Done)
            assertEquals(1, tool.executions.size)
            assertEquals(9L, tool.executions[0].first.number("hour"))
            assertEquals(1L, tool.executions[0].first.number("minute"))
            assertEquals("u1", tool.executions[0].second)
            assertNull(agent.pendingClarification())
            assertEquals(listOf("через минуту"), resolver.phrases)
        }
    }

    @Test
    fun remainingSlotAsksAgain() {
        runBlocking {
            val tool = alarmTool()
            val resolver = ScriptedResolver(
                ClarificationOutcome.Filled(Args.of("hour" to ArgValue.Number(9L)), listOf("текст"), "О чём напомнить?"),
            )
            val agent = agentWith(tool, resolver)

            agent.handle(clarify())
            val reply = agent.handle(Utterance.NotUnderstood("u2", "завтра в 10", 1.0))

            assertTrue(reply is AgentReply.AskAgain)
            assertEquals("О чём напомнить?", (reply as AgentReply.AskAgain).message)
            val state = agent.pendingClarification()
            assertNotNull(state)
            assertEquals(listOf("текст"), state!!.missing)
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun rejectedPhraseAsksAgainAndKeepsWaiting() {
        runBlocking {
            val tool = alarmTool()
            val resolver = ScriptedResolver(ClarificationOutcome.Rejected("Кому позвонить?"))
            val agent = agentWith(tool, resolver)

            agent.handle(clarify())
            val reply = agent.handle(Utterance.NotUnderstood("u2", "маме", 1.0))

            assertTrue(reply is AgentReply.AskAgain)
            assertEquals("Кому позвонить?", (reply as AgentReply.AskAgain).message)
            assertNotNull(agent.pendingClarification())
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun newCommandDropsClarification() {
        runBlocking {
            val alarm = alarmTool()
            val battery = FakeTool(ToolSpec("battery.status", ArgsSchema.EMPTY, { _, _ -> 0 }))
            val resolver = ScriptedResolver(ClarificationOutcome.NewCommand)
            val agent = Agent(registryOf(alarm, battery), InMemoryJournal(), FixedClock(0L), clarifications = resolver)

            agent.handle(clarify())
            val reply = agent.handle(Utterance.Command(intent("battery.status", utteranceId = "u2")))

            assertTrue(reply is AgentReply.Done)
            assertNull(agent.pendingClarification())
            assertEquals(0, alarm.executions.size)
        }
    }

    @Test
    fun metaDropsClarification() {
        runBlocking {
            val tool = alarmTool()
            val resolver = ScriptedResolver(filled("hour" to ArgValue.Number(9L), "minute" to ArgValue.Number(1L)))
            val agent = agentWith(tool, resolver)

            agent.handle(clarify())
            agent.handle(Utterance.Meta("u2", "не записывай это", MetaKind.SILENCE_JOURNAL))

            assertNull(agent.pendingClarification())
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun timeoutForgetsClarification() {
        runBlocking {
            val tool = alarmTool()
            val clock = FixedClock(0L)
            val resolver = ScriptedResolver(filled("hour" to ArgValue.Number(9L), "minute" to ArgValue.Number(1L)))
            val agent = agentWith(tool, resolver, clock)

            agent.handle(clarify())
            clock.advance(61_000L)
            val reply = agent.handle(Utterance.NotUnderstood("u2", "через минуту", 1.0))

            assertTrue("ожидалась отмена по таймауту, получено: " + reply, reply is AgentReply.Cancelled)
            assertTrue((reply as AgentReply.Cancelled).message.contains("Ничего не делаю"))
            assertNull(agent.pendingClarification())
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun clarificationIsNotStartedWhileConfirmationPending() {
        runBlocking {
            val deleting = FakeTool(ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }))
            val resolver = ScriptedResolver(filled("hour" to ArgValue.Number(9L), "minute" to ArgValue.Number(1L)))
            val agent = Agent(registryOf(deleting), InMemoryJournal(), FixedClock(0L), clarifications = resolver)

            agent.handle(Utterance.Command(intent("note.delete", utteranceId = "u0")))
            assertNotNull(agent.pendingConfirmation())

            val reply = agent.handle(clarify())

            assertTrue(reply is AgentReply.AskAgain)
            assertNull(agent.pendingClarification())
        }
    }

    @Test
    fun clarificationWithoutTemplateDoesNotWait() {
        runBlocking {
            val tool = alarmTool()
            val resolver = ScriptedResolver(filled("hour" to ArgValue.Number(9L), "minute" to ArgValue.Number(1L)))
            val agent = agentWith(tool, resolver)

            val reply = agent.handle(
                Utterance.Clarify("u1", "поставь будильник", "На какое время поставить будильник?", emptyList(), 1.0),
            )

            assertTrue(reply is AgentReply.AskAgain)
            assertNull(agent.pendingClarification())
        }
    }

    @Test
    fun expireClarificationForgetsState() {
        runBlocking {
            val tool = alarmTool()
            val resolver = ScriptedResolver(filled("hour" to ArgValue.Number(9L), "minute" to ArgValue.Number(1L)))
            val agent = agentWith(tool, resolver)

            agent.handle(clarify())
            val expired = agent.expireClarification("u1")

            assertTrue(expired is AgentReply.Cancelled)
            assertTrue((expired as AgentReply.Cancelled).message.contains("Ничего не делаю"))
            assertNull(agent.pendingClarification())
            assertNull(agent.expireClarification("u1"))
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun withoutResolverClarificationIsNotRemembered() {
        runBlocking {
            val tool = alarmTool()
            val agent = agentWith(tool, null)

            agent.handle(clarify())
            val reply = agent.handle(Utterance.NotUnderstood("u2", "через минуту", 1.0))

            assertTrue(reply is AgentReply.AskAgain)
            assertEquals(AskReason.NOT_UNDERSTOOD, (reply as AgentReply.AskAgain).reason)
            assertNull(agent.pendingClarification())
        }
    }

    @Test
    fun toolChoiceIsRememberedForNextPhrase() {
        runBlocking {
            val tool = FakeTool(
                ToolSpec("reminder.cancel", ArgsSchema.EMPTY, { _, _ -> 1 }),
                clarifyResult = Clarification(
                    "Какое напоминание отменить?",
                    listOf("позвонить маме — сегодня в 11:14", "купить хлеб — сегодня в 12:00"),
                    listOf(11L, 12L),
                    allowAll = true,
                ),
            )
            val agent = agentWith(tool, ScriptedResolver(filled()))

            val ask = agent.handle(Utterance.Command(intent("reminder.cancel", utteranceId = "u1")))

            assertTrue(ask is AgentReply.AskAgain)
            assertEquals(AskReason.AMBIGUOUS, (ask as AgentReply.AskAgain).reason)
            val state = agent.pendingClarification()
            assertNotNull(state)
            assertEquals(listOf("выбор"), state!!.missing)
            assertEquals("Какое напоминание отменить?", state.question)
            assertEquals(2, state.options.size)
            assertEquals(listOf(11L, 12L), state.optionIds)
            assertTrue(state.allowAll)
        }
    }

    @Test
    fun toolChoiceWithoutIdsIsNotRemembered() {
        runBlocking {
            val tool = FakeTool(
                ToolSpec("calc.eval", ArgsSchema.EMPTY, { _, _ -> 1 }),
                clarifyResult = Clarification("Что посчитать?", listOf("15 процентов от 4200")),
            )
            val agent = agentWith(tool, ScriptedResolver(filled()))

            val ask = agent.handle(Utterance.Command(intent("calc.eval", utteranceId = "u1")))

            assertTrue(ask is AgentReply.AskAgain)
            assertNull(agent.pendingClarification())
        }
    }
}