package net.jarvis.agent.tools.system

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ConfirmMode
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.Gate
import net.jarvis.agent.core.GateDecision
import net.jarvis.agent.core.Intent
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Файлы этапа 3: последние файлы, поиск, место под фото, очистка загрузок, сжатие фото. */
class Stage3FileToolsTest {

    private class FakeFileStore : FileStore {
        var recentResult: FilesResult<List<FileEntry>> = FilesResult.Ok(emptyList())
        var findResult: FilesResult<List<FileEntry>> = FilesResult.Ok(emptyList())
        var statsResult: FilesResult<PhotosStats> = FilesResult.Ok(PhotosStats(0, 0))
        var clearResult: FilesResult<Int> = FilesResult.Ok(0)
        var compressResult: FilesResult<CompressedPhoto> = FilesResult.Failed("не нашёл фото")
        var recentLimit = -1
        var findAsked: String? = null
        var compressAsked: String? = null
        var compressCalled = false
        var clearCalls = 0

        override suspend fun recent(limit: Int): FilesResult<List<FileEntry>> {
            recentLimit = limit
            return recentResult
        }

        override suspend fun find(name: String): FilesResult<List<FileEntry>> {
            findAsked = name
            return findResult
        }

        override suspend fun photosStats(): FilesResult<PhotosStats> = statsResult

        override suspend fun clearDownloads(): FilesResult<Int> {
            clearCalls++
            return clearResult
        }

        override suspend fun compressPhoto(name: String?): FilesResult<CompressedPhoto> {
            compressCalled = true
            compressAsked = name
            return compressResult
        }
    }

    private fun entry(
        name: String = "report.pdf",
        size: Long = 1_500_000L,
        mime: String = "application/pdf",
    ): FileEntry = FileEntry(
        name = name,
        path = "Download/" + name,
        sizeBytes = size,
        modifiedMillis = 1_700_000_000_000L,
        mimeType = mime,
    )

    private fun limitArgs(limit: Long): Args = Args.of("limit" to ArgValue.Number(limit))

    private fun nameArgs(name: String): Args = Args.of("name" to ArgValue.Text(name))

    private fun intent(toolId: String, args: Args = Args.EMPTY): Intent = Intent(
        toolId = toolId,
        args = args,
        confidence = 1.0,
        utteranceId = "u1",
        phrase = toolId,
    )

    private fun registryOf(vararg tools: Tool): ToolRegistry {
        val registry = ToolRegistry()
        tools.forEach { registry.register(it) }
        return registry
    }

    // --- Последние файлы ---

    @Test
    fun recentFilesListsNamesAndSizes() = runBlocking {
        val store = FakeFileStore()
        store.recentResult = FilesResult.Ok(
            listOf(
                entry("report.pdf", 1_500_000L, "application/pdf"),
                entry("photo.jpg", 450_000L, "image/jpeg"),
            ),
        )
        val tool = RecentFilesTool(store)

        val result = tool.execute(limitArgs(5), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("report.pdf"))
        assertTrue(result.message.contains("1,4 МБ"))
        assertTrue(result.message.contains("photo.jpg"))
        assertTrue(result.message.contains("439 КБ"))
        assertEquals("2", result.data["count"])
        assertEquals(5, store.recentLimit)
        assertTrue(tool.verify(limitArgs(5)))
    }

    @Test
    fun recentFilesWhenEmptyIsHonest() = runBlocking {
        val tool = RecentFilesTool(FakeFileStore())

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("не нашёл"))
        assertEquals("0", result.data["count"])
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun recentFilesWithoutPermissionIsHonest() = runBlocking {
        val store = FakeFileStore()
        store.recentResult = FilesResult.NoPermission
        val tool = RecentFilesTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("permission:storage", result.failure)
        assertTrue(result.message.contains("Нет разрешения"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun recentFilesWhenStoreFailsIsHonest() = runBlocking {
        val store = FakeFileStore()
        store.recentResult = FilesResult.Failed("диск занят")
        val tool = RecentFilesTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("диск занят"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun recentFilesLimitDefaultsToTen() = runBlocking {
        val store = FakeFileStore()
        val tool = RecentFilesTool(store)

        tool.execute(Args.EMPTY, "u1")

        assertEquals(10, store.recentLimit)
    }

    @Test
    fun recentFilesLimitIsClamped() = runBlocking {
        val store = FakeFileStore()
        val tool = RecentFilesTool(store)

        tool.execute(limitArgs(0), "u1")
        assertEquals(1, store.recentLimit)
        tool.execute(limitArgs(999), "u1")
        assertEquals(50, store.recentLimit)
        tool.execute(limitArgs(3), "u1")
        assertEquals(3, store.recentLimit)
    }

    @Test
    fun recentFilesVerifyFailsBeforeExecution() = runBlocking {
        val tool = RecentFilesTool(FakeFileStore())

        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun recentFilesGateActsAtLevelZero() = runBlocking {
        val tool = RecentFilesTool(FakeFileStore())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("files.recent", limitArgs(5)), DeviceState())

        assertEquals(0, (decision as GateDecision.Act).level)
        assertEquals(0, tool.spec.level(limitArgs(5), DeviceState()))
        assertTrue(tool.spec.offline)
    }

    // --- Поиск файла ---

    @Test
    fun findFileReportsMatches() = runBlocking {
        val store = FakeFileStore()
        store.findResult = FilesResult.Ok(listOf(entry("report-2026.pdf")))
        val tool = FindFileTool(store)

        val result = tool.execute(nameArgs("report"), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Нашёл файлы"))
        assertTrue(result.message.contains("report-2026.pdf"))
        assertEquals("report", store.findAsked)
        assertEquals("1", result.data["count"])
        assertTrue(tool.verify(nameArgs("report")))
    }

    @Test
    fun findFileWhenNotFoundSaysSo() = runBlocking {
        val store = FakeFileStore()
        val tool = FindFileTool(store)

        val result = tool.execute(nameArgs("отчёт"), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Не нашёл файл «отчёт»"))
        assertEquals("0", result.data["count"])
        assertTrue(tool.verify(nameArgs("отчёт")))
    }

    @Test
    fun findFileWithoutNameIsRefused() = runBlocking {
        val store = FakeFileStore()
        val tool = FindFileTool(store)

        val empty = tool.execute(Args.EMPTY, "u1")
        val blank = tool.execute(nameArgs("   "), "u1")

        assertFalse(empty.ok)
        assertEquals("no_name", empty.failure)
        assertFalse(blank.ok)
        assertEquals("no_name", blank.failure)
        assertNull(store.findAsked)
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun findFileWithoutPermissionIsHonest() = runBlocking {
        val store = FakeFileStore()
        store.findResult = FilesResult.NoPermission
        val tool = FindFileTool(store)

        val result = tool.execute(nameArgs("report"), "u1")

        assertFalse(result.ok)
        assertEquals("permission:storage", result.failure)
        assertFalse(tool.verify(nameArgs("report")))
    }

    @Test
    fun findFileWhenStoreFailsIsHonest() = runBlocking {
        val store = FakeFileStore()
        store.findResult = FilesResult.Failed("сбой поиска")
        val tool = FindFileTool(store)

        val result = tool.execute(nameArgs("report"), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("сбой поиска"))
        assertFalse(tool.verify(nameArgs("report")))
    }

    @Test
    fun findFileVerifyFailsBeforeExecution() = runBlocking {
        val tool = FindFileTool(FakeFileStore())

        assertFalse(tool.verify(nameArgs("report")))
    }

    @Test
    fun findFileGateActsAtLevelZero() = runBlocking {
        val tool = FindFileTool(FakeFileStore())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("files.find", nameArgs("report")), DeviceState())

        assertEquals(0, (decision as GateDecision.Act).level)
        assertEquals(0, tool.spec.level(nameArgs("report"), DeviceState()))
        assertTrue(tool.spec.offline)
    }

    // --- Место под фото ---

    @Test
    fun photosSizeReportsCountAndGigabytes() = runBlocking {
        val store = FakeFileStore()
        store.statsResult = FilesResult.Ok(PhotosStats(120, 2_500_000_000L))
        val tool = PhotosSizeTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("В галерее 120 фото, занимают 2,3 ГБ.", result.message)
        assertEquals("120", result.data["count"])
        assertEquals("2,3 ГБ", result.data["size"])
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun photosSizeSinglePhotoUsesSingular() = runBlocking {
        val store = FakeFileStore()
        store.statsResult = FilesResult.Ok(PhotosStats(1, 350_000L))
        val tool = PhotosSizeTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("В галерее 1 фото, занимает 342 КБ.", result.message)
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun photosSizeWhenNoPhotosIsHonest() = runBlocking {
        val tool = PhotosSizeTool(FakeFileStore())

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Фото в галерее не нашёл"))
        assertEquals("0", result.data["count"])
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun photosSizeWithoutPermissionIsHonest() = runBlocking {
        val store = FakeFileStore()
        store.statsResult = FilesResult.NoPermission
        val tool = PhotosSizeTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("permission:photos", result.failure)
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun photosSizeWhenStoreFailsIsHonest() = runBlocking {
        val store = FakeFileStore()
        store.statsResult = FilesResult.Failed("медиатека недоступна")
        val tool = PhotosSizeTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("медиатека недоступна"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun photosSizeVerifyFailsBeforeExecution() = runBlocking {
        val tool = PhotosSizeTool(FakeFileStore())

        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun photosSizeGateActsAtLevelZero() = runBlocking {
        val tool = PhotosSizeTool(FakeFileStore())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("files.photos_size"), DeviceState())

        assertEquals(0, (decision as GateDecision.Act).level)
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState()))
        assertTrue(tool.spec.offline)
    }

    // --- Очистка загрузок ---

    @Test
    fun clearDownloadsDeletesAndReportsCount() = runBlocking {
        val store = FakeFileStore()
        store.clearResult = FilesResult.Ok(2)
        val tool = ClearDownloadsTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("удалено файлов — 2"))
        assertEquals("2", result.data["removed"])
        assertEquals(1, store.clearCalls)
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun clearDownloadsWhenEmptyIsHonest() = runBlocking {
        val tool = ClearDownloadsTool(FakeFileStore())

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("уже пусты"))
        assertEquals("0", result.data["removed"])
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun clearDownloadsWithoutPermissionIsHonest() = runBlocking {
        val store = FakeFileStore()
        store.clearResult = FilesResult.NoPermission
        val tool = ClearDownloadsTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("permission:storage", result.failure)
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun clearDownloadsWhenStoreFailsIsHonest() = runBlocking {
        val store = FakeFileStore()
        store.clearResult = FilesResult.Failed("файл занят")
        val tool = ClearDownloadsTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("файл занят"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun clearDownloadsVerifyFailsBeforeExecution() = runBlocking {
        val tool = ClearDownloadsTool(FakeFileStore())

        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun clearDownloadsVerifyFailsWhenFilesRemain() = runBlocking {
        val store = FakeFileStore()
        store.clearResult = FilesResult.Ok(2)
        store.recentResult = FilesResult.Ok(listOf(entry("leftover.bin", 1024L)))
        val tool = ClearDownloadsTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun clearDownloadsGateConfirmsAtLevelThree() = runBlocking {
        val tool = ClearDownloadsTool(FakeFileStore())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("files.clear_downloads"), DeviceState())

        val confirm = decision as GateDecision.Confirm
        assertEquals(3, confirm.request.level)
        assertEquals(ConfirmMode.YES, confirm.request.mode)
        assertEquals(3, tool.spec.level(Args.EMPTY, DeviceState()))
    }

    // --- Сжатие фото ---

    @Test
    fun compressPhotoReportsSizesAndTelegramRefusal() = runBlocking {
        val store = FakeFileStore()
        store.compressResult = FilesResult.Ok(CompressedPhoto("Download/IMG_1_small.jpg", 3_200_000L, 450_000L))
        val tool = CompressPhotoTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Сжал фото: было 3,1 МБ, стало 439 КБ"))
        assertTrue(result.message.contains("Download/IMG_1_small.jpg"))
        assertTrue(result.message.contains("Telegram не подключён"))
        assertEquals("Download/IMG_1_small.jpg", result.data["path"])
        assertEquals("3200000", result.data["originalBytes"])
        assertEquals("450000", result.data["compressedBytes"])
        assertTrue(store.compressCalled)
        assertNull(store.compressAsked)
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun compressPhotoWithNamePassesName() = runBlocking {
        val store = FakeFileStore()
        store.compressResult = FilesResult.Ok(CompressedPhoto("Download/IMG_1_small.jpg", 3_200_000L, 450_000L))
        val tool = CompressPhotoTool(store)

        val result = tool.execute(nameArgs("IMG_1"), "u1")

        assertTrue(result.ok)
        assertEquals("IMG_1", store.compressAsked)
        assertTrue(result.message.contains("Сжал фото «IMG_1»"))
        assertTrue(tool.verify(nameArgs("IMG_1")))
    }

    @Test
    fun compressPhotoDescribeNamesPhoto() {
        val tool = CompressPhotoTool(FakeFileStore())

        assertEquals("сжать последнее фото", tool.describe(Args.EMPTY))
        assertEquals("сжать последнее фото", tool.describe(nameArgs("   ")))
        assertEquals("сжать фото «IMG_1»", tool.describe(nameArgs("IMG_1")))
    }

    @Test
    fun compressPhotoWithoutPermissionIsHonest() = runBlocking {
        val store = FakeFileStore()
        store.compressResult = FilesResult.NoPermission
        val tool = CompressPhotoTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("permission:photos", result.failure)
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun compressPhotoWhenStoreFailsIsHonest() = runBlocking {
        val store = FakeFileStore()
        store.compressResult = FilesResult.Failed("не нашёл фото «IMG_9»")
        val tool = CompressPhotoTool(store)

        val result = tool.execute(nameArgs("IMG_9"), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("не нашёл фото «IMG_9»"))
        assertFalse(tool.verify(nameArgs("IMG_9")))
    }

    @Test
    fun compressPhotoVerifyFailsBeforeExecution() = runBlocking {
        val tool = CompressPhotoTool(FakeFileStore())

        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun compressPhotoVerifyFailsAfterFailure() = runBlocking {
        val tool = CompressPhotoTool(FakeFileStore())

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun compressPhotoGateConfirmsAtLevelTwo() = runBlocking {
        val tool = CompressPhotoTool(FakeFileStore())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("files.compress_photo", nameArgs("IMG_1")), DeviceState())

        val confirm = decision as GateDecision.Confirm
        assertEquals(2, confirm.request.level)
        assertEquals(ConfirmMode.COUNTDOWN, confirm.request.mode)
        assertEquals(2, tool.spec.level(nameArgs("IMG_1"), DeviceState()))
    }

    // --- Общее ---

    @Test
    fun fileToolsAreOfflineAndNotAllowedWhenLocked() {
        val tools = registryOf(
            RecentFilesTool(FakeFileStore()),
            FindFileTool(FakeFileStore()),
            PhotosSizeTool(FakeFileStore()),
            ClearDownloadsTool(FakeFileStore()),
            CompressPhotoTool(FakeFileStore()),
        ).all()

        assertEquals(5, tools.size)
        assertTrue(tools.all { it.spec.offline })
        assertTrue(tools.all { !it.spec.allowedWhenLocked })
        assertEquals(
            setOf("files.recent", "files.find", "files.photos_size", "files.clear_downloads", "files.compress_photo"),
            tools.map { it.spec.id }.toSet(),
        )
    }
}
