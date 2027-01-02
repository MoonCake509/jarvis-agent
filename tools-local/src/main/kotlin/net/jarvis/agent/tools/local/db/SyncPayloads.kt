package net.jarvis.agent.tools.local.db

import net.jarvis.agent.core.JournalMeta
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.sync.SyncTime
import net.jarvis.agent.tools.local.AlarmLegacyMigration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Полезная нагрузка (payload) записей синхронизации: JSON-объект на каждый тип.
 * Канонические поля — те, из которых строка восстанавливается на другом
 * устройстве. Подсказки для серверных сводок (web/digest читают title/text/
 * label и даты due/date/remind_at) добавляются только на отправку и при разборе
 * игнорируются. Разбор строкой без обязательного поля возвращает null:
 * битую входящую запись честно пропускаем, а не пишем мусор.
 */
internal object SyncPayloads {

    // --- note ---

    fun note(entity: NoteEntity): JsonValue = Json.obj(
        "text" to Json.str(entity.text),
        "createdAtMillis" to Json.num(entity.createdAtMillis),
    )

    fun noteFrom(payload: JsonValue, id: Long): NoteEntity? {
        val text = payload.getString("text") ?: return null
        return NoteEntity(id = id, text = text, createdAtMillis = payload.getLong("createdAtMillis") ?: 0L)
    }

    // --- reminder ---

    fun reminder(entity: ReminderEntity): JsonValue = Json.obj(
        "triggerAtMillis" to Json.num(entity.triggerAtMillis),
        "text" to Json.str(entity.text),
        "done" to Json.bool(entity.done),
        "createdAtMillis" to Json.num(entity.createdAtMillis),
        "remind_at" to Json.str(SyncTime.format(entity.triggerAtMillis)),
    )

    fun reminderFrom(payload: JsonValue, id: Long): ReminderEntity? {
        val triggerAtMillis = payload.getLong("triggerAtMillis") ?: return null
        val text = payload.getString("text") ?: return null
        return ReminderEntity(
            id = id,
            triggerAtMillis = triggerAtMillis,
            text = text,
            done = payload.getBool("done") ?: false,
            createdAtMillis = payload.getLong("createdAtMillis") ?: 0L,
        )
    }

    // --- alarm ---

    fun alarm(entity: AlarmEntity): JsonValue {
        val entries = LinkedHashMap<String, JsonValue>()
        entries["hour"] = Json.num(entity.hour)
        entries["minute"] = Json.num(entity.minute)
        entries["enabled"] = Json.bool(entity.enabled)
        entries["daysMask"] = Json.num(entity.daysMask)
        entries["label"] = Json.str(entity.label)
        entries["dateEpochDay"] = entity.dateEpochDay?.let { Json.num(it) } ?: JsonValue.Null
        entries["skipEpochDay"] = entity.skipEpochDay?.let { Json.num(it) } ?: JsonValue.Null
        entries["createdAtMillis"] = Json.num(entity.createdAtMillis)
        entries["oneShot"] = Json.bool(entity.oneShot)
        // Подсказка сводкам: разовый будильник на дату.
        entity.dateEpochDay?.let { entries["date"] = Json.str(LocalDate.ofEpochDay(it).toString()) }
        return JsonValue.Obj(entries)
    }

    fun alarmFrom(payload: JsonValue, id: Long): AlarmEntity? {
        val hour = payload.getLong("hour")?.toInt() ?: return null
        val minute = payload.getLong("minute")?.toInt() ?: return null
        val daysMask = payload.getLong("daysMask")?.toInt() ?: 0
        val dateEpochDay = payload.getLong("dateEpochDay")
        val createdAtMillis = payload.getLong("createdAtMillis") ?: 0L
        val explicit = payload.getBool("oneShot")
        // Блок 21 (M7): нагрузка прежней версии признака не несёт — решаем по дате
        // создания, как при миграции базы.
        val legacyDaily = explicit == null &&
            AlarmLegacyMigration.isLegacyDaily(daysMask, dateEpochDay, createdAtMillis)
        return AlarmEntity(
            id = id,
            hour = hour,
            minute = minute,
            enabled = payload.getBool("enabled") ?: true,
            daysMask = if (legacyDaily) AlarmLegacyMigration.EVERY_DAY_MASK else daysMask,
            label = payload.getString("label") ?: "",
            dateEpochDay = dateEpochDay,
            skipEpochDay = payload.getLong("skipEpochDay"),
            createdAtMillis = createdAtMillis,
            oneShot = explicit ?: (daysMask == 0 && dateEpochDay == null && !legacyDaily),
        )
    }

    // --- task ---

    fun task(entity: TaskEntity): JsonValue {
        val entries = LinkedHashMap<String, JsonValue>()
        entries["text"] = Json.str(entity.text)
        entries["dueAtMillis"] = entity.dueAtMillis?.let { Json.num(it) } ?: JsonValue.Null
        entries["done"] = Json.bool(entity.done)
        entries["createdAtMillis"] = Json.num(entity.createdAtMillis)
        // Подсказка сводкам: срок задачи датой.
        entity.dueAtMillis?.let { entries["due"] = Json.str(localDateOf(it)) }
        return JsonValue.Obj(entries)
    }

    fun taskFrom(payload: JsonValue, id: Long): TaskEntity? {
        val text = payload.getString("text") ?: return null
        return TaskEntity(
            id = id,
            text = text,
            dueAtMillis = payload.getLong("dueAtMillis"),
            done = payload.getBool("done") ?: false,
            createdAtMillis = payload.getLong("createdAtMillis") ?: 0L,
        )
    }

    // --- list: пункт и заголовок списка в одном типе ---

    fun listItem(entity: ListItemEntity): JsonValue = Json.obj(
        "kind" to Json.str("item"),
        "listName" to Json.str(entity.listName),
        "text" to Json.str(entity.text),
        "checked" to Json.bool(entity.checked),
        "createdAtMillis" to Json.num(entity.createdAtMillis),
    )

    fun listItemFrom(payload: JsonValue, id: Long): ListItemEntity? {
        val listName = payload.getString("listName") ?: return null
        val text = payload.getString("text") ?: return null
        return ListItemEntity(
            id = id,
            listName = listName,
            text = text,
            checked = payload.getBool("checked") ?: false,
            createdAtMillis = payload.getLong("createdAtMillis") ?: 0L,
        )
    }

    fun listHeader(entity: ListEntity): JsonValue = Json.obj(
        "kind" to Json.str("list"),
        "name" to Json.str(entity.name),
        "createdAtMillis" to Json.num(entity.createdAtMillis),
    )

    fun listHeaderFrom(payload: JsonValue, id: Long): ListEntity? {
        val name = payload.getString("name") ?: return null
        return ListEntity(id = id, name = name, createdAtMillis = payload.getLong("createdAtMillis") ?: 0L)
    }

    // --- journal ---

    /**
     * Журнал уходит на сервер только метаданными (блок 21, H1): время, идентификатор
     * фразы, инструмент, уровень, решение, уверенность и факт выполнения. Текст фразы,
     * разбор с аргументами и текст результата остаются на устройстве.
     */
    fun journal(entity: JournalEntity): JsonValue = Json.obj(
        "timestampMillis" to Json.num(entity.timestampMillis),
        "utteranceId" to Json.str(entity.utteranceId),
        "toolId" to Json.str(JournalMeta.toolIdOf(entity.parse)),
        "ok" to Json.bool(JournalMeta.okOf(entity.decision)),
        "confidence" to Json.num(entity.confidence),
        "level" to Json.num(entity.level),
        "decision" to Json.str(entity.decision),
    )

    fun journalFrom(payload: JsonValue, id: Long): JournalEntity? {
        val timestampMillis = payload.getLong("timestampMillis") ?: return null
        val utteranceId = payload.getString("utteranceId") ?: return null
        return JournalEntity(
            id = id,
            timestampMillis = timestampMillis,
            utteranceId = utteranceId,
            // Текст в синхронизации не участвует: локальные значения сохраняет порт.
            phrase = "",
            parse = payload.getString("toolId") ?: "",
            confidence = payload.asNum("confidence"),
            level = payload.getLong("level")?.toInt() ?: 0,
            decision = payload.getString("decision") ?: "",
            result = "",
        )
    }

    private fun JsonValue.asNum(key: String): Double = get(key)?.asNum() ?: 0.0

    private fun localDateOf(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().toString()
}
