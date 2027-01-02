package net.jarvis.agent.tools.local.db

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.JournalEntry
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.sync.ApplyOutcome
import net.jarvis.agent.sync.PushAck
import net.jarvis.agent.sync.PushStatus
import net.jarvis.agent.sync.SyncEntityType
import net.jarvis.agent.sync.SyncRecord
import net.jarvis.agent.sync.SyncTime
import net.jarvis.agent.tools.local.Alarm
import net.jarvis.agent.tools.local.AlarmLegacyMigration
import net.jarvis.agent.tools.local.ListItem
import net.jarvis.agent.tools.local.Note
import net.jarvis.agent.tools.local.Reminder
import net.jarvis.agent.tools.local.TaskItem
import net.jarvis.agent.tools.local.TimerItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomSyncLocalPortTest {

    private val dao = FakeJarvisDao()
    private val clock = FixedClock(10_000L)
    private val device = "test-dev"
    private val store = RoomLocalStore(dao, clock, device)
    private val journal = RoomJournal(dao, clock, device)
    private val port = RoomSyncLocalPort(dao, device, clock)

    private fun at(millis: Long): String = SyncTime.format(millis)

    private suspend fun ack(record: SyncRecord, version: Long = 1L, status: PushStatus = PushStatus.APPLIED, updatedAt: String = record.updatedAt) {
        port.acknowledge(listOf(PushAck(record.type, record.id, status, version, updatedAt)))
    }

    private fun noteRecord(
        id: String,
        millis: Long,
        text: String? = "с сервера",
        version: Long = 1L,
        deleted: Boolean = false,
    ): SyncRecord = SyncRecord(
        type = SyncEntityType.NOTE,
        id = id,
        updatedAt = at(millis),
        deleted = deleted,
        payload = if (deleted || text == null) null else Json.obj(
            "text" to Json.str(text),
            "createdAtMillis" to Json.num(1_000L),
        ),
        version = version,
    )

    /** Полезная нагрузка журнала, как её отправляет клиент: только метаданные (блок 21, H1). */
    private fun journalPayload(utteranceId: String, toolId: String = "note.create"): JsonValue = Json.obj(
        "timestampMillis" to Json.num(1_500L),
        "utteranceId" to Json.str(utteranceId),
        "toolId" to Json.str(toolId),
        "ok" to Json.bool(true),
        "confidence" to Json.num(0.75),
        "level" to Json.num(2),
        "decision" to Json.str("выполнено"),
    )

    private fun journalRecord(id: String, millis: Long, utteranceId: String, version: Long = 1L): SyncRecord =
        SyncRecord(
            type = SyncEntityType.JOURNAL,
            id = id,
            updatedAt = at(millis),
            payload = journalPayload(utteranceId),
            version = version,
        )

    private fun alarmRecord(id: String, millis: Long, hour: Int, minute: Int, label: String, version: Long = 1L): SyncRecord =
        SyncRecord(
            type = SyncEntityType.ALARM,
            id = id,
            updatedAt = at(millis),
            payload = Json.obj(
                "hour" to Json.num(hour),
                "minute" to Json.num(minute),
                "enabled" to Json.bool(true),
                "daysMask" to Json.num(0),
                "label" to Json.str(label),
                "dateEpochDay" to JsonValue.Null,
                "skipEpochDay" to JsonValue.Null,
                "createdAtMillis" to Json.num(0L),
            ),
            version = version,
        )

    private fun reminderRecord(id: String, millis: Long, text: String, version: Long = 1L): SyncRecord = SyncRecord(
        type = SyncEntityType.REMINDER,
        id = id,
        updatedAt = at(millis),
        payload = Json.obj(
            "triggerAtMillis" to Json.num(50_000L),
            "text" to Json.str(text),
            "done" to Json.bool(false),
            "createdAtMillis" to Json.num(0L),
        ),
        version = version,
    )

    private fun taskRecord(id: String, millis: Long, text: String, dueAtMillis: Long?, version: Long = 1L): SyncRecord = SyncRecord(
        type = SyncEntityType.TASK,
        id = id,
        updatedAt = at(millis),
        payload = Json.obj(
            "text" to Json.str(text),
            "dueAtMillis" to (dueAtMillis?.let { Json.num(it) } ?: JsonValue.Null),
            "done" to Json.bool(false),
            "createdAtMillis" to Json.num(0L),
        ),
        version = version,
    )

    private fun listItemRecord(id: String, millis: Long, listName: String, text: String, version: Long = 1L): SyncRecord =
        SyncRecord(
            type = SyncEntityType.LIST,
            id = id,
            updatedAt = at(millis),
            payload = Json.obj(
                "kind" to Json.str("item"),
                "listName" to Json.str(listName),
                "text" to Json.str(text),
                "checked" to Json.bool(false),
                "createdAtMillis" to Json.num(0L),
            ),
            version = version,
        )

    private fun listHeaderRecord(id: String, millis: Long, name: String, version: Long = 1L): SyncRecord = SyncRecord(
        type = SyncEntityType.LIST,
        id = id,
        updatedAt = at(millis),
        payload = Json.obj(
            "kind" to Json.str("list"),
            "name" to Json.str(name),
            "createdAtMillis" to Json.num(0L),
        ),
        version = version,
    )

    private fun journalEntry(utteranceId: String, phrase: String) = JournalEntry(
        timestampMillis = 1_500L,
        utteranceId = utteranceId,
        phrase = phrase,
        parse = "note.create {text=купить хлеб}",
        confidence = 0.9,
        level = 1,
        decision = "выполнено",
        result = "Записал заметку: купить хлеб.",
    )

    // --- пометка локальных изменений ---

    @Test
    fun newNoteGoesToPending() = runBlocking {
        val note = store.addNote(Note(text = "Купить хлеб", createdAtMillis = 1_000L))
        val pending = port.pending(50)
        assertEquals(1, pending.size)
        val record = pending[0]
        assertEquals(SyncEntityType.NOTE, record.type)
        assertEquals("test-dev:note:" + note.id, record.id)
        assertEquals(at(10_000L), record.updatedAt)
        assertFalse(record.deleted)
        assertNull(record.baseVersion)
        assertNull(record.version)
        assertEquals("Купить хлеб", record.payload?.getString("text"))
        assertEquals(1_000L, record.payload?.getLong("createdAtMillis"))
    }

    @Test
    fun updateNoteMarksDirtyAndMovesTime() = runBlocking {
        val note = store.addNote(Note(text = "Старое", createdAtMillis = 1_000L))
        val first = port.pending(50).single()
        ack(first, version = 1L)
        assertTrue(port.pending(50).isEmpty())
        clock.set(20_000L)
        assertTrue(store.updateNote(note.copy(text = "Новое")))
        val second = port.pending(50).single()
        assertEquals("Новое", second.payload?.getString("text"))
        assertEquals(at(20_000L), second.updatedAt)
        assertEquals(1L, second.baseVersion)
    }

    @Test
    fun failedUpdateDoesNotMarkDirty() = runBlocking {
        assertFalse(store.updateNote(Note(id = 99L, text = "нет такой", createdAtMillis = 0L)))
        assertTrue(port.pending(50).isEmpty())
    }

    @Test
    fun removeNoteLeavesTombstone() = runBlocking {
        val note = store.addNote(Note(text = "Удалю", createdAtMillis = 1_000L))
        val first = port.pending(50).single()
        ack(first, version = 1L)
        clock.set(20_000L)
        assertTrue(store.removeNote(note.id))
        assertNull(store.note(note.id))
        val tombstone = port.pending(50).single()
        assertTrue(tombstone.deleted)
        assertNull(tombstone.payload)
        assertEquals(at(20_000L), tombstone.updatedAt)
        assertEquals(1L, tombstone.baseVersion)
        val meta = dao.syncMeta("note", note.id)
        assertNotNull(meta)
        assertTrue(meta!!.deleted)
        assertTrue(meta.dirty)
    }

    @Test
    fun removingMissingNoteDoesNotCreateTombstone() = runBlocking {
        assertFalse(store.removeNote(42L))
        assertTrue(port.pending(50).isEmpty())
    }

    @Test
    fun alarmLifecycleIsMarked() = runBlocking {
        val alarm = store.addAlarm(Alarm(hour = 7, minute = 30, label = "подъём"))
        val first = port.pending(50).single()
        assertEquals(SyncEntityType.ALARM, first.type)
        assertEquals("test-dev:alarm:" + alarm.id, first.id)
        assertEquals(7L, first.payload?.getLong("hour"))
        assertEquals("подъём", first.payload?.getString("label"))
        ack(first)
        clock.set(20_000L)
        assertTrue(store.updateAlarm(alarm.copy(enabled = false)))
        val updated = port.pending(50).single()
        assertEquals(false, updated.payload?.getBool("enabled"))
        assertEquals(at(20_000L), updated.updatedAt)
        ack(updated, version = 2L)
        clock.set(30_000L)
        assertTrue(store.removeAlarm(alarm.id))
        val tombstone = port.pending(50).single()
        assertTrue(tombstone.deleted)
        assertEquals(2L, tombstone.baseVersion)
    }

    @Test
    fun reminderLifecycleIsMarked() = runBlocking {
        val reminder = store.addReminder(Reminder(triggerAtMillis = 50_000L, text = "Позвонить маме", createdAtMillis = 1_000L))
        val first = port.pending(50).single()
        assertEquals(SyncEntityType.REMINDER, first.type)
        assertEquals("Позвонить маме", first.payload?.getString("text"))
        assertEquals(50_000L, first.payload?.getLong("triggerAtMillis"))
        assertEquals(at(50_000L), first.payload?.getString("remind_at"))
        ack(first)
        clock.set(20_000L)
        assertTrue(store.updateReminder(reminder.copy(done = true)))
        assertEquals(true, port.pending(50).single().payload?.getBool("done"))
        ack(port.pending(50).single(), version = 2L)
        clock.set(30_000L)
        assertTrue(store.removeReminder(reminder.id))
        assertTrue(port.pending(50).single().deleted)
    }

    @Test
    fun taskLifecycleIsMarked() = runBlocking {
        val task = store.addTask(TaskItem(text = "Отчёт", dueAtMillis = 86_400_000L, createdAtMillis = 1_000L))
        val first = port.pending(50).single()
        assertEquals(SyncEntityType.TASK, first.type)
        assertEquals("Отчёт", first.payload?.getString("text"))
        assertEquals(86_400_000L, first.payload?.getLong("dueAtMillis"))
        assertNotNull(first.payload?.getString("due"))
        ack(first)
        clock.set(20_000L)
        assertTrue(store.updateTask(task.copy(done = true)))
        val updated = port.pending(50).single()
        assertEquals(true, updated.payload?.getBool("done"))
        assertEquals(at(20_000L), updated.updatedAt)
        ack(updated, version = 2L)
        clock.set(30_000L)
        assertTrue(store.removeTask(task.id))
        assertTrue(port.pending(50).single().deleted)
    }

    @Test
    fun listItemLifecycleIsMarked() = runBlocking {
        val item = store.addListItem(ListItem(listName = "дом", text = "пол", createdAtMillis = 1_000L))
        val first = port.pending(50).single()
        assertEquals(SyncEntityType.LIST, first.type)
        assertEquals("test-dev:list:" + item.id, first.id)
        assertEquals("item", first.payload?.getString("kind"))
        assertEquals("дом", first.payload?.getString("listName"))
        assertEquals("пол", first.payload?.getString("text"))
        ack(first)
        clock.set(20_000L)
        assertTrue(store.updateListItem(item.copy(checked = true)))
        val updated = port.pending(50).single()
        assertEquals(true, updated.payload?.getBool("checked"))
        ack(updated, version = 2L)
        clock.set(30_000L)
        assertTrue(store.removeListItem(item.id))
        assertTrue(port.pending(50).single().deleted)
    }

    @Test
    fun clearListCreatesTombstoneForEveryRemovedItem() = runBlocking {
        val first = store.addListItem(ListItem(listName = "дом", text = "пол"))
        val second = store.addListItem(ListItem(listName = "дом", text = "посуда"))
        val other = store.addListItem(ListItem(listName = "работа", text = "отчёт"))
        val initial = port.pending(50)
        assertEquals(3, initial.size)
        port.acknowledge(initial.map { PushAck(it.type, it.id, PushStatus.APPLIED, 1L, it.updatedAt) })
        clock.set(20_000L)
        assertEquals(2, store.clearList("дом"))
        val tombstones = port.pending(50)
        assertEquals(2, tombstones.size)
        assertTrue(tombstones.all { it.deleted && it.payload == null })
        assertEquals(setOf("test-dev:list:" + first.id, "test-dev:list:" + second.id), tombstones.map { it.id }.toSet())
        assertEquals(1, store.listItems("работа").size)
        assertEquals(other.id, store.listItems("работа").single().id)
    }

    @Test
    fun createListMarksHeaderWithNegativeLocalId() = runBlocking {
        assertTrue(store.createList("покупки"))
        assertFalse(store.createList("покупки"))
        val record = port.pending(50).single()
        assertEquals(SyncEntityType.LIST, record.type)
        assertEquals("test-dev:list:-1", record.id)
        assertEquals("list", record.payload?.getString("kind"))
        assertEquals("покупки", record.payload?.getString("name"))
        val meta = dao.syncMeta("list", -1L)
        assertNotNull(meta)
        assertTrue(meta!!.dirty)
        assertFalse(meta.deleted)
    }

    @Test
    fun journalRecordIsPending() = runBlocking {
        val stored = journal.record(journalEntry("u1", "запиши заметку"))
        val record = port.pending(50).single()
        assertEquals(SyncEntityType.JOURNAL, record.type)
        assertEquals("test-dev:journal:" + stored.id, record.id)
        assertEquals("u1", record.payload?.getString("utteranceId"))
        assertEquals("note.create", record.payload?.getString("toolId"))
        assertEquals(true, record.payload?.getBool("ok"))
        assertEquals(0.9, record.payload?.get("confidence")?.asNum())
        assertEquals(1L, record.payload?.getLong("level"))
        // Блок 21 (H1): текста фразы, разбора и результата в отправляемой записи нет.
        assertNull(record.payload?.get("phrase"))
        assertNull(record.payload?.get("parse"))
        assertNull(record.payload?.get("result"))
    }

    @Test
    fun journalPushedWithTextIsResentWithoutText() = runBlocking {
        val stored = journal.record(journalEntry("u1", "запиши заметку купить хлеб"))
        val first = port.pending(50).single()
        ack(first, version = 1L)
        assertTrue(port.pending(50).isEmpty())

        // Прежняя версия отправляла текст: метка помнит хэш полезной нагрузки с текстом.
        val meta = dao.syncMeta("journal", stored.id)!!
        val withText = Json.obj(
            "timestampMillis" to Json.num(1_500L),
            "utteranceId" to Json.str("u1"),
            "phrase" to Json.str("запиши заметку купить хлеб"),
            "parse" to Json.str("note.create {text=купить хлеб}"),
            "confidence" to Json.num(0.9),
            "level" to Json.num(1),
            "decision" to Json.str("выполнено"),
            "result" to Json.str("Записал заметку: купить хлеб."),
        )
        dao.upsertSyncMeta(meta.copy(lastPushedHash = syncPayloadHash(withText)))

        val resent = port.pending(50).single()

        assertEquals("test-dev:journal:" + stored.id, resent.id)
        assertEquals(1L, resent.baseVersion)
        assertNull(resent.payload?.get("phrase"))
        assertEquals("note.create", resent.payload?.getString("toolId"))
        // Локальный текст на месте: переотправка его не трогает.
        assertEquals("запиши заметку купить хлеб", dao.journalEntry(stored.id)!!.phrase)
    }

    @Test
    fun incomingJournalRecordKeepsLocalText() = runBlocking {
        val stored = journal.record(journalEntry("u1", "запиши заметку купить хлеб"))
        val record = port.pending(50).single()
        ack(record, version = 1L)

        val incoming = journalRecord(record.id, 20_000L, "u1", version = 2L)

        assertEquals(ApplyOutcome(applied = 1), port.apply(listOf(incoming)))
        val row = dao.journalEntry(stored.id)!!
        assertEquals("запиши заметку купить хлеб", row.phrase)
        assertEquals("Записал заметку: купить хлеб.", row.result)
        assertEquals("note.create {text=купить хлеб}", row.parse)
        assertEquals(2L, dao.syncMeta("journal", stored.id)!!.version)
    }

    @Test
    fun journalForgetLastLeavesTombstones() = runBlocking {
        val first = journal.record(journalEntry("u1", "первая"))
        val second = journal.record(journalEntry("u2", "вторая"))
        val initial = port.pending(50)
        assertEquals(2, initial.size)
        port.acknowledge(initial.map { PushAck(it.type, it.id, PushStatus.APPLIED, 1L, it.updatedAt) })
        clock.set(20_000L)
        val removed = journal.forgetLast(null)
        assertEquals(1, removed.size)
        assertEquals(second.id, removed[0].id)
        val pending = port.pending(50).single()
        assertEquals("test-dev:journal:" + second.id, pending.id)
        assertTrue(pending.deleted)
        assertNull(pending.payload)
        assertEquals(1, journal.size())
        assertEquals(first.id, journal.recent(10).single().id)
    }

    @Test
    fun timersAreNotSynchronized() = runBlocking {
        store.addTimer(TimerItem(durationMillis = 60_000L, startedAtMillis = 1_000L, endsAtMillis = 61_000L))
        assertTrue(port.pending(50).isEmpty())
        assertEquals(0, dao.syncMetaByType("timer").size)
    }

    @Test
    fun pendingRespectsLimitAndOrdersByTime() = runBlocking {
        clock.set(30_000L)
        store.addNote(Note(text = "третья", createdAtMillis = 3L))
        clock.set(10_000L)
        store.addNote(Note(text = "первая", createdAtMillis = 1L))
        clock.set(20_000L)
        store.addNote(Note(text = "вторая", createdAtMillis = 2L))
        val two = port.pending(2)
        assertEquals(listOf("первая", "вторая"), two.map { it.payload?.getString("text") })
        val all = port.pending(10)
        assertEquals(listOf("первая", "вторая", "третья"), all.map { it.payload?.getString("text") })
        assertTrue(port.pending(0).isEmpty())
    }

    // --- acknowledge ---

    @Test
    fun acknowledgeAppliedClearsDirtyAndStoresVersion() = runBlocking {
        val note = store.addNote(Note(text = "Заметка", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        ack(record, version = 3L, updatedAt = at(20_000L))
        assertTrue(port.pending(50).isEmpty())
        val meta = dao.syncMeta("note", note.id)!!
        assertFalse(meta.dirty)
        assertEquals(3L, meta.version)
        assertEquals(3L, meta.baseVersion)
        assertEquals(20_000L, meta.localUpdatedAtMillis)
        assertTrue(meta.lastPushedHash.isNotEmpty())
        assertFalse(meta.deleted)
    }

    @Test
    fun acknowledgeUnknownRemoteIdIsIgnored() = runBlocking {
        port.acknowledge(listOf(PushAck(SyncEntityType.NOTE, "чужой:id", PushStatus.APPLIED, 1L, at(10_000L))))
        assertTrue(dao.syncMetaByType("note").isEmpty())
        assertTrue(port.pending(50).isEmpty())
    }

    @Test
    fun acknowledgeStaleAdoptsServerVersionAndTime() = runBlocking {
        val note = store.addNote(Note(text = "Моё", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        ack(record, version = 4L, status = PushStatus.STALE, updatedAt = at(30_000L))
        val meta = dao.syncMeta("note", note.id)!!
        assertFalse(meta.dirty)
        assertFalse(meta.deleted)
        assertEquals(4L, meta.version)
        assertEquals(4L, meta.baseVersion)
        assertEquals(30_000L, meta.localUpdatedAtMillis)
        assertTrue(meta.lastPushedHash.isNotEmpty())
        assertTrue(port.pending(50).isEmpty())
    }

    @Test
    fun acknowledgeTombstoneKeepsDeletedFlag() = runBlocking {
        val note = store.addNote(Note(text = "Удалю", createdAtMillis = 1_000L))
        port.pending(50).single()
        clock.set(20_000L)
        store.removeNote(note.id)
        val tombstone = port.pending(50).single()
        ack(tombstone, version = 2L)
        val meta = dao.syncMeta("note", note.id)!!
        assertTrue(meta.deleted)
        assertFalse(meta.dirty)
        assertEquals(2L, meta.version)
        assertEquals("", meta.lastPushedHash)
        assertTrue(port.pending(50).isEmpty())
    }

    @Test
    fun editAfterAckSendsBaseVersion() = runBlocking {
        val note = store.addNote(Note(text = "Первое", createdAtMillis = 1_000L))
        val first = port.pending(50).single()
        ack(first, version = 1L)
        clock.set(20_000L)
        store.updateNote(note.copy(text = "Правка"))
        val second = port.pending(50).single()
        assertEquals(1L, second.baseVersion)
        assertEquals(at(20_000L), second.updatedAt)
    }

    // --- apply: входящие записи ---

    @Test
    fun applyNewNoteFromOtherDevice() = runBlocking {
        val outcome = port.apply(listOf(noteRecord("other:note:7", 20_000L, "с телефона")))
        assertEquals(ApplyOutcome(applied = 1), outcome)
        val row = dao.notes().single()
        assertEquals("с телефона", row.text)
        assertEquals(1_000L, row.createdAtMillis)
        val meta = dao.syncMeta("note", row.id)!!
        assertEquals("other:note:7", meta.remoteId)
        assertFalse(meta.dirty)
        assertFalse(meta.deleted)
        assertEquals(1L, meta.version)
        assertEquals(1L, meta.baseVersion)
        assertEquals(20_000L, meta.localUpdatedAtMillis)
        assertTrue(port.pending(50).isEmpty())
    }

    @Test
    fun applyNewJournalFromOtherDeviceAndEchoIsUnchanged() = runBlocking {
        val record = journalRecord("other:journal:1", 20_000L, "u7")
        assertEquals(ApplyOutcome(applied = 1), port.apply(listOf(record)))
        val row = dao.recentJournal(10).single()
        assertEquals("u7", row.utteranceId)
        // Блок 21 (H1): текст в синхронизации не участвует — в чужой записи его нет.
        assertEquals("", row.phrase)
        assertEquals("", row.result)
        assertEquals("note.create", row.parse)
        assertEquals(0.75, row.confidence, 0.0001)
        assertEquals(2, row.level)
        assertEquals("выполнено", row.decision)
        assertEquals(ApplyOutcome(unchanged = 1), port.apply(listOf(record.copy(version = 2L))))
        assertEquals(1, dao.journalSize())
        assertEquals(2L, dao.syncMeta("journal", row.id)!!.version)
    }

    @Test
    fun applyNewAlarmReminderTaskFromOtherDevice() = runBlocking {
        val outcome = port.apply(
            listOf(
                alarmRecord("other:alarm:1", 20_000L, 6, 45, "зарядка"),
                reminderRecord("other:reminder:1", 20_000L, "выпить воды"),
                taskRecord("other:task:1", 20_000L, "позвонить в банк", 86_400_000L),
            ),
        )
        assertEquals(ApplyOutcome(applied = 3), outcome)
        val alarm = dao.alarms().single()
        assertEquals(6, alarm.hour)
        assertEquals(45, alarm.minute)
        assertEquals("зарядка", alarm.label)
        assertEquals("выпить воды", dao.reminders().single().text)
        val task = dao.tasks().single()
        assertEquals("позвонить в банк", task.text)
        assertEquals(86_400_000L, task.dueAtMillis)
    }

    @Test
    fun applyNewListHeaderAndItemFromOtherDevice() = runBlocking {
        val outcome = port.apply(
            listOf(
                listHeaderRecord("other:list:-1", 20_000L, "дача"),
                listItemRecord("other:list:1", 20_000L, "дача", "купить семена"),
            ),
        )
        assertEquals(ApplyOutcome(applied = 2), outcome)
        val header = dao.lists().single()
        assertEquals("дача", header.name)
        val headerMeta = dao.syncMeta("list", SyncLocalIds.listHeader(header.id))!!
        assertEquals("other:list:-1", headerMeta.remoteId)
        val item = dao.allListItems().single()
        assertEquals("дача", item.listName)
        assertEquals("купить семена", item.text)
        val itemMeta = dao.syncMeta("list", item.id)!!
        assertEquals("other:list:1", itemMeta.remoteId)
        assertEquals(listOf("дача"), store.listNames())
    }

    @Test
    fun applyNewerServerVersionUpdatesLocalRow() = runBlocking {
        val note = store.addNote(Note(text = "Старое", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        ack(record, version = 1L)
        val outcome = port.apply(listOf(noteRecord(record.id, 20_000L, "Новое с сервера", version = 2L)))
        assertEquals(ApplyOutcome(applied = 1), outcome)
        assertEquals("Новое с сервера", store.note(note.id)!!.text)
        val meta = dao.syncMeta("note", note.id)!!
        assertEquals(2L, meta.version)
        assertEquals(2L, meta.baseVersion)
        assertFalse(meta.dirty)
        assertEquals(20_000L, meta.localUpdatedAtMillis)
    }

    @Test
    fun applyOutdatedServerVersionIsSkipped() = runBlocking {
        val note = store.addNote(Note(text = "Моё", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        ack(record, version = 1L, updatedAt = at(20_000L))
        val outcome = port.apply(listOf(noteRecord(record.id, 10_000L, "Старое с сервера", version = 1L)))
        assertEquals(ApplyOutcome(skipped = 1), outcome)
        assertEquals("Моё", store.note(note.id)!!.text)
        assertEquals(1L, dao.syncMeta("note", note.id)!!.version)
        assertEquals(20_000L, dao.syncMeta("note", note.id)!!.localUpdatedAtMillis)
    }

    @Test
    fun applyEqualTimeWinsDirtyLocalAsConflict() = runBlocking {
        val note = store.addNote(Note(text = "Моё", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        val outcome = port.apply(listOf(noteRecord(record.id, 10_000L, "Серверное", version = 2L)))
        assertEquals(ApplyOutcome(conflicts = 1), outcome)
        assertEquals("Моё", store.note(note.id)!!.text)
        val meta = dao.syncMeta("note", note.id)!!
        assertTrue(meta.dirty)
        assertEquals(0L, meta.version)
        assertEquals(at(10_000L), port.pending(50).single().updatedAt)
    }

    @Test
    fun applyEqualTimeCleanSameContentIsUnchanged() = runBlocking {
        val note = store.addNote(Note(text = "Моё", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        ack(record, version = 1L)
        val outcome = port.apply(listOf(noteRecord(record.id, 10_000L, "Моё", version = 2L)))
        assertEquals(ApplyOutcome(unchanged = 1), outcome)
        assertEquals("Моё", store.note(note.id)!!.text)
        assertEquals(2L, dao.syncMeta("note", note.id)!!.version)
        assertTrue(port.pending(50).isEmpty())
    }

    @Test
    fun applyEqualTimeCleanDifferentContentAdoptsServer() = runBlocking {
        val note = store.addNote(Note(text = "Моё", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        ack(record, version = 1L)
        val outcome = port.apply(listOf(noteRecord(record.id, 10_000L, "Серверное", version = 2L)))
        assertEquals(ApplyOutcome(applied = 1), outcome)
        assertEquals("Серверное", store.note(note.id)!!.text)
        assertEquals(2L, dao.syncMeta("note", note.id)!!.version)
    }

    @Test
    fun staleAckThenPullConvergesToServerContent() = runBlocking {
        val note = store.addNote(Note(text = "Моё", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        // Сервер не принял нашу правку: у него новее версия на 20_000.
        ack(record, version = 2L, status = PushStatus.STALE, updatedAt = at(20_000L))
        val outcome = port.apply(listOf(noteRecord(record.id, 20_000L, "Серверное", version = 2L)))
        assertEquals(ApplyOutcome(applied = 1), outcome)
        assertEquals("Серверное", store.note(note.id)!!.text)
        assertFalse(dao.syncMeta("note", note.id)!!.dirty)
    }

    @Test
    fun applyNewerTombstoneDeletesRowAndKeepsMeta() = runBlocking {
        val note = store.addNote(Note(text = "Удалят", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        ack(record, version = 1L)
        val outcome = port.apply(listOf(noteRecord(record.id, 20_000L, text = null, version = 2L, deleted = true)))
        assertEquals(ApplyOutcome(applied = 1), outcome)
        assertNull(store.note(note.id))
        val meta = dao.syncMeta("note", note.id)!!
        assertTrue(meta.deleted)
        assertFalse(meta.dirty)
        assertEquals(2L, meta.version)
        assertEquals(20_000L, meta.localUpdatedAtMillis)
        assertTrue(port.pending(50).isEmpty())
    }

    @Test
    fun applyDuplicateTombstoneIsUnchanged() = runBlocking {
        val note = store.addNote(Note(text = "Удалят", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        ack(record, version = 1L)
        val tombstone = noteRecord(record.id, 20_000L, text = null, version = 2L, deleted = true)
        port.apply(listOf(tombstone))
        assertEquals(ApplyOutcome(unchanged = 1), port.apply(listOf(tombstone.copy(version = 3L))))
        assertEquals(3L, dao.syncMeta("note", note.id)!!.version)
    }

    @Test
    fun applyOlderTombstoneIsIgnoredWhenLocalDirtyAndNewer() = runBlocking {
        val note = store.addNote(Note(text = "Моё", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        clock.set(30_000L)
        store.updateNote(note.copy(text = "Правка"))
        val outcome = port.apply(listOf(noteRecord(record.id, 20_000L, text = null, version = 2L, deleted = true)))
        assertEquals(ApplyOutcome(skipped = 1), outcome)
        assertEquals("Правка", store.note(note.id)!!.text)
        assertFalse(dao.syncMeta("note", note.id)!!.deleted)
        assertTrue(dao.syncMeta("note", note.id)!!.dirty)
    }

    @Test
    fun applyTombstoneForUnknownRemoteRecordChangesNothing() = runBlocking {
        val outcome = port.apply(listOf(noteRecord("other:note:99", 20_000L, text = null, version = 2L, deleted = true)))
        assertEquals(ApplyOutcome(skipped = 1), outcome)
        assertTrue(dao.notes().isEmpty())
        assertTrue(dao.syncMetaByType("note").isEmpty())
    }

    @Test
    fun applyMalformedNewRecordIsSkipped() = runBlocking {
        val broken = SyncRecord(
            type = SyncEntityType.NOTE,
            id = "other:note:5",
            updatedAt = at(20_000L),
            payload = Json.obj("createdAtMillis" to Json.num(1_000L)),
            version = 1L,
        )
        val outcome = port.apply(listOf(broken))
        assertEquals(ApplyOutcome(skipped = 1), outcome)
        assertTrue(dao.notes().isEmpty())
        assertTrue(dao.syncMetaByType("note").isEmpty())
    }

    @Test
    fun applyMalformedUpdateKeepsLocalRowAndMeta() = runBlocking {
        val note = store.addNote(Note(text = "Моё", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        ack(record, version = 1L)
        val broken = SyncRecord(
            type = SyncEntityType.NOTE,
            id = record.id,
            updatedAt = at(20_000L),
            payload = Json.obj("createdAtMillis" to Json.num(1_000L)),
            version = 2L,
        )
        assertEquals(ApplyOutcome(skipped = 1), port.apply(listOf(broken)))
        assertEquals("Моё", store.note(note.id)!!.text)
        val meta = dao.syncMeta("note", note.id)!!
        assertEquals(1L, meta.version)
        assertEquals(10_000L, meta.localUpdatedAtMillis)
    }

    @Test
    fun applyTombstoneDeletesListItem() = runBlocking {
        val item = store.addListItem(ListItem(listName = "дом", text = "пол"))
        val record = port.pending(50).single()
        ack(record, version = 1L)
        val outcome = port.apply(
            listOf(
                SyncRecord(
                    type = SyncEntityType.LIST,
                    id = record.id,
                    updatedAt = at(20_000L),
                    deleted = true,
                    payload = null,
                    version = 2L,
                ),
            ),
        )
        assertEquals(ApplyOutcome(applied = 1), outcome)
        assertNull(store.listItem(item.id))
        assertTrue(dao.syncMeta("list", item.id)!!.deleted)
    }

    @Test
    fun applyTombstoneDeletesListHeader() = runBlocking {
        assertTrue(store.createList("покупки"))
        val record = port.pending(50).single()
        ack(record, version = 1L)
        val outcome = port.apply(
            listOf(
                SyncRecord(
                    type = SyncEntityType.LIST,
                    id = record.id,
                    updatedAt = at(20_000L),
                    deleted = true,
                    payload = null,
                    version = 2L,
                ),
            ),
        )
        assertEquals(ApplyOutcome(applied = 1), outcome)
        assertTrue(dao.lists().isEmpty())
        assertTrue(dao.syncMeta("list", -1L)!!.deleted)
    }

    @Test
    fun deleteThenNewerServerRecordResurrectsRow() = runBlocking {
        val note = store.addNote(Note(text = "Было", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        ack(record, version = 1L)
        clock.set(20_000L)
        store.removeNote(note.id)
        val tombstone = port.pending(50).single()
        ack(tombstone, version = 2L)
        val outcome = port.apply(listOf(noteRecord(record.id, 30_000L, "Воскресло", version = 3L)))
        assertEquals(ApplyOutcome(applied = 1), outcome)
        val restored = store.note(note.id)!!
        assertEquals("Воскресло", restored.text)
        val meta = dao.syncMeta("note", note.id)!!
        assertFalse(meta.deleted)
        assertEquals(3L, meta.version)
    }

    @Test
    fun pushAckThenEchoDoesNotDuplicate() = runBlocking {
        val note = store.addNote(Note(text = "Заметка", createdAtMillis = 1_000L))
        val record = port.pending(50).single()
        ack(record, version = 1L)
        val echo = SyncRecord(
            type = record.type,
            id = record.id,
            updatedAt = record.updatedAt,
            deleted = false,
            payload = record.payload,
            version = 1L,
        )
        assertEquals(ApplyOutcome(unchanged = 1), port.apply(listOf(echo)))
        assertEquals(1, store.notes().size)
        assertEquals(note.id, store.notes().single().id)
        assertTrue(port.pending(50).isEmpty())
        assertEquals(1L, dao.syncMeta("note", note.id)!!.version)
    }

    // --- дозаведение меток и статистика ---

    @Test
    fun legacyRowWithoutMetaIsBackfilledOnce() = runBlocking {
        val id = dao.insertNote(NoteEntity(text = "До синхронизации", createdAtMillis = 5L))
        val pending = port.pending(50)
        assertEquals(1, pending.size)
        val record = pending[0]
        assertEquals("test-dev:note:" + id, record.id)
        assertEquals("До синхронизации", record.payload?.getString("text"))
        assertNull(record.baseVersion)
        // Повторный pending не плодит дубли меток.
        assertEquals(1, port.pending(50).size)
        assertEquals(1, dao.syncMetaByType("note").size)
        ack(record, version = 1L)
        assertTrue(port.pending(50).isEmpty())
    }

    @Test
    fun backfillCoversEverySyncedType() = runBlocking {
        dao.insertReminder(ReminderEntity(id = 0L, triggerAtMillis = 1L, text = "r", done = false, createdAtMillis = 0L))
        dao.insertAlarm(AlarmEntity(id = 0L, hour = 1, minute = 2, enabled = true, daysMask = 0, label = "", dateEpochDay = null, skipEpochDay = null, createdAtMillis = 0L, oneShot = false))
        dao.insertTask(TaskEntity(id = 0L, text = "t", dueAtMillis = null, done = false, createdAtMillis = 0L))
        dao.insertListItem(ListItemEntity(id = 0L, listName = "дом", text = "i", checked = false, createdAtMillis = 0L))
        dao.insertList(ListEntity(id = 0L, name = "работа", createdAtMillis = 0L))
        dao.insertJournal(JournalEntity(id = 0L, timestampMillis = 1L, utteranceId = "u", phrase = "p", parse = "{}", confidence = 0.5, level = 1, decision = "allowed", result = "ok"))
        val pending = port.pending(100)
        assertEquals(6, pending.size)
        assertEquals(
            setOf(
                SyncEntityType.REMINDER,
                SyncEntityType.ALARM,
                SyncEntityType.TASK,
                SyncEntityType.LIST,
                SyncEntityType.JOURNAL,
            ),
            pending.map { it.type }.toSet(),
        )
        assertEquals(2, pending.count { it.type == SyncEntityType.LIST })
        assertTrue(pending.any { it.type == SyncEntityType.LIST && it.id == "test-dev:list:-1" })
        assertTrue(pending.any { it.type == SyncEntityType.LIST && it.id == "test-dev:list:1" })
        assertEquals(6, port.pending(100).size)
    }

    @Test
    fun countsByType() = runBlocking {
        store.addNote(Note(text = "a", createdAtMillis = 1L))
        store.addNote(Note(text = "b", createdAtMillis = 2L))
        store.addReminder(Reminder(triggerAtMillis = 10L, text = "r", createdAtMillis = 1L))
        store.addAlarm(Alarm(hour = 7, minute = 0))
        store.addTask(TaskItem(text = "t", createdAtMillis = 1L))
        store.addListItem(ListItem(listName = "дом", text = "пункт"))
        store.createList("пустой")
        journal.record(journalEntry("u1", "фраза"))
        val counts = port.counts()
        assertEquals(2, counts[SyncEntityType.NOTE])
        assertEquals(1, counts[SyncEntityType.JOURNAL])
        assertEquals(1, counts[SyncEntityType.REMINDER])
        assertEquals(1, counts[SyncEntityType.ALARM])
        assertEquals(1, counts[SyncEntityType.TASK])
        // list: один пункт и один заголовок списка.
        assertEquals(2, counts[SyncEntityType.LIST])
        assertEquals(6, counts.size)
    }

    // --- будильники: признак разового (блок 21, M7) ---

    @Test
    fun alarmPayloadCarriesOneShotFlag() = runBlocking {
        val alarm = store.addAlarm(
            Alarm(
                hour = 7,
                minute = 0,
                oneShot = true,
                createdAtMillis = AlarmLegacyMigration.CUTOFF_MILLIS,
            ),
        )
        val record = port.pending(50).single()
        assertEquals(true, record.payload?.getBool("oneShot"))
        assertEquals(0L, record.payload?.getLong("daysMask"))
        assertEquals(alarm.id, dao.alarms().single().id)
    }

    /** Нагрузка прежней версии без признака, будильник создан до 1.1.2 — ежедневный. */
    @Test
    fun oldAlarmPayloadWithoutFlagBecomesDaily() = runBlocking {
        val outcome = port.apply(listOf(alarmRecord("other:alarm:7", 20_000L, 7, 0, "старый")))
        assertEquals(ApplyOutcome(applied = 1), outcome)
        val alarm = dao.alarms().single()
        assertEquals(AlarmLegacyMigration.EVERY_DAY_MASK, alarm.daysMask)
        assertFalse(alarm.oneShot)
    }

    /** Нагрузка без признака от клиента 1.1.2 (будильник создан после 1.1.2) — разовая. */
    @Test
    fun alarmPayloadWithoutFlagFromNewerClientStaysOneShot() = runBlocking {
        val record = SyncRecord(
            type = SyncEntityType.ALARM,
            id = "other:alarm:8",
            updatedAt = at(20_000L),
            payload = Json.obj(
                "hour" to Json.num(7),
                "minute" to Json.num(0),
                "enabled" to Json.bool(true),
                "daysMask" to Json.num(0),
                "label" to Json.str("новый"),
                "dateEpochDay" to JsonValue.Null,
                "skipEpochDay" to JsonValue.Null,
                "createdAtMillis" to Json.num(AlarmLegacyMigration.CUTOFF_MILLIS + 1_000L),
            ),
            version = 1L,
        )
        assertEquals(ApplyOutcome(applied = 1), port.apply(listOf(record)))
        val alarm = dao.alarms().single()
        assertEquals(0, alarm.daysMask)
        assertTrue(alarm.oneShot)
    }
}
