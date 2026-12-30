package net.jarvis.agent.tools.system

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

/** Инструменты этапа 2: SMS, банкоматы, часовой пояс, подключённые устройства. */
class Stage2SystemToolsTest {

    private class FakeSmsSender(var result: SmsResult = SmsResult.Sent) : SmsSender {

        val sent = mutableListOf<Pair<String, String>>()
        private var last: SentSms? = null

        override suspend fun send(number: String, text: String): SmsResult {
            sent += number to text
            if (result is SmsResult.Sent) last = SentSms(number, text)
            return result
        }

        override fun lastSent(): SentSms? = last
    }

    private class FakeContacts(var result: ContactLookup) : ContactDirectory {
        override suspend fun find(nameKey: String): ContactLookup = result
    }

    private class FakePlaces(var result: PlacesResult) : PlacesService {
        var asked = 0

        override suspend fun nearestAtms(limit: Int): PlacesResult {
            asked = limit
            return result
        }
    }

    private class FakeDevices(var result: DevicesResult) : ConnectedDevicesReader {
        override fun read(): DevicesResult = result
    }

    private class FakeClock(private val time: CityTime?) : WorldClock {
        override fun lookup(city: String): CityTime? = time
    }

    private fun mama(): ContactLookup = ContactLookup.Found(listOf(Contact("Мама", "+79990001122", "мама")))

    private fun smsArgs(text: String = "буду в 8"): Args = Args.of(
        "name" to ArgValue.Text("маме"),
        "nameKey" to ArgValue.Text("мама"),
        "text" to ArgValue.Text(text),
    )

    private fun intent(toolId: String, args: Args = Args.EMPTY): Intent = Intent(
        toolId = toolId,
        args = args,
        confidence = 1.0,
        utteranceId = "u1",
        phrase = toolId,
    )

    private fun registryOf(vararg tools: net.jarvis.agent.core.Tool): ToolRegistry {
        val registry = ToolRegistry()
        tools.forEach { registry.register(it) }
        return registry
    }

    // --- SMS ---

    @Test
    fun smsSendsToContactNumber() = runBlocking {
        val sender = FakeSmsSender()
        val tool = SmsSendTool(FakeContacts(mama()), sender)

        val result = tool.execute(smsArgs(), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Мама"))
        assertEquals(listOf("+79990001122" to "буду в 8"), sender.sent)
        assertTrue(tool.verify(smsArgs()))
    }

    @Test
    fun smsWithoutPermissionIsHonest() = runBlocking {
        val tool = SmsSendTool(FakeContacts(mama()), FakeSmsSender(SmsResult.NeedsPermission("SEND_SMS")))

        val result = tool.execute(smsArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("permission:SEND_SMS", result.failure)
    }

    @Test
    fun smsFailureIsHonest() = runBlocking {
        val tool = SmsSendTool(FakeContacts(mama()), FakeSmsSender(SmsResult.Failed("нет сети")))

        val result = tool.execute(smsArgs(), "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("нет сети"))
        assertFalse(tool.verify(smsArgs()))
    }

    @Test
    fun smsWithoutContactIsHonest() = runBlocking {
        val tool = SmsSendTool(FakeContacts(ContactLookup.Found(emptyList())), FakeSmsSender())

        val result = tool.execute(smsArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("contact_not_found", result.failure)
    }

    @Test
    fun smsWithAmbiguousContactAsksAgain() = runBlocking {
        val two = ContactLookup.Found(listOf(Contact("Мама", "+79990001122", "мама"), Contact("Маша", "+79990001133", "маша")))
        val tool = SmsSendTool(FakeContacts(two), FakeSmsSender())

        val result = tool.execute(smsArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("ambiguous", result.failure)
    }

    @Test
    fun smsWithoutContactsPermissionIsHonest() = runBlocking {
        val tool = SmsSendTool(FakeContacts(ContactLookup.NoPermission), FakeSmsSender())

        val result = tool.execute(smsArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("permission:contacts", result.failure)
    }

    @Test
    fun smsVerifyFailsWithoutSend() = runBlocking {
        val tool = SmsSendTool(FakeContacts(mama()), FakeSmsSender())

        assertFalse(tool.verify(smsArgs()))
    }

    @Test
    fun smsGateConfirmsAtLevelThree() = runBlocking {
        val gate = Gate(registryOf(SmsSendTool(FakeContacts(mama()), FakeSmsSender())))

        val decision = gate.decide(intent("sms.send", smsArgs()), DeviceState())

        val confirm = decision as GateDecision.Confirm
        assertEquals(3, confirm.request.level)
        assertEquals(ConfirmMode.YES, confirm.request.mode)
        assertTrue(confirm.request.prompt.contains("маме"))
    }

    @Test
    fun smsGateRefusesWithoutNetwork() = runBlocking {
        val gate = Gate(registryOf(SmsSendTool(FakeContacts(mama()), FakeSmsSender())))

        val decision = gate.decide(intent("sms.send", smsArgs()), DeviceState(offline = true))

        assertEquals(RefuseReason.NEEDS_NETWORK, (decision as GateDecision.Refuse).reason)
    }

    @Test
    fun smsGateAsksWhenArgumentsAreMissing() = runBlocking {
        val gate = Gate(registryOf(SmsSendTool(FakeContacts(mama()), FakeSmsSender())))

        val decision = gate.decide(intent("sms.send"), DeviceState())

        assertTrue(decision is GateDecision.AskAgain)
    }

    // --- Банкоматы ---

    @Test
    fun atmReadsNearestPlaces() = runBlocking {
        val places = FakePlaces(
            PlacesResult.Found(
                listOf(
                    PlaceItem("Банкомат Сбербанка", 320, 55.75, 37.61),
                    PlaceItem("Банкомат ВТБ", 1_250, 55.76, 37.62),
                ),
            ),
        )
        val tool = AtmTool(places)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Банкомат Сбербанка"))
        assertTrue(result.message.contains("320 м"))
        assertTrue(result.message.contains("1,3 км"))
        assertEquals(3, places.asked)
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun atmSaysWhenNothingFound() = runBlocking {
        val tool = AtmTool(FakePlaces(PlacesResult.NothingFound))

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("не нашёл"))
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun atmWithoutLocationIsHonest() = runBlocking {
        val tool = AtmTool(FakePlaces(PlacesResult.NoLocation))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_location", result.failure)
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun atmOfflineIsHonest() = runBlocking {
        val tool = AtmTool(FakePlaces(PlacesResult.Offline))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("offline", result.failure)
    }

    @Test
    fun atmLimitsCount() = runBlocking {
        val places = FakePlaces(PlacesResult.Found(listOf(PlaceItem("банкомат", 100, 55.0, 37.0))))
        val tool = AtmTool(places)

        tool.execute(Args.of("limit" to ArgValue.Number(9L)), "u1")

        assertEquals(5, places.asked)
    }

    @Test
    fun atmGateActsAndRefusesWithoutNetwork() = runBlocking {
        val gate = Gate(registryOf(AtmTool(FakePlaces(PlacesResult.NothingFound))))

        val online = gate.decide(intent("places.atm"), DeviceState())
        val offline = gate.decide(intent("places.atm"), DeviceState(offline = true))

        assertEquals(0, (online as GateDecision.Act).level)
        assertEquals(RefuseReason.NEEDS_NETWORK, (offline as GateDecision.Refuse).reason)
    }

    // --- Часовой пояс ---

    @Test
    fun timeZoneReportsOffsetAndTime() = runBlocking {
        val tool = TimeZoneTool(FakeClock(CityTime("Лондон", "Europe/London")))

        val result = tool.execute(Args.of("city" to ArgValue.Text("Лондон")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Лондон"))
        assertTrue(result.message.contains("UTC"))
        assertEquals("Europe/London", result.data["zone"])
        assertTrue(tool.verify(Args.of("city" to ArgValue.Text("Лондон"))))
    }

    @Test
    fun timeZoneUnknownCityIsHonest() = runBlocking {
        val tool = TimeZoneTool(FakeClock(null))

        val result = tool.execute(Args.of("city" to ArgValue.Text("Атлантида")), "u1")

        assertFalse(result.ok)
        assertEquals("unknown_city", result.failure)
        assertFalse(tool.verify(Args.of("city" to ArgValue.Text("Атлантида"))))
    }

    @Test
    fun timeZoneWorksOfflineAndActsAtOnce() = runBlocking {
        val tool = TimeZoneTool(FakeClock(CityTime("Москва", "Europe/Moscow")))
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("time.zone", Args.of("city" to ArgValue.Text("Москва"))), DeviceState(offline = true))

        assertTrue(tool.spec.offline)
        assertEquals(0, (decision as GateDecision.Act).level)
    }

    // --- Подключённые устройства ---

    @Test
    fun connectedDevicesListsThem() = runBlocking {
        val tool = ConnectedDevicesTool(
            FakeDevices(
                DevicesResult.Devices(
                    listOf(
                        ConnectedDevice("Наушники Sony", "bluetooth"),
                        ConnectedDevice("Флешка", "usb"),
                    ),
                ),
            ),
        )

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Наушники Sony"))
        assertTrue(result.message.contains("Bluetooth"))
        assertTrue(result.message.contains("Флешка"))
        assertTrue(result.message.contains("USB"))
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun connectedDevicesSaysWhenEmpty() = runBlocking {
        val tool = ConnectedDevicesTool(FakeDevices(DevicesResult.Devices(emptyList())))

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("ничего не подключено"))
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun connectedDevicesWithoutPermissionIsHonest() = runBlocking {
        val tool = ConnectedDevicesTool(FakeDevices(DevicesResult.NeedsPermission("BLUETOOTH_CONNECT")))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("permission:BLUETOOTH_CONNECT", result.failure)
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun connectedDevicesGateActsAtLevelZero() = runBlocking {
        val gate = Gate(registryOf(ConnectedDevicesTool(FakeDevices(DevicesResult.Devices(emptyList())))))

        val decision = gate.decide(intent("device.connected"), DeviceState())

        assertEquals(0, (decision as GateDecision.Act).level)
    }

    // --- Общее ---

    @Test
    fun stage2ToolsAreNotAllowedWhenLocked() {
        val tools = registryOf(
            SmsSendTool(FakeContacts(mama()), FakeSmsSender()),
            AtmTool(FakePlaces(PlacesResult.NothingFound)),
            TimeZoneTool(FakeClock(null)),
            ConnectedDevicesTool(FakeDevices(DevicesResult.Devices(emptyList()))),
        ).all()

        assertEquals(4, tools.size)
        assertTrue(tools.all { !it.spec.allowedWhenLocked })
        assertEquals(4, tools.map { it.spec.id }.toSet().size)
    }
}
