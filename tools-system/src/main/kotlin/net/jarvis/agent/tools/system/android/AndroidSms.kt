package net.jarvis.agent.tools.system.android

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import net.jarvis.agent.tools.system.SentSms
import net.jarvis.agent.tools.system.SmsResult
import net.jarvis.agent.tools.system.SmsSender

/**
 * Отправка SMS системным SmsManager: сообщение уходит сразу, без экрана
 * мессенджера. Результат приходит в PendingIntent — по нему агент и проверяет,
 * что система приняла сообщение. Без разрешения SEND_SMS агент отказывает честно.
 */
class AndroidSms(context: Context) : SmsSender {

    private val appContext = context.applicationContext

    @Volatile
    private var last: SentSms? = null

    override fun lastSent(): SentSms? = last

    override suspend fun send(number: String, text: String): SmsResult {
        if (appContext.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return SmsResult.NeedsPermission(Manifest.permission.SEND_SMS)
        }
        val manager = appContext.getSystemService(SmsManager::class.java)
            ?: return SmsResult.Failed("телефон не поддерживает SMS")
        if (number.isBlank() || text.isBlank()) return SmsResult.Failed("пустой номер или текст")
        val action = ACTION_SENT + "-" + System.nanoTime()
        val deferred = CompletableDeferred<Int>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                deferred.complete(resultCode)
            }
        }
        register(receiver, IntentFilter(action))
        try {
            val pending = PendingIntent.getBroadcast(
                appContext,
                action.hashCode(),
                Intent(action).setPackage(appContext.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val parts = manager.divideMessage(text)
            if (parts.size > 1) {
                val intents = ArrayList<PendingIntent>(parts.size)
                for (index in parts.indices) intents.add(pending)
                manager.sendMultipartTextMessage(number, null, parts, intents, null)
            } else {
                manager.sendTextMessage(number, null, text, pending, null)
            }
            val code = withTimeoutOrNull(WAIT_MILLIS) { deferred.await() }
                ?: return SmsResult.Failed("система не подтвердила отправку")
            if (code != Activity.RESULT_OK) {
                return SmsResult.Failed("система отклонила отправку, код " + code)
            }
            last = SentSms(number, text)
            return SmsResult.Sent
        } catch (e: SecurityException) {
            return SmsResult.NeedsPermission(Manifest.permission.SEND_SMS)
        } catch (e: Exception) {
            return SmsResult.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            unregister(receiver)
        }
    }

    private fun register(receiver: BroadcastReceiver, filter: IntentFilter) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(receiver, filter)
        }
    }

    private fun unregister(receiver: BroadcastReceiver) {
        try {
            appContext.unregisterReceiver(receiver)
        } catch (e: Exception) {
            // приёмник уже снят
        }
    }

    private companion object {
        const val ACTION_SENT = "net.jarvis.agent.SMS_SENT"
        const val WAIT_MILLIS = 10_000L
    }
}
