package net.jarvis.agent.tools.a11y

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.NameNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

private val EMPTY: Args = Args.EMPTY
private val STATE = DeviceState()

class FakeReader(var result: ScreenReadResult = ScreenReadResult.ServiceUnavailable) : ScreenReader {
    var calls = 0

    override suspend fun read(): ScreenReadResult {
        calls++
        return result
    }
}

class FakeLocker(
    var result: LockResult = LockResult.ServiceUnavailable,
    var locked: Boolean? = null,
) : ScreenLocker {
    var calls = 0

    override suspend fun lock(): LockResult {
        calls++
        return result
    }

    override fun isLocked(): Boolean? = locked
}

class FakeApps(
    var current: String? = null,
    var closeResult: AppActionResult = AppActionResult.Done,
    var previousResult: AppActionResult = AppActionResult.Done,
) : ScreenApps {
    var closeCalls = 0
    var previousCalls = 0

    /** Что окажется на экране после успешного действия. */
    var afterClose: String? = null
    var afterPrevious: String? = null

    override fun foreground(): String? = current

    override suspend fun close(): AppActionResult {
        closeCalls++
        if (closeResult is AppActionResult.Done) current = afterClose
        return closeResult
    }

    override suspend fun previous(): AppActionResult {
        previousCalls++
        if (previousResult is AppActionResult.Done) current = afterPrevious
        return previousResult
    }
}

class FakeRecorder(
    var startResult: RecordResult = RecordResult.NeedsConsent,
    var stopResult: StopResult = StopResult.NotRecording,
) : ScreenRecorder {
    var recording = false
    var startCalls = 0
    var stopCalls = 0

    override fun isRecording(): Boolean = recording

    override suspend fun start(): RecordResult {
        startCalls++
        if (startResult is RecordResult.Started || startResult is RecordResult.AlreadyRecording) recording = true
        return startResult
    }

    override suspend fun stop(): StopResult {
        stopCalls++
        recording = false
        return stopResult
    }
}

class FakeUnread(var count: Int? = 0) : UnreadSource {
    var asked: String? = null

    override fun unreadCount(contact: String): Int? {
        asked = contact
        return count
    }
}

private fun content(app: String, vararg lines: String) =
    ScreenReadResult.Content(ScreenContent(app, "net.test." + app.lowercase(), lines.toList()))

class ScreenContentTest {

    @Test
    fun mentionsFindsContactInLines() {
        val screen = ScreenContent("Telegram", "org.telegram", listOf("Мама", "Привет!"))
        assertTrue(screen.mentions("мама"))
        assertTrue(screen.mentions("Мама"))
    }

    @Test
    fun mentionsFindsContactInAppLabel() {
        val screen = ScreenContent("Мама", "com.example", listOf("Чат"))
        assertTrue(screen.mentions("мама"))
    }

    @Test
    fun mentionsRejectsOtherNamesAndBlanks() {
        val screen = ScreenContent("Telegram", "org.telegram", listOf("Мама", "Привет!"))
        assertFalse(screen.mentions("Ольга"))
        assertFalse(screen.mentions("   "))
    }
}

class ScreenDescribeToolTest {

    @Test
    fun describesAppAndFirstLines() = runBlocking {
        val reader = FakeReader(content("Telegram", "Мама", "Привет!", "Как дела?", "Ещё строка", "И ещё", "Лишняя"))
        val tool = ScreenDescribeTool(reader)

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Telegram"))
        assertTrue(result.message.contains("Мама"))
        assertTrue(result.message.contains("И ещё"))
        assertFalse(result.message.contains("Лишняя"))
        assertEquals("Telegram", result.data["app"])
        assertEquals("6", result.data["lines"])
        assertTrue(tool.verify(EMPTY))
        assertEquals(1, reader.calls)
    }

    @Test
    fun unknownAppIsNamedHonestly() = runBlocking {
        val tool = ScreenDescribeTool(FakeReader(ScreenReadResult.Content(ScreenContent("", "", listOf("Текст")))))

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("неизвестное приложение"))
    }

    @Test
    fun nothingVisibleIsReportedHonestly() = runBlocking {
        val tool = ScreenDescribeTool(FakeReader(ScreenReadResult.NothingVisible))

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("не выдумываю"))
        assertEquals("nothing_visible", result.failure)
        assertFalse(tool.verify(EMPTY))
    }

    @Test
    fun serviceUnavailableExplainsWhatToDo() = runBlocking {
        val tool = ScreenDescribeTool(FakeReader())

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("Служба доступности не включена"))
        assertEquals("service_unavailable", result.failure)
    }

    @Test
    fun failureKeepsReason() = runBlocking {
        val tool = ScreenDescribeTool(FakeReader(ScreenReadResult.Failed("окно недоступно")))

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("окно недоступно"))
        assertEquals("failed", result.failure)
    }

    @Test
    fun verifyNeedsSuccessfulRead() = runBlocking {
        val tool = ScreenDescribeTool(FakeReader())
        assertFalse(tool.verify(EMPTY))
    }

    @Test
    fun specIsReadOnlyLevelZero() {
        val tool = ScreenDescribeTool(FakeReader())
        assertEquals("screen.describe", tool.spec.id)
        assertEquals(0, tool.spec.level(EMPTY, STATE))
        assertTrue(tool.spec.offline)
        assertFalse(tool.spec.allowedWhenLocked)
    }
}

class ScreenReadTextToolTest {

    @Test
    fun readsAllVisibleLines() = runBlocking {
        val tool = ScreenReadTextTool(FakeReader(content("Заметки", "Купить хлеб", "Позвонить маме")))

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Купить хлеб"))
        assertTrue(result.message.contains("Позвонить маме"))
        assertEquals("2", result.data["lines"])
        assertTrue(tool.verify(EMPTY))
    }

    @Test
    fun longScreenIsTrimmedForSpeech() = runBlocking {
        val lines = List(200) { "строка номер " + it + " с длинным текстом, который не поместится целиком" }
        val tool = ScreenReadTextTool(FakeReader(ScreenReadResult.Content(ScreenContent("Браузер", "com.browser", lines))))

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.length <= 1000)
    }

    @Test
    fun nothingVisibleIsReportedHonestly() = runBlocking {
        val tool = ScreenReadTextTool(FakeReader(ScreenReadResult.NothingVisible))

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("nothing_visible", result.failure)
        assertFalse(tool.verify(EMPTY))
    }

    @Test
    fun serviceUnavailableExplainsWhatToDo() = runBlocking {
        val result = ScreenReadTextTool(FakeReader()).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("service_unavailable", result.failure)
    }

    @Test
    fun failureKeepsReason() = runBlocking {
        val result = ScreenReadTextTool(FakeReader(ScreenReadResult.Failed("нет окна"))).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("нет окна"))
    }

    @Test
    fun specIsReadOnlyLevelZero() {
        val tool = ScreenReadTextTool(FakeReader())
        assertEquals("screen.read_text", tool.spec.id)
        assertEquals(0, tool.spec.level(EMPTY, STATE))
        assertFalse(tool.spec.allowedWhenLocked)
    }
}

class ScreenLockToolTest {

    @Test
    fun locksScreen() = runBlocking {
        val locker = FakeLocker(LockResult.Locked, locked = true)
        val tool = ScreenLockTool(locker)

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("Экран заблокирован.", result.message)
        assertEquals(1, locker.calls)
        assertTrue(tool.verify(EMPTY))
    }

    @Test
    fun unsupportedIsReportedHonestly() = runBlocking {
        val tool = ScreenLockTool(FakeLocker(LockResult.Unsupported("система не дала заблокировать экран"), locked = false))

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("система не дала"))
        assertEquals("unsupported", result.failure)
        assertFalse(tool.verify(EMPTY))
    }

    @Test
    fun serviceUnavailableExplainsWhatToDo() = runBlocking {
        val result = ScreenLockTool(FakeLocker()).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("service_unavailable", result.failure)
    }

    @Test
    fun failureKeepsReason() = runBlocking {
        val result = ScreenLockTool(FakeLocker(LockResult.Failed("сбой"))).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("сбой"))
    }

    @Test
    fun verifyFailsWhenStateUnknown() = runBlocking {
        val tool = ScreenLockTool(FakeLocker(LockResult.Locked, locked = null))
        tool.execute(EMPTY, "u1")

        assertFalse(tool.verify(EMPTY))
    }

    @Test
    fun specIsLevelOne() {
        val tool = ScreenLockTool(FakeLocker())
        assertEquals("screen.lock", tool.spec.id)
        assertEquals(1, tool.spec.level(EMPTY, STATE))
        assertFalse(tool.spec.allowedWhenLocked)
    }
}

class ChatScreenshotToolTest {

    private fun args(contact: String) = Args.of("contact" to ArgValue.Text(contact))

    private fun frame(path: String, bytes: Long = 2048L) =
        CaptureResult.Frame(path = path, width = 1080, height = 2400, bytes = bytes)

    @Test
    fun levelThreeWhenThereAreUnread() {
        val tool = ChatScreenshotTool(FakeCapture(), FakeReader(), FakeUnread(2))

        assertEquals(3, tool.spec.level(args("Мама"), STATE))
    }

    @Test
    fun levelZeroWithoutUnread() {
        val tool = ChatScreenshotTool(FakeCapture(), FakeReader(), FakeUnread(0))

        assertEquals(0, tool.spec.level(args("Мама"), STATE))
    }

    @Test
    fun levelThreeWhenUnreadIsUnknown() {
        val tool = ChatScreenshotTool(FakeCapture(), FakeReader(), FakeUnread(null))

        assertEquals(3, tool.spec.level(args("Мама"), STATE))
    }

    @Test
    fun levelThreeWithoutContact() {
        val tool = ChatScreenshotTool(FakeCapture(), FakeReader(), FakeUnread(0))

        assertEquals(3, tool.spec.level(EMPTY, STATE))
    }

    @Test
    fun unreadIsAskedForNamedContact() {
        val unread = FakeUnread(0)
        val tool = ChatScreenshotTool(FakeCapture(), FakeReader(), unread)

        tool.spec.level(args("Мама"), STATE)

        assertEquals("мама", unread.asked)
    }

    @Test
    fun contactIsCanonicalizedBeforeMatching() = runBlocking {
        val unread = FakeUnread(1)
        val tool = ChatScreenshotTool(
            FakeCapture(CaptureResult.Blank),
            FakeReader(content("Telegram", "Мама", "Привет!")),
            unread,
            object : NameNormalizer {
                override fun canonical(name: String): String = name.trim().lowercase().removeSuffix("ой")
            },
        )

        assertEquals(3, tool.spec.level(args("мамой"), STATE))
        assertEquals("мам", unread.asked)

        val result = tool.execute(args("мамой"), "u1")

        assertEquals("blank_frame", result.failure)
    }

    @Test
    fun describeNamesContact() {
        val tool = ChatScreenshotTool(FakeCapture(), FakeReader(), FakeUnread(0))

        assertTrue(tool.describe(args("Мама")).contains("Мама"))
    }

    @Test
    fun chatMustBeOpenOnScreen() = runBlocking {
        val capture = FakeCapture()
        val tool = ChatScreenshotTool(capture, FakeReader(content("Telegram", "Ольга", "Привет")), FakeUnread(0))

        val result = tool.execute(args("Мама"), "u1")

        assertFalse(result.ok)
        assertEquals("chat_not_open", result.failure)
        assertTrue(result.message.contains("не отметить сообщения прочитанными"))
        assertEquals(0, capture.calls)
    }

    @Test
    fun nothingVisibleMeansChatIsNotOpen() = runBlocking {
        val capture = FakeCapture()
        val tool = ChatScreenshotTool(capture, FakeReader(ScreenReadResult.NothingVisible), FakeUnread(0))

        val result = tool.execute(args("Мама"), "u1")

        assertFalse(result.ok)
        assertEquals("chat_not_open", result.failure)
        assertEquals(0, capture.calls)
    }

    @Test
    fun openChatIsCaptured() = runBlocking {
        val file = File.createTempFile("jarvis-chat", ".png")
        file.writeBytes(ByteArray(2048))
        try {
            val tool = ChatScreenshotTool(
                FakeCapture(frame(file.absolutePath, file.length())),
                FakeReader(content("Telegram", "Мама", "Привет!")),
                FakeUnread(0),
            )

            val result = tool.execute(args("мама"), "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("мама", ignoreCase = true))
            assertEquals(file.absolutePath, result.data["path"])
            assertTrue(tool.verify(args("мама")))
        } finally {
            file.delete()
        }
    }

    @Test
    fun blankFrameIsReportedHonestly() = runBlocking {
        val tool = ChatScreenshotTool(
            FakeCapture(CaptureResult.Blank),
            FakeReader(content("Telegram", "Мама", "Привет!")),
            FakeUnread(0),
        )

        val result = tool.execute(args("Мама"), "u1")

        assertFalse(result.ok)
        assertEquals("blank_frame", result.failure)
        assertTrue(result.message.contains("не выдумываю"))
        assertFalse(tool.verify(args("Мама")))
    }

    @Test
    fun readerServiceUnavailableIsReported() = runBlocking {
        val capture = FakeCapture()
        val tool = ChatScreenshotTool(capture, FakeReader(), FakeUnread(0))

        val result = tool.execute(args("Мама"), "u1")

        assertFalse(result.ok)
        assertEquals("service_unavailable", result.failure)
        assertEquals(0, capture.calls)
    }

    @Test
    fun readerFailureKeepsReason() = runBlocking {
        val result = ChatScreenshotTool(FakeCapture(), FakeReader(ScreenReadResult.Failed("нет окна")), FakeUnread(0))
            .execute(args("Мама"), "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("нет окна"))
    }

    @Test
    fun missingContactIsReported() = runBlocking {
        val result = ChatScreenshotTool(FakeCapture(), FakeReader(), FakeUnread(0)).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_contact", result.failure)
    }

    @Test
    fun verifyFailsWhenFileDisappeared() = runBlocking {
        val file = File.createTempFile("jarvis-chat", ".png")
        file.writeBytes(ByteArray(16))
        val tool = ChatScreenshotTool(
            FakeCapture(frame(file.absolutePath, file.length())),
            FakeReader(content("Telegram", "Мама")),
            FakeUnread(0),
        )
        tool.execute(args("Мама"), "u1")
        file.delete()

        assertFalse(tool.verify(args("Мама")))
    }

    @Test
    fun specIsOfflineAndNotAllowedWhenLocked() {
        val tool = ChatScreenshotTool(FakeCapture(), FakeReader(), FakeUnread(0))
        assertEquals("screen.chat_screenshot", tool.spec.id)
        assertTrue(tool.spec.offline)
        assertFalse(tool.spec.allowedWhenLocked)
    }
}

class ScreenRecordToolsTest {

    @Test
    fun startWithoutConsentIsHonest() = runBlocking {
        val recorder = FakeRecorder(RecordResult.NeedsConsent)
        val tool = ScreenRecordStartTool(recorder)

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("needs_consent", result.failure)
        assertTrue(result.message.contains("Подтверди в окне"))
        assertFalse(tool.verify(EMPTY))
    }

    @Test
    fun startReportsInverseStop() = runBlocking {
        val recorder = FakeRecorder(RecordResult.Started)
        val tool = ScreenRecordStartTool(recorder)

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("screen.record_stop", result.inverse?.toolId)
        assertTrue(tool.verify(EMPTY))
    }

    @Test
    fun alreadyRecordingIsNotAnError() = runBlocking {
        val tool = ScreenRecordStartTool(FakeRecorder(RecordResult.AlreadyRecording))

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("уже идёт"))
    }

    @Test
    fun startFailureKeepsReason() = runBlocking {
        val result = ScreenRecordStartTool(FakeRecorder(RecordResult.Failed("кодек недоступен"))).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("кодек недоступен"))
    }

    @Test
    fun startSpecIsLevelThree() {
        val tool = ScreenRecordStartTool(FakeRecorder())
        assertEquals("screen.record_start", tool.spec.id)
        assertEquals(3, tool.spec.level(EMPTY, STATE))
        assertEquals("screen.record_stop", tool.spec.inverse)
    }

    @Test
    fun stopReportsSavedFile() = runBlocking {
        val file = File.createTempFile("jarvis-record", ".mp4")
        file.writeBytes(ByteArray(4096))
        try {
            val recorder = FakeRecorder(stopResult = StopResult.Saved(file.absolutePath, 12_000L, file.length()))
            val tool = ScreenRecordStopTool(recorder)

            val result = tool.execute(EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("12 секунд"))
            assertEquals(file.absolutePath, result.data["path"])
            assertTrue(tool.verify(EMPTY))
        } finally {
            file.delete()
        }
    }

    @Test
    fun stopWithoutRecordingIsHonest() = runBlocking {
        val tool = ScreenRecordStopTool(FakeRecorder())

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("не велась"))
        assertTrue(tool.verify(EMPTY))
    }

    @Test
    fun stopFailureKeepsReason() = runBlocking {
        val tool = ScreenRecordStopTool(FakeRecorder(stopResult = StopResult.Failed("файл не закрылся")))
        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("файл не закрылся"))
        assertFalse(tool.verify(EMPTY))
    }

    @Test
    fun stopVerifyChecksFile() = runBlocking {
        val file = File.createTempFile("jarvis-record", ".mp4")
        file.writeBytes(ByteArray(16))
        val tool = ScreenRecordStopTool(
            FakeRecorder(stopResult = StopResult.Saved(file.absolutePath, 1_000L, file.length())),
        )
        tool.execute(EMPTY, "u1")
        file.delete()

        assertFalse(tool.verify(EMPTY))
    }

    @Test
    fun stopSpecIsLevelOne() {
        val tool = ScreenRecordStopTool(FakeRecorder())
        assertEquals("screen.record_stop", tool.spec.id)
        assertEquals(1, tool.spec.level(EMPTY, STATE))
    }
}

class AppToolsTest {

    private fun args(name: String) = Args.of("name" to ArgValue.Text(name))

    @Test
    fun closeRemovesAppFromScreen() = runBlocking {
        val apps = FakeApps(current = "Telegram").apply { afterClose = "Рабочий стол" }
        val tool = AppCloseTool(apps)

        val result = tool.execute(args("Telegram"), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Убрал"))
        assertTrue(result.message.contains("только система"))
        assertEquals(1, apps.closeCalls)
        assertTrue(tool.verify(args("Telegram")))
    }

    @Test
    fun closeRefusesWhenAnotherAppIsOnScreen() = runBlocking {
        val apps = FakeApps(current = "Chrome").apply { afterClose = "Рабочий стол" }
        val tool = AppCloseTool(apps)

        val result = tool.execute(args("Telegram"), "u1")

        assertFalse(result.ok)
        assertEquals("not_on_screen", result.failure)
        assertTrue(result.message.contains("Chrome"))
        assertEquals(0, apps.closeCalls)
    }

    @Test
    fun closeWithoutNameIsReported() = runBlocking {
        val result = AppCloseTool(FakeApps(current = "Telegram")).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_name", result.failure)
    }

    @Test
    fun closeWithUnreadableScreenIsReported() = runBlocking {
        val result = AppCloseTool(FakeApps(current = null)).execute(args("Telegram"), "u1")

        assertFalse(result.ok)
        assertEquals("unavailable", result.failure)
    }

    @Test
    fun closeServiceUnavailableIsReported() = runBlocking {
        val apps = FakeApps(current = "Telegram", closeResult = AppActionResult.ServiceUnavailable)
        val result = AppCloseTool(apps).execute(args("Telegram"), "u1")

        assertFalse(result.ok)
        assertEquals("service_unavailable", result.failure)
    }

    @Test
    fun closeFailureKeepsReason() = runBlocking {
        val apps = FakeApps(current = "Telegram", closeResult = AppActionResult.Failed("система не отреагировала"))
        val result = AppCloseTool(apps).execute(args("Telegram"), "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("система не отреагировала"))
    }

    @Test
    fun closeVerifyFailsWhenAppStaysOnScreen() = runBlocking {
        val apps = FakeApps(current = "Telegram").apply { afterClose = "Telegram" }
        val tool = AppCloseTool(apps)
        tool.execute(args("Telegram"), "u1")

        assertFalse(tool.verify(args("Telegram")))
    }

    @Test
    fun closeSpecIsLevelOne() {
        val tool = AppCloseTool(FakeApps())
        assertEquals("app.close", tool.spec.id)
        assertEquals(1, tool.spec.level(args("Telegram"), STATE))
    }

    @Test
    fun previousSwitchesApp() = runBlocking {
        val apps = FakeApps(current = "Telegram").apply { afterPrevious = "Chrome" }
        val tool = AppPreviousTool(apps)

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals(1, apps.previousCalls)
        assertTrue(tool.verify(EMPTY))
    }

    @Test
    fun previousNeedsPermissionExplains() = runBlocking {
        val apps = FakeApps(current = "Telegram", previousResult = AppActionResult.NeedsPermission)
        val tool = AppPreviousTool(apps)

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("permission:usage", result.failure)
        assertTrue(result.message.contains("доступ к данным об использовании"))
        assertFalse(tool.verify(EMPTY))
    }

    @Test
    fun previousNothingFoundIsReported() = runBlocking {
        val apps = FakeApps(current = "Telegram", previousResult = AppActionResult.NothingFound)
        val result = AppPreviousTool(apps).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("not_found", result.failure)
    }

    @Test
    fun previousServiceUnavailableIsReported() = runBlocking {
        val apps = FakeApps(current = "Telegram", previousResult = AppActionResult.ServiceUnavailable)
        val result = AppPreviousTool(apps).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("service_unavailable", result.failure)
    }

    @Test
    fun previousFailureKeepsReason() = runBlocking {
        val apps = FakeApps(current = "Telegram", previousResult = AppActionResult.Failed("нет интента"))
        val result = AppPreviousTool(apps).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("нет интента"))
    }

    @Test
    fun previousVerifyFailsWhenScreenDidNotChange() = runBlocking {
        val apps = FakeApps(current = "Telegram").apply { afterPrevious = "Telegram" }
        val tool = AppPreviousTool(apps)
        tool.execute(EMPTY, "u1")

        assertFalse(tool.verify(EMPTY))
    }

    @Test
    fun previousSpecIsLevelOne() {
        val tool = AppPreviousTool(FakeApps())
        assertEquals("app.previous", tool.spec.id)
        assertEquals(1, tool.spec.level(EMPTY, STATE))
    }
}
