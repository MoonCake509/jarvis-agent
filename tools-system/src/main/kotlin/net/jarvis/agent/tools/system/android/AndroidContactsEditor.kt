package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.core.NameNormalizer
import net.jarvis.agent.tools.system.ContactEditResult
import net.jarvis.agent.tools.system.ContactEditor

/**
 * Запись контактов: добавление через ContentProviderOperation, удаление —
 * по контакту, найденному тем же нормализатором имён, что и фраза.
 */
class AndroidContactEditor(
    context: Context,
    private val normalizer: NameNormalizer,
) : ContactEditor {

    private val appContext = context.applicationContext

    override suspend fun add(name: String, number: String): ContactEditResult = withContext(Dispatchers.IO) {
        if (!granted()) return@withContext ContactEditResult.NoPermission
        try {
            val operations = arrayListOf(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build(),
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name)
                    .build(),
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, number)
                    .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                    .build(),
            )
            appContext.contentResolver.applyBatch(ContactsContract.AUTHORITY, operations)
            ContactEditResult.Done(name)
        } catch (e: Exception) {
            ContactEditResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun delete(nameKey: String): ContactEditResult = withContext(Dispatchers.IO) {
        if (!granted()) return@withContext ContactEditResult.NoPermission
        val matches = find(nameKey)
        when {
            matches.isEmpty() -> ContactEditResult.NotFound(nameKey)
            matches.size > 1 -> ContactEditResult.Ambiguous(matches.map { it.first })
            else -> try {
                val deleted = appContext.contentResolver.delete(
                    ContactsContract.RawContacts.CONTENT_URI,
                    ContactsContract.RawContacts.CONTACT_ID + " = ?",
                    arrayOf(matches[0].second.toString()),
                )
                if (deleted > 0) ContactEditResult.Done(matches[0].first)
                else ContactEditResult.Failed("контакт не удалился")
            } catch (e: Exception) {
                ContactEditResult.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun find(nameKey: String): List<Pair<String, Long>> {
        val found = mutableListOf<Pair<String, Long>>()
        try {
            appContext.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val name = cursor.getString(1) ?: continue
                    val key = normalizer.canonical(name)
                    val same = key == nameKey ||
                        (key.length >= 3 && nameKey.length >= 3 && (key.startsWith(nameKey) || nameKey.startsWith(key)))
                    if (same) found += name to id
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return found
    }

    private fun granted(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED
}
