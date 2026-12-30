package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.telephony.TelephonyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.jarvis.agent.core.NameNormalizer
import net.jarvis.agent.tools.system.CallControl
import net.jarvis.agent.tools.system.CallState
import net.jarvis.agent.tools.system.Contact
import net.jarvis.agent.tools.system.ContactDirectory
import net.jarvis.agent.tools.system.ContactLookup
import net.jarvis.agent.tools.system.DialResult
import net.jarvis.agent.tools.system.Dialer

/** Состояние вызова и ответ на звонок через TelecomManager. */
class AndroidCallControl(context: Context) : CallControl {

    private val appContext = context.applicationContext
    private val telecom: TelecomManager? = appContext.getSystemService(TelecomManager::class.java)
    private val telephony: TelephonyManager? = appContext.getSystemService(TelephonyManager::class.java)

    @Suppress("DEPRECATION")
    override fun state(): CallState {
        val manager = telephony ?: return CallState.UNKNOWN
        if (appContext.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            return CallState.UNKNOWN
        }
        return try {
            when (manager.callState) {
                TelephonyManager.CALL_STATE_RINGING -> CallState.RINGING
                TelephonyManager.CALL_STATE_OFFHOOK -> CallState.OFFHOOK
                TelephonyManager.CALL_STATE_IDLE -> CallState.IDLE
                else -> CallState.UNKNOWN
            }
        } catch (e: Exception) {
            CallState.UNKNOWN
        }
    }

    override suspend fun answer(): Boolean = withContext(Dispatchers.IO) {
        val manager = telecom ?: return@withContext false
        if (appContext.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext false
        }
        try {
            manager.acceptRingingCall()
            true
        } catch (e: Exception) {
            false
        }
    }

    override suspend fun reject(): Boolean = withContext(Dispatchers.IO) {
        val manager = telecom ?: return@withContext false
        if (appContext.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext false
        }
        try {
            manager.endCall()
        } catch (e: Exception) {
            false
        }
    }
}

/**
 * Набор номера: с разрешением CALL_PHONE — ACTION_CALL, без него и для
 * видеозвонка — ACTION_DIAL с честным сообщением, что дальше нажимает владелец.
 */
class AndroidDialer(
    context: Context,
    private val callControl: CallControl,
) : Dialer {

    private val appContext = context.applicationContext

    override suspend fun dial(number: String, video: Boolean): DialResult {
        if (video) {
            openDialer(number, true)
            return DialResult.Manual("видеозвонок агент сам не запускает")
        }
        val granted = appContext.checkSelfPermission(Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            openDialer(number, false)
            return DialResult.Manual("нет разрешения на звонки")
        }
        return try {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + number))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            awaitOffhook()
            DialResult.Placed
        } catch (e: Exception) {
            DialResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun lastNumber(): String? = withContext(Dispatchers.IO) {
        if (appContext.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return@withContext null
        }
        try {
            appContext.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER),
                CallLog.Calls.TYPE + " = ?",
                arrayOf(CallLog.Calls.OUTGOING_TYPE.toString()),
                CallLog.Calls.DATE + " DESC",
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun openDialer(number: String, video: Boolean) {
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + number))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (video) {
            intent.putExtra(TelecomManager.EXTRA_START_CALL_WITH_VIDEO_STATE, VideoProfile.STATE_BIDIRECTIONAL)
        }
        try {
            appContext.startActivity(intent)
        } catch (e: Exception) {
            // набор номера не открылся — инструмент всё равно скажет, что сам не набрал
        }
    }

    /** Даём системе поднять трубку, чтобы проверка результата читала уже новое состояние. */
    private suspend fun awaitOffhook() {
        repeat(20) {
            if (callControl.state() == CallState.OFFHOOK) return
            delay(100)
        }
    }
}

/** Контакты из ContactsContract; имя приводится к канонической форме тем же нормализатором, что и фраза. */
class AndroidContactDirectory(
    context: Context,
    private val normalizer: NameNormalizer,
) : ContactDirectory {

    private val appContext = context.applicationContext

    override suspend fun find(nameKey: String): ContactLookup = withContext(Dispatchers.IO) {
        if (appContext.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext ContactLookup.NoPermission
        }
        val found = mutableListOf<Contact>()
        try {
            appContext.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0) ?: continue
                    val number = cursor.getString(1) ?: continue
                    val key = normalizer.canonical(name)
                    if (matches(key, nameKey)) found += Contact(name, number, key)
                }
            }
        } catch (e: Exception) {
            return@withContext ContactLookup.Failed(e.message ?: e.javaClass.simpleName)
        }
        ContactLookup.Found(found)
    }

    private fun matches(contactKey: String, spokenKey: String): Boolean {
        if (contactKey == spokenKey) return true
        if (contactKey.length < 3 || spokenKey.length < 3) return false
        return contactKey.startsWith(spokenKey) || spokenKey.startsWith(contactKey)
    }
}
