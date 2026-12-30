package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.system.CalendarEvent
import net.jarvis.agent.tools.system.CalendarProvider
import net.jarvis.agent.tools.system.CalendarResult
import java.util.TimeZone

/**
 * Календарь через CalendarContract: чтение — READ_CALENDAR, запись — WRITE_CALENDAR.
 * Встреча ищется по вхождению названия без учёта регистра, в окне от вчера
 * до трёх месяцев вперёд. Несколько совпадений — уточнение, а не выбор наугад.
 */
class AndroidCalendarProvider(context: Context) : CalendarProvider {

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    override suspend fun events(fromMillis: Long, toMillis: Long): CalendarResult = withContext(Dispatchers.IO) {
        if (!granted(Manifest.permission.READ_CALENDAR)) return@withContext CalendarResult.NoPermission
        try {
            CalendarResult.Events(read(fromMillis, toMillis))
        } catch (e: SecurityException) {
            CalendarResult.NoPermission
        } catch (e: Exception) {
            CalendarResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun create(title: String, startMillis: Long, endMillis: Long): CalendarResult =
        withContext(Dispatchers.IO) {
            if (!canWrite()) return@withContext CalendarResult.NoPermission
            try {
                val calendarId = writableCalendar()
                    ?: return@withContext CalendarResult.Failed("нет календаря для записи")
                val values = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, calendarId)
                    put(CalendarContract.Events.TITLE, title)
                    put(CalendarContract.Events.DTSTART, startMillis)
                    put(CalendarContract.Events.DTEND, endMillis)
                    put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                }
                val uri = resolver.insert(CalendarContract.Events.CONTENT_URI, values)
                    ?: return@withContext CalendarResult.Failed("календарь не принял встречу")
                CalendarResult.Created(CalendarEvent(ContentUris.parseId(uri), title, startMillis, endMillis))
            } catch (e: SecurityException) {
                CalendarResult.NoPermission
            } catch (e: Exception) {
                CalendarResult.Failed(e.message ?: e.javaClass.simpleName)
            }
        }

    override suspend fun move(selector: String, startMillis: Long, endMillis: Long): CalendarResult =
        withContext(Dispatchers.IO) {
            if (!canWrite()) return@withContext CalendarResult.NoPermission
            val matches = find(selector)
            when {
                matches.isEmpty() -> CalendarResult.NotFound
                matches.size > 1 -> CalendarResult.Ambiguous(matches.map { it.title }.distinct())
                else -> try {
                    val event = matches[0]
                    val values = ContentValues().apply {
                        put(CalendarContract.Events.DTSTART, startMillis)
                        put(CalendarContract.Events.DTEND, endMillis)
                    }
                    resolver.update(
                        ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id),
                        values,
                        null,
                        null,
                    )
                    CalendarResult.Updated(CalendarEvent(event.id, event.title, startMillis, endMillis))
                } catch (e: SecurityException) {
                    CalendarResult.NoPermission
                } catch (e: Exception) {
                    CalendarResult.Failed(e.message ?: e.javaClass.simpleName)
                }
            }
        }

    override suspend fun cancel(selector: String): CalendarResult = withContext(Dispatchers.IO) {
        if (!canWrite()) return@withContext CalendarResult.NoPermission
        val matches = find(selector)
        when {
            matches.isEmpty() -> CalendarResult.NotFound
            matches.size > 1 -> CalendarResult.Ambiguous(matches.map { it.title }.distinct())
            else -> try {
                val event = matches[0]
                resolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id), null, null)
                CalendarResult.Deleted(event.title, event.startMillis)
            } catch (e: SecurityException) {
                CalendarResult.NoPermission
            } catch (e: Exception) {
                CalendarResult.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun find(selector: String): List<CalendarEvent> {
        val key = selector.trim().lowercase()
        if (key.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        return read(now - DAY, now + WINDOW_DAYS * DAY).filter { it.title.lowercase().contains(key) }
    }

    private fun read(fromMillis: Long, toMillis: Long): List<CalendarEvent> {
        val found = mutableListOf<CalendarEvent>()
        resolver.query(
            CalendarContract.Events.CONTENT_URI,
            arrayOf(
                CalendarContract.Events._ID,
                CalendarContract.Events.TITLE,
                CalendarContract.Events.DTSTART,
                CalendarContract.Events.DTEND,
            ),
            CalendarContract.Events.DTSTART + " >= ? AND " + CalendarContract.Events.DTSTART + " <= ? AND " +
                CalendarContract.Events.DELETED + " != 1",
            arrayOf(fromMillis.toString(), toMillis.toString()),
            CalendarContract.Events.DTSTART + " ASC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val title = cursor.getString(1) ?: continue
                val start = cursor.getLong(2)
                val end = if (cursor.isNull(3)) start + HOUR else cursor.getLong(3)
                found += CalendarEvent(cursor.getLong(0), title, start, end)
            }
        }
        return found
    }

    /** Первый видимый календарь, в который можно писать. */
    private fun writableCalendar(): Long? {
        resolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID),
            CalendarContract.Calendars.VISIBLE + " = 1 AND " + CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL +
                " >= " + CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR,
            null,
            CalendarContract.Calendars.IS_PRIMARY + " DESC",
        )?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }
        return null
    }

    private fun canWrite(): Boolean =
        granted(Manifest.permission.READ_CALENDAR) && granted(Manifest.permission.WRITE_CALENDAR)

    private fun granted(name: String): Boolean =
        appContext.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
        const val WINDOW_DAYS = 90L
    }
}
