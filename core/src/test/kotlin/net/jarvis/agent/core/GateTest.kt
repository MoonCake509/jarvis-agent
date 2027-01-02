package net.jarvis.agent.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GateTest {

    private fun meetingTool(): FakeTool = FakeTool(
        spec = ToolSpec(
            id = "calendar.create",
            args = ArgsSchema.of(
                ArgField("title", ArgType.TEXT),
                ArgField("attendees", ArgType.TEXT_LIST, required = false),
            ),
            level = { args, _ -> if ((args.textList("attendees") ?: emptyList()).isNotEmpty()) 3 else 1 },
        ),
        describeText = "встреча",
    )

    private fun gateOf(vararg tools: Tool): Gate = Gate(registryOf(*tools))

    @Test
    fun levelZeroActsImmediately() {
        runBlocking {
            val tool = FakeTool(ToolSpec("battery.status", ArgsSchema.EMPTY, { _, _ -> 0 }))
            val decision = gateOf(tool).decide(intent("battery.status"), DeviceState())
            assertTrue(decision is GateDecision.Act)
            assertEquals(0, (decision as GateDecision.Act).level)
        }
    }

    @Test
    fun levelOneActsImmediately() {
        runBlocking {
            val tool = FakeTool(ToolSpec("flashlight.set", ArgsSchema.EMPTY, { _, _ -> 1 }))
            val decision = gateOf(tool).decide(intent("flashlight.set"), DeviceState())
            assertTrue(decision is GateDecision.Act)
            assertEquals(1, (decision as GateDecision.Act).level)
        }
    }

    @Test
    fun levelIsComputedFromArguments() {
        runBlocking {
            val gate = gateOf(meetingTool())
            val alone = gate.decide(intent("calendar.create", textArgs("title", "обед")), DeviceState())
            assertTrue(alone is GateDecision.Act)
            assertEquals(1, (alone as GateDecision.Act).level)

            val withPeople = gate.decide(
                intent(
                    "calendar.create",
                    Args.of(
                        "title" to ArgValue.Text("встреча"),
                        "attendees" to ArgValue.TextList(listOf("Гордон")),
                    ),
                ),
                DeviceState(),
            )
            assertTrue(withPeople is GateDecision.Confirm)
            val request = (withPeople as GateDecision.Confirm).request
            assertEquals(3, request.level)
            assertEquals(ConfirmMode.YES, request.mode)
        }
    }

    @Test
    fun levelTwoUsesThreeSecondCountdown() {
        runBlocking {
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }), describeText = "Позвонить маме")
            val decision = gateOf(tool).decide(intent("call.dial"), DeviceState())
            assertTrue(decision is GateDecision.Confirm)
            val request = (decision as GateDecision.Confirm).request
            assertEquals(ConfirmMode.COUNTDOWN, request.mode)
            assertEquals(3_000L, request.windowMillis)
            assertTrue(request.prompt.contains("Позвонить маме"))
            assertTrue(request.prompt.contains("отмена"))
        }
    }

    @Test
    fun levelThreeWaitsTenSecondsForYes() {
        runBlocking {
            val tool = FakeTool(ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }), describeText = "удалить заметку")
            val decision = gateOf(tool).decide(intent("note.delete"), DeviceState())
            assertTrue(decision is GateDecision.Confirm)
            val request = (decision as GateDecision.Confirm).request
            assertEquals(ConfirmMode.YES, request.mode)
            assertEquals(10_000L, request.windowMillis)
            assertTrue(request.prompt.contains("Прочитаю"))
            assertTrue(request.prompt.contains("да"))
        }
    }

    @Test
    fun lowConfidenceAsksAgainEvenAtLevelThree() {
        runBlocking {
            val tool = FakeTool(ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }))
            val decision = gateOf(tool).decide(intent("note.delete", confidence = 0.4), DeviceState())
            assertTrue(decision is GateDecision.AskAgain)
            assertEquals(AskReason.LOW_CONFIDENCE, (decision as GateDecision.AskAgain).reason)
        }
    }

    @Test
    fun unknownToolAsksAgain() {
        runBlocking {
            val decision = gateOf().decide(intent("нет.такого"), DeviceState())
            assertTrue(decision is GateDecision.AskAgain)
            assertEquals(AskReason.UNKNOWN_TOOL, (decision as GateDecision.AskAgain).reason)
        }
    }

    @Test
    fun missingArgumentAsksAgain() {
        runBlocking {
            val tool = FakeTool(
                ToolSpec(
                    "alarm.create",
                    ArgsSchema.of(ArgField("hour", ArgType.NUMBER), ArgField("minute", ArgType.NUMBER)),
                    { _, _ -> 1 },
                ),
            )
            val decision = gateOf(tool).decide(intent("alarm.create"), DeviceState())
            assertTrue(decision is GateDecision.AskAgain)
            assertEquals(AskReason.MISSING_ARGUMENT, (decision as GateDecision.AskAgain).reason)
        }
    }

    @Test
    fun wrongArgumentTypeAsksAgain() {
        runBlocking {
            val tool = FakeTool(
                ToolSpec("alarm.create", ArgsSchema.of(ArgField("hour", ArgType.NUMBER)), { _, _ -> 1 }),
            )
            val decision = gateOf(tool).decide(intent("alarm.create", textArgs("hour", "восемь")), DeviceState())
            assertTrue(decision is GateDecision.AskAgain)
            assertEquals(AskReason.MISSING_ARGUMENT, (decision as GateDecision.AskAgain).reason)
        }
    }

    @Test
    fun extraArgumentAsksAgain() {
        runBlocking {
            val tool = FakeTool(ToolSpec("battery.status", ArgsSchema.EMPTY, { _, _ -> 0 }))
            val decision = gateOf(tool).decide(intent("battery.status", textArgs("лишнее", "да")), DeviceState())
            assertTrue(decision is GateDecision.AskAgain)
            assertEquals(AskReason.MISSING_ARGUMENT, (decision as GateDecision.AskAgain).reason)
        }
    }

    @Test
    fun lockedScreenRefusesOtherTools() {
        runBlocking {
            val tool = FakeTool(ToolSpec("note.create", ArgsSchema.EMPTY, { _, _ -> 1 }))
            val decision = gateOf(tool).decide(intent("note.create"), DeviceState(locked = true))
            assertTrue(decision is GateDecision.Refuse)
            assertEquals(RefuseReason.LOCKED_SCREEN, (decision as GateDecision.Refuse).reason)
        }
    }

    @Test
    fun lockedScreenAllowsTimerAlarmFlashlightAndVolume() {
        runBlocking {
            val ids = listOf("timer.create", "alarm.create", "flashlight.set", "volume.set")
            for (id in ids) {
                val tool = FakeTool(ToolSpec(id, ArgsSchema.EMPTY, { _, _ -> 1 }, allowedWhenLocked = true))
                val decision = gateOf(tool).decide(intent(id), DeviceState(locked = true))
                assertTrue("ожидалось действие для " + id, decision is GateDecision.Act)
            }
        }
    }

    @Test
    fun offlineRefusesToolThatNeedsNetwork() {
        runBlocking {
            val tool = FakeTool(ToolSpec("llm.chat", ArgsSchema.EMPTY, { _, _ -> 0 }, offline = false))
            val decision = gateOf(tool).decide(intent("llm.chat"), DeviceState(offline = true))
            assertTrue(decision is GateDecision.Refuse)
            assertEquals(RefuseReason.NEEDS_NETWORK, (decision as GateDecision.Refuse).reason)
        }
    }

    @Test
    fun offlineDoesNotRefuseOfflineTool() {
        runBlocking {
            val tool = FakeTool(ToolSpec("battery.status", ArgsSchema.EMPTY, { _, _ -> 0 }))
            val decision = gateOf(tool).decide(intent("battery.status"), DeviceState(offline = true))
            assertTrue(decision is GateDecision.Act)
        }
    }

    @Test
    fun agentProposalAlwaysWaitsForYes() {
        runBlocking {
            val tool = FakeTool(ToolSpec("flashlight.set", ArgsSchema.EMPTY, { _, _ -> 1 }), describeText = "включить фонарик")
            val decision = gateOf(tool).decide(
                intent("flashlight.set", proposedByAgent = true),
                DeviceState(),
            )
            assertTrue(decision is GateDecision.Confirm)
            val request = (decision as GateDecision.Confirm).request
            assertEquals(ConfirmMode.YES, request.mode)
            assertEquals(10_000L, request.windowMillis)
        }
    }

    @Test
    fun levelOutOfRangeIsClampedToThree() {
        runBlocking {
            val tool = FakeTool(ToolSpec("weird.tool", ArgsSchema.EMPTY, { _, _ -> 9 }))
            val decision = gateOf(tool).decide(intent("weird.tool"), DeviceState())
            assertTrue(decision is GateDecision.Confirm)
            assertEquals(3, (decision as GateDecision.Confirm).request.level)
        }
    }

    @Test
    fun ambiguousToolAsksAgainBeforeActing() {
        runBlocking {
            val tool = FakeTool(
                ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }),
                clarifyResult = Clarification("Какую заметку удалить?", listOf("про ремонт", "про отпуск")),
            )
            val decision = gateOf(tool).decide(intent("note.delete"), DeviceState())
            assertTrue(decision is GateDecision.AskAgain)
            assertEquals(AskReason.AMBIGUOUS, (decision as GateDecision.AskAgain).reason)
            assertTrue((decision as GateDecision.AskAgain).message.contains("Какую заметку"))
        }
    }

    @Test
    fun inverseOfLevelThreeAsksExplicitYes() {
        runBlocking {
            val tool = FakeTool(
                ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }),
                describeText = "удалить заметку",
            )
            val decision = gateOf(tool).decideInverse(
                intent("note.delete"),
                DeviceState(),
                originalLevel = 1,
                originalPhrase = "запиши заметку",
            )
            assertTrue(decision is GateDecision.Confirm)
            val request = (decision as GateDecision.Confirm).request
            assertEquals(3, request.level)
            assertEquals(ConfirmMode.YES, request.mode)
            assertEquals(
                "Отменить «запиши заметку»: удалить заметку. Скажи «да», если всё верно.",
                request.prompt,
            )
        }
    }

    @Test
    fun inverseKeepsLevelOfOriginalAction() {
        runBlocking {
            val tool = FakeTool(ToolSpec("alarm.enable", ArgsSchema.EMPTY, { _, _ -> 1 }))
            val decision = gateOf(tool).decideInverse(
                intent("alarm.enable"),
                DeviceState(),
                originalLevel = 2,
                originalPhrase = "отключи будильники",
            )
            assertTrue(decision is GateDecision.Confirm)
            val request = (decision as GateDecision.Confirm).request
            assertEquals(2, request.level)
            assertEquals(ConfirmMode.YES, request.mode)
        }
    }

    @Test
    fun inverseOfLevelOneActsWithoutConfirmation() {
        runBlocking {
            val tool = FakeTool(ToolSpec("flashlight.set", ArgsSchema.EMPTY, { _, _ -> 1 }))
            val decision = gateOf(tool).decideInverse(
                intent("flashlight.set"),
                DeviceState(),
                originalLevel = 1,
                originalPhrase = "включи фонарик",
            )
            assertTrue(decision is GateDecision.Act)
            assertEquals(1, (decision as GateDecision.Act).level)
        }
    }

    @Test
    fun inverseOnLockedScreenIsRefused() {
        runBlocking {
            val tool = FakeTool(ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }))
            val decision = gateOf(tool).decideInverse(
                intent("note.delete"),
                DeviceState(locked = true),
                originalLevel = 3,
                originalPhrase = "запиши заметку",
            )
            assertTrue(decision is GateDecision.Refuse)
            assertEquals(RefuseReason.LOCKED_SCREEN, (decision as GateDecision.Refuse).reason)
        }
    }

    @Test
    fun inverseWithInvalidArgumentsIsRejected() {
        runBlocking {
            val tool = FakeTool(ToolSpec("note.delete", ArgsSchema.of(ArgField("id", ArgType.NUMBER)), { _, _ -> 3 }))
            val decision = gateOf(tool).decideInverse(
                intent("note.delete", textArgs("selector", "про ремонт")),
                DeviceState(),
                originalLevel = 3,
                originalPhrase = "запиши заметку",
            )
            assertTrue(decision is GateDecision.AskAgain)
            assertEquals(AskReason.MISSING_ARGUMENT, (decision as GateDecision.AskAgain).reason)
        }
    }

    @Test
    fun inverseWithLowConfidenceAsksAgain() {
        runBlocking {
            val tool = FakeTool(ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }))
            val decision = gateOf(tool).decideInverse(
                intent("note.delete", confidence = 0.4),
                DeviceState(),
                originalLevel = 3,
                originalPhrase = "запиши заметку",
            )
            assertTrue(decision is GateDecision.AskAgain)
            assertEquals(AskReason.LOW_CONFIDENCE, (decision as GateDecision.AskAgain).reason)
        }
    }
}
