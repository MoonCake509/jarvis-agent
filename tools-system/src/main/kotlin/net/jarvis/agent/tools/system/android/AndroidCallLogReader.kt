package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import android.provider.ContactsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.tools.system.CallHistoryReader
import net.jarvis.agent.tools.system.CallLogReader
import net.jarvis.agent.tools.system.CallLogResult
import net.jarvis.agent.tools.system.CallLookup
import net.jarvis.agent.tools.system.UnknownCall
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Неизвестные звонящие: номера из журнала звонков, которых нет в контактах.
 * Сверка идёт по последним десяти цифрам, чтобы +7, 8 и 7 совпадали.
 * Нужны READ_CALL_LOG и READ_CONTACTS; без любого — NoPermission.
 *
 * Ещё умеет отвечать, давно ли владелец звонил контакту: только исходящие
 * звонки, имя берётся из CACHED_NAME (контакты для этого не нужны, поэтому
 * достаточно READ_CALL_LOG).
 */
class AndroidCallLogReader(
    context: Context,
    private val clock: Clock = SystemClock,
) : CallLogReader, CallHistoryReader {

    private val appContext = context.applicationContext

    override suspend fun unknownCallers(limit: Int): CallLogResult = withContext(Dispatchers.IO) {
        if (!granted(Manifest.permission.READ_CALL_LOG) || !granted(Manifest.permission.READ_CONTACTS)) {
            return@withContext CallLogResult.NoPermission
        }
        try {
            val known = knownNumbers()
            val grouped = LinkedHashMap<String, UnknownCall>()
            appContext.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE),
                null,
                null,
                CallLog.Calls.DATE + " DESC",
            )?.use { cursor ->
                val numberIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
                val dateIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.DATE)
                while (cursor.moveToNext()) {
                    val raw = cursor.getString(numberIdx)?.trim().orEmpty()
                    if (raw.isEmpty()) continue
                    val key = normalize(raw)
                    if (key.isEmpty() || known.contains(key)) continue
                    val date = cursor.getLong(dateIdx)
                    val existing = grouped[key]
                    if (existing == null) {
                        grouped[key] = UnknownCall(raw, date, 1)
                    } else {
                        grouped[key] = existing.copy(
                            timeMillis = maxOf(existing.timeMillis, date),
                            count = existing.count + 1,
                        )
                    }
                }
            }
            val calls = grouped.values
                .sortedByDescending { it.timeMillis }
                .take(limit.coerceAtLeast(1))
            CallLogResult.Entries(calls)
        } catch (e: Exception) {
            CallLogResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun lastCallTo(nameKey: String): CallLookup = withContext(Dispatchers.IO) {
        val key = normalizeName(nameKey)
        if (key.isEmpty()) return@withContext CallLookup.NoCalls
        if (!granted(Manifest.permission.READ_CALL_LOG)) return@withContext CallLookup.NoPermission
        try {
            var found: CallLookup.Found? = null
            appContext.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE),
                CallLog.Calls.TYPE + " = ?",
                arrayOf(CallLog.Calls.OUTGOING_TYPE.toString()),
                CallLog.Calls.DATE + " DESC",
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
                val dateIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.DATE)
                while (cursor.moveToNext()) {
                    val cached = cursor.getString(nameIdx)?.trim().orEmpty()
                    if (cached.isEmpty()) continue
                    if (!normalizeName(cached).contains(key)) continue
                    val date = cursor.getLong(dateIdx)
                    // Журнал отсортирован по времени: первый подходящий — самый свежий
                    // по всем номерам контакта, поэтому несколько номеров не мешают.
                    found = CallLookup.Found(cached, date, daysAgo(date))
                    break
                }
            }
            found ?: CallLookup.NoCalls
        } catch (e: Exception) {
            CallLookup.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun knownNumbers(): Set<String> {
        val known = HashSet<String>()
        appContext.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            null,
            null,
            null,
        )?.use { cursor ->
            val numberIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val raw = cursor.getString(numberIdx)?.trim().orEmpty()
                val key = normalize(raw)
                if (key.isNotEmpty()) known += key
            }
        }
        return known
    }

    /** Только цифры; у длинных номеров — последние десять цифр. */
    private fun normalize(number: String): String {
        val digits = number.filter { it.isDigit() }
        return if (digits.length > NORMALIZED_DIGITS) digits.takeLast(NORMALIZED_DIGITS) else digits
    }

    /** Имя для сравнения: регистр, ё и лишние пробелы не важны. */
    private fun normalizeName(name: String): String =
        name.trim().lowercase().replace('ё', 'е').replace(WHITESPACE, " ")

    private fun daysAgo(millis: Long): Long {
        val zone = ZoneId.systemDefault()
        val callDate: LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val today: LocalDate = Instant.ofEpochMilli(clock.nowMillis()).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(callDate, today).coerceAtLeast(0L)
    }

    private fun granted(permission: String): Boolean =
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val NORMALIZED_DIGITS = 10
        val WHITESPACE = Regex("\\s+")
    }
}
