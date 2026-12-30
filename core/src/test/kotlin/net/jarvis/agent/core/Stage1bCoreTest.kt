package net.jarvis.agent.core

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.tools.AgentInsight
import net.jarvis.agent.core.tools.AgentPlanTool
import net.jarvis.agent.core.tools.AgentRepeatTool
import net.jarvis.agent.core.tools.AgentStopListeningTool
import net.jarvis.agent.core.tools.AgentTtsVolumeTool
import net.jarvis.agent.core.tools.AgentWhyTool
import net.jarvis.agent.core.tools.CapabilitiesTool
import net.jarvis.agent.core.tools.DecisionSnapshot
import net.jarvis.agent.core.tools.VoiceControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeVoice(
    var listening: Boolean = true,
    var last: String? = "Заряд 64 процента.",
    var level: Int? = 50,
) : VoiceControl {

    var stops = 0

    override fun stopListening(): String {
        stops++
        listening = false
        return "Больше не слушаю."
    }

    override fun isListening(): Boolean = listening

    override fun repeatLast(): String? = last

    override fun volumeLevel(): Int? = level

    override fun setVolumeDelta(delta: Int): Int? {
        val current = level ?: return null
        val next = (current + delta).coerceIn(0, 100)
        level = next
        return next
    }
}

private class FakeInsight(
    var pending: String? = null,
    var decision: DecisionSnapshot? = null,
) : AgentInsight {
    override fun pendingPlan(): String? = pending
    override fun lastDecision(): DecisionSnapshot? = decision
}

private fun spec(id: String, level: Int, title: String = id, category: String = ToolCategory.OTHER) =
    ToolSpec(id, ArgsSchema.EMPTY, { _, _ -> level }, title = title, category = category)

class Stage1bCoreTest {

    // --- «Что ты умеешь» читает реестр ---

    @Test
    fun capabilitiesCountToolsFromRegistry() {
        runBlocking {
            val registry = registryOf(
                FakeTool(spec("alarm.create", 1, "будильник", ToolCategory.TIME)),
                FakeTool(spec("flashlight.set", 1, "фонарик", ToolCategory.DEVICE)),
                FakeTool(spec("agent.cancel", 1, "отмена", ToolCategory.AGENT)),
            )
            val tool = CapabilitiesTool(registry)
            registry.register(tool)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals("4", result.data["count"])
            assertTrue(result.message.contains("Умею 4 команд"))
            assertTrue(result.message.contains(ToolCategory.DEVICE))
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun capabilitiesListTitlesOfCategory() {
        runBlocking {
            val registry = registryOf(
                FakeTool(spec("alarm.create", 1, "будильник", ToolCategory.TIME)),
                FakeTool(spec("flashlight.set", 1, "фонарик", ToolCategory.DEVICE)),
            )
            val tool = CapabilitiesTool(registry)

            val result = tool.execute(Args.of("category" to ArgValue.Text(ToolCategory.DEVICE)), "u1")

            assertTrue(result.ok)
            assertEquals("1", result.data["count"])
            assertTrue(result.message.contains("фонарик"))
            assertFalse(result.message.contains("будильник"))
        }
    }

    @Test
    fun capabilitiesOfUnknownCategorySaysSo() {
        runBlocking {
            val tool = CapabilitiesTool(registryOf(FakeTool(spec("alarm.create", 1))))
            val result = tool.execute(Args.of("category" to ArgValue.Text("космос")), "u1")
            assertTrue(result.ok)
            assertTrue(result.message.contains("команд нет"))
        }
    }

    @Test
    fun capabilitiesOfEmptyRegistryAreHonest() {
        runBlocking {
            val tool = CapabilitiesTool(ToolRegistry())
            val result = tool.execute(Args.EMPTY, "u1")
            assertTrue(result.ok)
            assertTrue(result.message.contains("не умею ничего"))
            assertFalse(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun capabilitiesSkipToolsThatAreOnlyInverse() {
        runBlocking {
            val hidden = ToolSpec("note.restore", ArgsSchema.EMPTY, { _, _ -> 1 }, announced = false)
            val registry = registryOf(
                FakeTool(spec("alarm.create", 1, "будильник", ToolCategory.TIME)),
                FakeTool(hidden),
            )
            val tool = CapabilitiesTool(registry)
            registry.register(tool)

            val result = tool.execute(Args.EMPTY, "u1")

            assertEquals("2", result.data["count"])
            assertTrue(result.message.contains("Умею 2 команд"))
            assertFalse(result.message.contains("note.restore"))
        }
    }

    @Test
    fun toolSpecTitleDefaultsToId() {
        val plain = ToolSpec("x.y", ArgsSchema.EMPTY, { _, _ -> 0 })
        assertEquals("x.y", plain.title)
        assertEquals(ToolCategory.OTHER, plain.category)
    }

    // --- голос агента: повтори, громче, перестань слушать ---

    @Test
    fun repeatReturnsLastSpokenPhrase() {
        runBlocking {
            val voice = FakeVoice(last = "Заряд 64 процента.")
            val tool = AgentRepeatTool(voice)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals("Заряд 64 процента.", result.message)
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun repeatWithoutHistoryFailsHonestly() {
        runBlocking {
            val tool = AgentRepeatTool(FakeVoice(last = null))
            val result = tool.execute(Args.EMPTY, "u1")
            assertFalse(result.ok)
            assertEquals("nothing_to_repeat", result.failure)
            assertFalse(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun ttsVolumeUpChangesLevelAndReturnsInverse() {
        runBlocking {
            val voice = FakeVoice(level = 50)
            val tool = AgentTtsVolumeTool(voice)

            val result = tool.execute(Args.of("delta" to ArgValue.Number(20L)), "u1")

            assertTrue(result.ok)
            assertEquals(70, voice.level)
            assertEquals("70", result.data["percent"])
            assertNotNull(result.inverse)
            assertEquals(-20L, result.inverse?.args?.number("delta"))
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun ttsVolumeDownAndClamp() {
        runBlocking {
            val voice = FakeVoice(level = 10)
            val tool = AgentTtsVolumeTool(voice)

            val result = tool.execute(Args.of("delta" to ArgValue.Number(-20L)), "u1")

            assertTrue(result.ok)
            assertEquals(0, voice.level)
            assertTrue(result.message.contains("тише"))
        }
    }

    @Test
    fun ttsVolumeWithoutSynthesizerFailsHonestly() {
        runBlocking {
            val tool = AgentTtsVolumeTool(FakeVoice(level = null))
            val result = tool.execute(Args.of("delta" to ArgValue.Number(10L)), "u1")
            assertFalse(result.ok)
            assertEquals("unavailable", result.failure)
            assertFalse(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun stopListeningTurnsMicrophoneOff() {
        runBlocking {
            val voice = FakeVoice(listening = true)
            val tool = AgentStopListeningTool(voice)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals(1, voice.stops)
            assertFalse(voice.listening)
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun stopListeningWhenAlreadyIdleDoesNothing() {
        runBlocking {
            val voice = FakeVoice(listening = false)
            val tool = AgentStopListeningTool(voice)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals(0, voice.stops)
            assertTrue(result.message.contains("не слушаю"))
        }
    }

    // --- «Покажи, что собираешься» и «Почему ты так решил» ---

    @Test
    fun planDescribesPendingConfirmation() {
        runBlocking {
            val tool = AgentPlanTool(FakeInsight(pending = "позвонить маме"))
            val result = tool.execute(Args.EMPTY, "u1")
            assertTrue(result.ok)
            assertEquals("yes", result.data["pending"])
            assertTrue(result.message.contains("позвонить маме"))
        }
    }

    @Test
    fun planWithoutPendingFallsBackToLastDecision() {
        runBlocking {
            val tool = AgentPlanTool(
                FakeInsight(
                    pending = null,
                    decision = DecisionSnapshot("включи фонарик", "flashlight.set {on=да}", 1.0, 1, "выполнено", "Фонарик включён."),
                ),
            )
            val result = tool.execute(Args.EMPTY, "u1")
            assertTrue(result.ok)
            assertEquals("no", result.data["pending"])
            assertTrue(result.message.contains("включи фонарик"))
        }
    }

    @Test
    fun planWithoutAnythingSaysSo() {
        runBlocking {
            val result = AgentPlanTool(FakeInsight()).execute(Args.EMPTY, "u1")
            assertTrue(result.message.contains("ничего не собираюсь"))
        }
    }

    @Test
    fun whyExplainsParseConfidenceAndLevel() {
        runBlocking {
            val tool = AgentWhyTool(
                FakeInsight(
                    decision = DecisionSnapshot(
                        "позвони маме",
                        "call.dial {name=мама}",
                        0.85,
                        2,
                        "подтверждено: да",
                        "Звоню: Мама.",
                    ),
                ),
            )

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("call.dial"))
            assertTrue(result.message.contains("85 процентов"))
            assertTrue(result.message.contains("Уровень 2"))
            assertEquals("2", result.data["level"])
        }
    }

    @Test
    fun whyWithoutJournalSaysSo() {
        runBlocking {
            val result = AgentWhyTool(FakeInsight()).execute(Args.EMPTY, "u1")
            assertTrue(result.message.contains("Решений ещё не было"))
        }
    }

    // --- «Исправь: не Елена, а Ольга» ---

    private fun correctionAgent(tool: Tool, journal: Journal = InMemoryJournal()): Agent =
        Agent(registryOf(tool), journal, FixedClock(0L))

    private val correctionSchema = ArgsSchema.of(
        ArgField("name", ArgType.TEXT),
        ArgField("nameKey", ArgType.TEXT),
    )

    @Test
    fun correctionReplacesArgumentAndAsksAgain() {
        runBlocking {
            val tool = FakeTool(
                ToolSpec("call.dial", correctionSchema, { _, _ -> 3 }),
                describeText = "позвонить Елене",
            )
            val journal = InMemoryJournal()
            val agent = correctionAgent(tool, journal)

            val ask = agent.handle(
                Utterance.Command(
                    intent(
                        "call.dial",
                        Args.of("name" to ArgValue.Text("Елена"), "nameKey" to ArgValue.Text("елен")),
                        phrase = "позвони елене",
                    ),
                ),
            )
            assertTrue(ask is AgentReply.AskConfirmation)

            val corrected = agent.handle(
                Utterance.Correction("u1", "исправь не елена а ольга", "Елена", "Ольга"),
            )

            assertTrue(corrected is AgentReply.AskConfirmation)
            assertEquals(0, tool.executions.size)
            val pending = agent.pendingConfirmation()
            assertNotNull(pending)
            assertEquals("Ольга", pending?.intent?.args?.text("name"))
            assertEquals("ольга", pending?.intent?.args?.text("nameKey"))

            val done = agent.handle(Utterance.Answer("u1", "да", ConfirmationAnswer.YES))
            assertTrue(done is AgentReply.Done)
            assertEquals(1, tool.executions.size)
            assertEquals("Ольга", tool.executions[0].first.text("name"))
            assertTrue(journal.recent(10).any { it.decision == "исправлено владельцем" })
        }
    }

    @Test
    fun correctionWithoutPendingSaysNothingToFix() {
        runBlocking {
            val tool = FakeTool(ToolSpec("call.dial", correctionSchema, { _, _ -> 3 }))
            val agent = correctionAgent(tool)

            val reply = agent.handle(Utterance.Correction("u1", "исправь не елена а ольга", "Елена", "Ольга"))

            assertTrue(reply is AgentReply.Nothing)
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun correctionWithoutMatchAsksAgain() {
        runBlocking {
            val tool = FakeTool(ToolSpec("call.dial", correctionSchema, { _, _ -> 3 }))
            val agent = correctionAgent(tool)
            agent.handle(
                Utterance.Command(
                    intent("call.dial", Args.of("name" to ArgValue.Text("Елена"), "nameKey" to ArgValue.Text("елен"))),
                ),
            )

            val reply = agent.handle(Utterance.Correction("u1", "исправь не мама а ольга", "мама", "Ольга"))

            assertTrue(reply is AgentReply.AskAgain)
            assertEquals(AskReason.AMBIGUOUS, (reply as AgentReply.AskAgain).reason)
            assertNotNull(agent.pendingConfirmation())
        }
    }

    @Test
    fun correctionMatchesCanonicalForm() {
        runBlocking {
            val tool = FakeTool(ToolSpec("call.dial", correctionSchema, { _, _ -> 3 }))
            val agent = Agent(
                registryOf(tool),
                InMemoryJournal(),
                FixedClock(0L),
                nameNormalizer = object : NameNormalizer {
                    override fun canonical(name: String): String = name.lowercase().dropLast(1)
                },
            )
            agent.handle(
                Utterance.Command(
                    intent("call.dial", Args.of("name" to ArgValue.Text("Елене"), "nameKey" to ArgValue.Text("елен"))),
                ),
            )

            agent.handle(Utterance.Correction("u1", "исправь не елена а ольга", "Елена", "Ольге"))

            val pending = agent.pendingConfirmation()
            assertEquals("Ольге", pending?.intent?.args?.text("name"))
            assertEquals("ольг", pending?.intent?.args?.text("nameKey"))
        }
    }

    @Test
    fun correctionReplacesNameByCanonicalKey() {
        runBlocking {
            val tool = FakeTool(ToolSpec("call.dial", correctionSchema, { _, _ -> 3 }))
            val agent = correctionAgent(tool)
            agent.handle(
                Utterance.Command(
                    intent("call.dial", Args.of("name" to ArgValue.Text("маме"), "nameKey" to ArgValue.Text("мама"))),
                ),
            )

            agent.handle(Utterance.Correction("u1", "исправь не мама а ольга", "мама", "ольга"))

            val pending = agent.pendingConfirmation()
            assertEquals("ольга", pending?.intent?.args?.text("name"))
            assertEquals("ольга", pending?.intent?.args?.text("nameKey"))
        }
    }

    // --- строгий режим гейта ---

    @Test
    fun strictModeTurnsLevelOneIntoCountdown() {
        runBlocking {
            val tool = FakeTool(spec("flashlight.set", 1))
            val registry = registryOf(tool)
            val agent = Agent(registry, InMemoryJournal(), FixedClock(0L), Gate(registry, GateConfig(strict = true)))

            val reply = agent.handle(Utterance.Command(intent("flashlight.set")))

            assertTrue(reply is AgentReply.AskConfirmation)
            assertEquals(ConfirmMode.COUNTDOWN, (reply as AgentReply.AskConfirmation).mode)
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun strictModeKeepsReadingImmediate() {
        runBlocking {
            val tool = FakeTool(spec("battery.status", 0))
            val registry = registryOf(tool)
            val agent = Agent(registry, InMemoryJournal(), FixedClock(0L), Gate(registry, GateConfig(strict = true)))

            val reply = agent.handle(Utterance.Command(intent("battery.status")))

            assertTrue(reply is AgentReply.Done)
            assertEquals(1, tool.executions.size)
        }
    }

    @Test
    fun strictModeKeepsLevelThreeAsYes() {
        runBlocking {
            val tool = FakeTool(spec("note.delete", 3))
            val registry = registryOf(tool)
            val agent = Agent(registry, InMemoryJournal(), FixedClock(0L), Gate(registry, GateConfig(strict = true)))

            val reply = agent.handle(Utterance.Command(intent("note.delete")))

            assertTrue(reply is AgentReply.AskConfirmation)
            assertEquals(ConfirmMode.YES, (reply as AgentReply.AskConfirmation).mode)
        }
    }

    // --- логирование ---

    @Test
    fun agentWritesDecisionsToLogSink() {
        runBlocking {
            val sink = CollectingLogSink()
            val previous = JarvisLog.sink
            JarvisLog.sink = sink
            try {
                val tool = FakeTool(spec("battery.status", 0))
                val agent = Agent(registryOf(tool), InMemoryJournal(), FixedClock(0L))
                agent.handle(Utterance.Command(intent("battery.status", phrase = "сколько заряда")))

                val lines = sink.lines()
                assertTrue(lines.any { it.startsWith("DEBUG gate:") && it.contains("battery.status") })
                assertTrue(lines.any { it.startsWith("INFO agent:") && it.contains("выполнено battery.status") })
            } finally {
                JarvisLog.sink = previous
            }
        }
    }

    @Test
    fun failedToolIsLoggedAsWarning() {
        runBlocking {
            val sink = CollectingLogSink()
            val previous = JarvisLog.sink
            JarvisLog.sink = sink
            try {
                val tool = FakeTool(spec("wifi.set", 1), result = ToolResult(false, "Нет прав Shizuku.", failure = "manual"))
                val agent = Agent(registryOf(tool), InMemoryJournal(), FixedClock(0L))
                agent.handle(Utterance.Command(intent("wifi.set")))

                assertTrue(sink.lines().any { it.startsWith("WARN agent:") && it.contains("wifi.set") })
            } finally {
                JarvisLog.sink = previous
            }
        }
    }

    @Test
    fun noopSinkIsDefaultAndCollectingSinkClears() {
        val previous = JarvisLog.sink
        try {
            assertTrue(previous === NoopLogSink || previous is CollectingLogSink)
            val sink = CollectingLogSink()
            JarvisLog.sink = sink
            JarvisLog.i("tag", "one")
            JarvisLog.e("tag", "two", IllegalStateException("boom"))
            assertEquals(2, sink.lines().size)
            assertTrue(sink.lines()[1].contains("IllegalStateException"))
            sink.clear()
            assertEquals(0, sink.lines().size)
            assertNull(null)
        } finally {
            JarvisLog.sink = previous
        }
    }
}
