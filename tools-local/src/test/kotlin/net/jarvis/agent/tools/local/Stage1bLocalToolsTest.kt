package net.jarvis.agent.tools.local

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.InMemoryJournal
import net.jarvis.agent.core.JournalEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId

private class TestScheduler : AlarmScheduler {
    val reminders = mutableListOf<Reminder>()
    val cancelled = mutableListOf<Long>()

    override fun canScheduleExactAlarms(): Boolean = true

    override fun scheduleAlarm(alarm: Alarm): ScheduleResult = ScheduleResult.Scheduled

    override fun cancelAlarm(alarmId: Long) = Unit

    override fun scheduleTimer(timer: TimerItem): ScheduleResult = ScheduleResult.Scheduled

    override fun cancelTimer(timerId: Long) = Unit

    override fun scheduleReminder(reminder: Reminder): ScheduleResult {
        reminders += reminder
        return ScheduleResult.Scheduled
    }

    override fun cancelReminder(reminderId: Long) {
        cancelled += reminderId
    }
}

private fun tempDir(): File = Files.createTempDirectory("jarvis-export").toFile()

private fun argsOf(vararg pairs: Pair<String, ArgValue>): Args = Args.of(*pairs)

class Stage1bLocalToolsTest {

    private val now = LocalDateTime.of(2026, 12, 30, 9, 0)
    private val clock = FixedClock(now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())

    // --- хранилище ---

    @Test
    fun storeSupportsTasksListsAndNotes() {
        runBlocking {
            val store = InMemoryLocalStore()
            val task = store.addTask(TaskItem(text = "купить хлеб", createdAtMillis = 1L))
            assertEquals(task.id, store.task(task.id)?.id)
            assertTrue(store.removeTask(task.id))
            assertNull(store.task(task.id))

            val item = store.addListItem(ListItem(listName = "покупки", text = "молоко"))
            assertEquals("молоко", store.listItem(item.id)?.text)
            assertTrue(store.removeListItem(item.id))
            assertNull(store.listItem(item.id))

            val note = store.addNote(Note(text = "первая", createdAtMillis = 1L))
            assertTrue(store.updateNote(note.copy(text = "первая и вторая")))
            assertEquals("первая и вторая", store.note(note.id)?.text)

            assertTrue(store.createList("отпуск"))
            assertFalse(store.createList("отпуск"))
            assertTrue(store.listNames().contains("отпуск"))
            assertFalse(store.createList(""))
        }
    }

    @Test
    fun listNamesCombineCreatedAndUsed() {
        runBlocking {
            val store = InMemoryLocalStore()
            store.addListItem(ListItem(listName = "покупки", text = "молоко"))
            store.createList("отпуск")
            assertEquals(listOf("отпуск", "покупки"), store.listNames())
            assertFalse(store.createList("покупки"))
        }
    }

    // --- задачи ---

    @Test
    fun taskAddCreatesTaskAndReturnsInverse() {
        runBlocking {
            val store = InMemoryLocalStore()
            val tool = TaskAddTool(store, clock)

            val result = tool.execute(argsOf("text" to ArgValue.Text("купить хлеб")), "u1")

            assertTrue(result.ok)
            assertEquals(1, store.tasks().size)
            assertEquals("task.delete", result.inverse?.toolId)
            assertTrue(tool.verify(argsOf("text" to ArgValue.Text("купить хлеб"))))
        }
    }

    @Test
    fun taskAddWithoutTextFails() {
        runBlocking {
            val tool = TaskAddTool(InMemoryLocalStore(), clock)
            val result = tool.execute(Args.EMPTY, "u1")
            assertFalse(result.ok)
            assertEquals("no_text", result.failure)
        }
    }

    @Test
    fun taskAddWithDueDateMentionsDate() {
        runBlocking {
            val store = InMemoryLocalStore()
            val tool = TaskAddTool(store, clock)
            val due = now.plusDays(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

            val result = tool.execute(
                argsOf("text" to ArgValue.Text("позвонить маме"), "dueAtMillis" to ArgValue.Number(due)),
                "u1",
            )

            assertTrue(result.ok)
            assertTrue(result.message.contains("завтра"))
        }
    }

    @Test
    fun taskDoneMarksAndUndoRestores() {
        runBlocking {
            val store = InMemoryLocalStore()
            val task = store.addTask(TaskItem(text = "купить хлеб"))
            val tool = TaskDoneTool(store)

            val result = tool.execute(argsOf("id" to ArgValue.Number(task.id)), "u1")

            assertTrue(result.ok)
            assertTrue(store.task(task.id)?.done == true)
            assertTrue(tool.verify(argsOf("id" to ArgValue.Number(task.id))))

            val inverse = result.inverse
            assertNotNull(inverse)
            val undone = tool.execute(inverse!!.args, "u2")
            assertTrue(undone.ok)
            assertFalse(store.task(task.id)?.done == true)
        }
    }

    @Test
    fun taskDoneWithoutTasksFails() {
        runBlocking {
            val result = TaskDoneTool(InMemoryLocalStore()).execute(Args.EMPTY, "u1")
            assertFalse(result.ok)
            assertEquals("not_found", result.failure)
        }
    }

    @Test
    fun taskDoneClarifiesWhenSeveral() {
        runBlocking {
            val store = InMemoryLocalStore()
            store.addTask(TaskItem(text = "купить хлеб"))
            store.addTask(TaskItem(text = "купить молоко"))
            val tool = TaskDoneTool(store)

            val clarification = tool.clarify(Args.EMPTY)

            assertNotNull(clarification)
            assertTrue(clarification!!.question.contains("Какую задачу"))
        }
    }

    @Test
    fun taskDoneBySelector() {
        runBlocking {
            val store = InMemoryLocalStore()
            store.addTask(TaskItem(text = "купить хлеб"))
            store.addTask(TaskItem(text = "позвонить маме"))
            val tool = TaskDoneTool(store)

            val result = tool.execute(argsOf("selector" to ArgValue.Text("хлеб")), "u1")

            assertTrue(result.ok)
            assertEquals(1, store.tasks().count { it.done })
        }
    }

    @Test
    fun taskListTodayFiltersByDate() {
        runBlocking {
            val store = InMemoryLocalStore()
            val today = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val tomorrow = now.plusDays(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            store.addTask(TaskItem(text = "сегодня", dueAtMillis = today))
            store.addTask(TaskItem(text = "завтра", dueAtMillis = tomorrow))
            val tool = TaskListTool(store, clock)

            val todayList = tool.execute(argsOf("scope" to ArgValue.Text("today")), "u1")
            val allList = tool.execute(argsOf("scope" to ArgValue.Text("all")), "u2")

            assertTrue(todayList.message.contains("сегодня"))
            assertFalse(todayList.message.contains("завтра"))
            assertEquals("2", allList.data["count"])
        }
    }

    @Test
    fun taskListEmptySaysSo() {
        runBlocking {
            val result = TaskListTool(InMemoryLocalStore(), clock).execute(Args.EMPTY, "u1")
            assertTrue(result.ok)
            assertTrue(result.message.contains("нет"))
        }
    }

    @Test
    fun taskRescheduleMovesAndInverseReturns() {
        runBlocking {
            val store = InMemoryLocalStore()
            val old = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val task = store.addTask(TaskItem(text = "купить хлеб", dueAtMillis = old))
            val tool = TaskRescheduleTool(store)
            val target = now.plusDays(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

            val result = tool.execute(
                argsOf("id" to ArgValue.Number(task.id), "dueAtMillis" to ArgValue.Number(target)),
                "u1",
            )

            assertTrue(result.ok)
            assertEquals(target, store.task(task.id)?.dueAtMillis)
            assertTrue(tool.verify(argsOf("id" to ArgValue.Number(task.id), "dueAtMillis" to ArgValue.Number(target))))

            val inverse = result.inverse
            assertNotNull(inverse)
            tool.execute(inverse!!.args, "u2")
            assertEquals(old, store.task(task.id)?.dueAtMillis)
        }
    }

    @Test
    fun taskRescheduleWithoutDateFails() {
        runBlocking {
            val result = TaskRescheduleTool(InMemoryLocalStore()).execute(Args.EMPTY, "u1")
            assertFalse(result.ok)
            assertEquals("no_date", result.failure)
        }
    }

    @Test
    fun taskDeleteIsLevelThreeAndRemoves() {
        runBlocking {
            val store = InMemoryLocalStore()
            val task = store.addTask(TaskItem(text = "купить хлеб"))
            val tool = TaskDeleteTool(store)

            assertEquals(3, tool.spec.level(Args.EMPTY, DeviceState()))

            val result = tool.execute(argsOf("id" to ArgValue.Number(task.id)), "u1")

            assertTrue(result.ok)
            assertNull(store.task(task.id))
            assertTrue(tool.verify(argsOf("id" to ArgValue.Number(task.id))))
        }
    }

    @Test
    fun taskDeleteOfUnknownTaskFails() {
        runBlocking {
            val result = TaskDeleteTool(InMemoryLocalStore()).execute(argsOf("id" to ArgValue.Number(42L)), "u1")
            assertFalse(result.ok)
            assertEquals("not_found", result.failure)
        }
    }

    // --- списки ---

    @Test
    fun listAddAndShow() {
        runBlocking {
            val store = InMemoryLocalStore()
            val add = ListAddTool(store, clock)
            val show = ListShowTool(store)

            add.execute(argsOf("listName" to ArgValue.Text("покупки"), "text" to ArgValue.Text("молоко")), "u1")
            add.execute(argsOf("listName" to ArgValue.Text("покупки"), "text" to ArgValue.Text("хлеб")), "u2")

            val result = show.execute(argsOf("listName" to ArgValue.Text("покупки")), "u3")

            assertTrue(result.ok)
            assertEquals("2", result.data["count"])
            assertTrue(result.message.contains("молоко"))
            assertTrue(result.message.contains("хлеб"))
        }
    }

    @Test
    fun listAddWithoutArgumentsFails() {
        runBlocking {
            val result = ListAddTool(InMemoryLocalStore(), clock).execute(Args.EMPTY, "u1")
            assertFalse(result.ok)
            assertEquals("no_list", result.failure)
        }
    }

    @Test
    fun listShowOfEmptyListSaysSo() {
        runBlocking {
            val result = ListShowTool(InMemoryLocalStore()).execute(
                argsOf("listName" to ArgValue.Text("покупки")),
                "u1",
            )
            assertTrue(result.ok)
            assertTrue(result.message.contains("пуст"))
        }
    }

    @Test
    fun listClearIsLevelThreeAndEmpties() {
        runBlocking {
            val store = InMemoryLocalStore()
            store.addListItem(ListItem(listName = "покупки", text = "молоко"))
            store.addListItem(ListItem(listName = "покупки", text = "хлеб"))
            val tool = ListClearTool(store)

            assertEquals(3, tool.spec.level(argsOf("listName" to ArgValue.Text("покупки")), DeviceState()))

            val result = tool.execute(argsOf("listName" to ArgValue.Text("покупки")), "u1")

            assertTrue(result.ok)
            assertEquals("2", result.data["count"])
            assertTrue(store.listItems("покупки").isEmpty())
            assertTrue(tool.verify(argsOf("listName" to ArgValue.Text("покупки"))))
        }
    }

    @Test
    fun listCreateMakesEmptyList() {
        runBlocking {
            val store = InMemoryLocalStore()
            val tool = ListCreateTool(store)

            val first = tool.execute(argsOf("listName" to ArgValue.Text("отпуск")), "u1")
            val second = tool.execute(argsOf("listName" to ArgValue.Text("отпуск")), "u2")

            assertTrue(first.message.contains("создан"))
            assertTrue(second.message.contains("уже есть"))
            assertTrue(store.listNames().contains("отпуск"))
            assertTrue(tool.verify(argsOf("listName" to ArgValue.Text("отпуск"))))
        }
    }

    @Test
    fun listRemoveIsInverseOfAdd() {
        runBlocking {
            val store = InMemoryLocalStore()
            val add = ListAddTool(store, clock)
            val remove = ListRemoveTool(store)

            val added = add.execute(argsOf("listName" to ArgValue.Text("покупки"), "text" to ArgValue.Text("молоко")), "u1")
            val inverse = added.inverse
            assertNotNull(inverse)

            val removed = remove.execute(inverse!!.args, "u2")

            assertTrue(removed.ok)
            assertTrue(store.listItems("покупки").isEmpty())
        }
    }

    @Test
    fun listRemoveOfUnknownItemFails() {
        runBlocking {
            val result = ListRemoveTool(InMemoryLocalStore()).execute(argsOf("id" to ArgValue.Number(7L)), "u1")
            assertFalse(result.ok)
            assertEquals("not_found", result.failure)
        }
    }

    // --- заметки ---

    @Test
    fun noteListWeekFiltersOldNotes() {
        runBlocking {
            val store = InMemoryLocalStore()
            val old = now.minusDays(30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            store.addNote(Note(text = "старая", createdAtMillis = old))
            store.addNote(Note(text = "свежая", createdAtMillis = clock.nowMillis()))
            val tool = NoteListTool(store, clock)

            val week = tool.execute(argsOf("period" to ArgValue.Text("week")), "u1")
            val all = tool.execute(Args.EMPTY, "u2")

            assertTrue(week.message.contains("свежая"))
            assertFalse(week.message.contains("старая"))
            assertEquals("2", all.data["count"])
        }
    }

    @Test
    fun noteAppendAddsTextAndInverseRestores() {
        runBlocking {
            val store = InMemoryLocalStore()
            val note = store.addNote(Note(text = "ремонт", createdAtMillis = 1L))
            val append = NoteAppendTool(store)
            val restore = NoteRestoreTool(store)

            val result = append.execute(argsOf("text" to ArgValue.Text("купить краску")), "u1")

            assertTrue(result.ok)
            assertEquals("ремонт купить краску", store.note(note.id)?.text)
            assertTrue(append.verify(argsOf("text" to ArgValue.Text("купить краску"))))

            val inverse = result.inverse
            assertNotNull(inverse)
            restore.execute(inverse!!.args, "u2")
            assertEquals("ремонт", store.note(note.id)?.text)
        }
    }

    @Test
    fun noteAppendBySelectorChoosesNote() {
        runBlocking {
            val store = InMemoryLocalStore()
            store.addNote(Note(text = "ремонт", createdAtMillis = 1L))
            store.addNote(Note(text = "отпуск", createdAtMillis = 2L))
            val tool = NoteAppendTool(store)

            tool.execute(
                argsOf("text" to ArgValue.Text("взять паспорт"), "selector" to ArgValue.Text("отпуск")),
                "u1",
            )

            assertEquals("отпуск взять паспорт", store.notes()[1].text)
            assertEquals("ремонт", store.notes()[0].text)
        }
    }

    @Test
    fun noteAppendWithoutNotesFails() {
        runBlocking {
            val result = NoteAppendTool(InMemoryLocalStore()).execute(
                argsOf("text" to ArgValue.Text("что-то")),
                "u1",
            )
            assertFalse(result.ok)
            assertEquals("not_found", result.failure)
        }
    }

    @Test
    fun noteAppendClarifiesWhenSeveralMatch() {
        runBlocking {
            val store = InMemoryLocalStore()
            store.addNote(Note(text = "ремонт кухни", createdAtMillis = 1L))
            store.addNote(Note(text = "ремонт ванной", createdAtMillis = 2L))
            val tool = NoteAppendTool(store)

            val clarification = tool.clarify(
                argsOf("text" to ArgValue.Text("краска"), "selector" to ArgValue.Text("ремонт")),
            )

            assertNotNull(clarification)
            assertTrue(clarification!!.question.contains("Какую заметку"))
        }
    }

    @Test
    fun noteSearchFindsByQuery() {
        runBlocking {
            val store = InMemoryLocalStore()
            store.addNote(Note(text = "ремонт кухни", createdAtMillis = 1L))
            store.addNote(Note(text = "список покупок", createdAtMillis = 2L))
            val tool = NoteSearchTool(store)

            val found = tool.execute(argsOf("query" to ArgValue.Text("ремонт")), "u1")
            val missing = tool.execute(argsOf("query" to ArgValue.Text("космос")), "u2")

            assertTrue(found.message.contains("ремонт кухни"))
            assertEquals("1", found.data["count"])
            assertTrue(missing.message.contains("не нашёл"))
        }
    }

    @Test
    fun noteSearchWithoutQueryFails() {
        runBlocking {
            val result = NoteSearchTool(InMemoryLocalStore()).execute(Args.EMPTY, "u1")
            assertFalse(result.ok)
            assertEquals("no_query", result.failure)
        }
    }

    @Test
    fun noteRestoreOfUnknownNoteFails() {
        runBlocking {
            val result = NoteRestoreTool(InMemoryLocalStore()).execute(
                argsOf("id" to ArgValue.Number(5L), "text" to ArgValue.Text("текст")),
                "u1",
            )
            assertFalse(result.ok)
            assertEquals("not_found", result.failure)
        }
    }

    // --- напоминания ---

    @Test
    fun reminderSnoozeMovesAndReschedules() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = TestScheduler()
            val reminder = store.addReminder(Reminder(triggerAtMillis = 1_000L, text = "полить цветы"))
            val tool = ReminderSnoozeTool(store, scheduler)

            val result = tool.execute(
                argsOf("minutes" to ArgValue.Number(60L), "all" to ArgValue.Flag(true)),
                "u1",
            )

            assertTrue(result.ok)
            assertEquals(1_000L + 3_600_000L, store.reminder(reminder.id)?.triggerAtMillis)
            assertTrue(scheduler.cancelled.contains(reminder.id))
            assertEquals(1, scheduler.reminders.size)
            assertTrue(tool.verify(argsOf("minutes" to ArgValue.Number(60L))))
        }
    }

    @Test
    fun reminderSnoozeInverseReturnsTime() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = TestScheduler()
            store.addReminder(Reminder(triggerAtMillis = 1_000L, text = "полить цветы"))
            val tool = ReminderSnoozeTool(store, scheduler)

            val forward = tool.execute(argsOf("minutes" to ArgValue.Number(60L)), "u1")
            val inverse = forward.inverse
            assertNotNull(inverse)

            tool.execute(inverse!!.args, "u2")

            assertEquals(1_000L, store.reminders()[0].triggerAtMillis)
        }
    }

    @Test
    fun reminderSnoozeIsAlwaysLevelOne() {
        val tool = ReminderSnoozeTool(InMemoryLocalStore(), TestScheduler())
        assertEquals(1, tool.spec.level(argsOf("minutes" to ArgValue.Number(60L)), DeviceState()))
        assertEquals(
            1,
            tool.spec.level(
                argsOf("minutes" to ArgValue.Number(60L), "all" to ArgValue.Flag(true)),
                DeviceState(),
            ),
        )
        assertEquals(
            1,
            tool.spec.level(
                argsOf("minutes" to ArgValue.Number(-60L), "ids" to ArgValue.TextList(listOf("1"))),
                DeviceState(),
            ),
        )
    }

    @Test
    fun reminderSnoozeWithoutRemindersSaysSo() {
        runBlocking {
            val result = ReminderSnoozeTool(InMemoryLocalStore(), TestScheduler()).execute(
                argsOf("minutes" to ArgValue.Number(60L)),
                "u1",
            )
            assertTrue(result.ok)
            assertTrue(result.message.contains("нет"))
        }
    }

    @Test
    fun reminderSnoozeWithoutMinutesFails() {
        runBlocking {
            val result = ReminderSnoozeTool(InMemoryLocalStore(), TestScheduler()).execute(Args.EMPTY, "u1")
            assertFalse(result.ok)
            assertEquals("no_minutes", result.failure)
        }
    }

    // --- экспорт ---

    @Test
    fun exportCreatesFileThatReadsBackWithRecords() {
        runBlocking {
            val store = InMemoryLocalStore()
            val journal = InMemoryJournal()
            store.addNote(Note(text = "заметка", createdAtMillis = 1L))
            store.addTask(TaskItem(text = "купить хлеб", createdAtMillis = 2L))
            store.addListItem(ListItem(listName = "покупки", text = "молоко"))
            store.addAlarm(Alarm(hour = 8, minute = 25))
            journal.record(
                JournalEntry(
                    timestampMillis = 5L,
                    utteranceId = "u1",
                    phrase = "запиши заметку",
                    parse = "note.create {text=заметка}",
                    confidence = 1.0,
                    level = 1,
                    decision = "выполнено",
                    result = "Записал заметку.",
                ),
            )
            val directory = tempDir()
            val sink = FileExportSink(directory)
            val tool = DataExportTool(store, journal, sink, clock)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(tool.verify(Args.EMPTY))
            val files = directory.listFiles() ?: emptyArray()
            assertEquals(1, files.size)
            assertTrue(files[0].name.startsWith("jarvis-export-"))
            assertTrue(files[0].length() > 0L)

            val counts = ExportBuilder.counts(files[0].readBytes())
            assertNotNull(counts)
            assertEquals(1L, counts?.get("notes"))
            assertEquals(1L, counts?.get("tasks"))
            assertEquals(1L, counts?.get("listItems"))
            assertEquals(1L, counts?.get("alarms"))
            assertEquals(1L, counts?.get("journal"))
            assertEquals(1L, counts?.get("lists"))
            assertEquals(6L, ExportBuilder.total(counts ?: emptyMap()))
            assertEquals("6", result.data["records"])
        }
    }

    @Test
    fun exportOfEmptyStoreIsStillValid() {
        runBlocking {
            val directory = tempDir()
            val tool = DataExportTool(InMemoryLocalStore(), InMemoryJournal(), FileExportSink(directory), clock)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals("0", result.data["records"])
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun exportIsLevelThreeAndNotAllowedWhenLocked() {
        val tool = DataExportTool(InMemoryLocalStore(), InMemoryJournal(), FileExportSink(tempDir()), clock)
        assertEquals(3, tool.spec.level(Args.EMPTY, DeviceState()))
        assertFalse(tool.spec.allowedWhenLocked)
        assertTrue(tool.describe(Args.EMPTY).contains("выгрузить"))
    }

    @Test
    fun exportWithoutPermissionSaysSoHonestly() {
        runBlocking {
            val sink = object : ExportSink {
                override suspend fun write(name: String, bytes: ByteArray): ExportResult =
                    ExportResult.NeedsPermission

                override suspend fun readLast(): ByteArray? = null
            }
            val tool = DataExportTool(InMemoryLocalStore(), InMemoryJournal(), sink, clock)

            val result = tool.execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertEquals("permission", result.failure)
            assertFalse(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun exportVerifyFailsWhenFileDisappeared() {
        runBlocking {
            val directory = tempDir()
            val sink = FileExportSink(directory)
            val tool = DataExportTool(InMemoryLocalStore(), InMemoryJournal(), sink, clock)
            tool.execute(Args.EMPTY, "u1")

            directory.listFiles()?.forEach { it.delete() }

            assertFalse(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun exportCountsRejectForeignFile() {
        val notOurZip = byteArrayOf(1, 2, 3, 4)
        assertNull(ExportBuilder.counts(notOurZip))
        assertNull(ExportBuilder.counts(ByteArray(0)))
    }

    @Test
    fun exportVerifyFailsWithoutExecution() {
        runBlocking {
            val tool = DataExportTool(InMemoryLocalStore(), InMemoryJournal(), FileExportSink(tempDir()), clock)
            assertFalse(tool.verify(Args.EMPTY))
        }
    }
}
