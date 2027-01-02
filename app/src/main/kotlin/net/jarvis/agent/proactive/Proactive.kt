package net.jarvis.agent.proactive

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import net.jarvis.agent.MainActivity
import net.jarvis.agent.R
import net.jarvis.agent.bridge.SyncPrefs
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.JarvisLog
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.settings.SettingsStore
import net.jarvis.agent.settings.quietNow
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/** Что приложение показывает само, без вопроса владельца. */
enum class ProactiveKind(val id: String, val toolId: String, val title: String) {
    MORNING("morning_digest", "digest.morning", "Утренняя сводка"),
    EVENING("evening_digest", "digest.evening", "Вечерний отчёт"),
    WEEK("weekly_digest", "digest.week", "Сводка за неделю"),
    ANOMALIES("anomalies", "anomalies.list", "Сигналы"),
}

/**
 * Когда что показывать. Окна сводок — из spec §7: утро 07:00–09:00, вечер
 * 21:00–23:00, неделя — вечером воскресенья, сигналы — днём. Каждый вид
 * показывается не чаще раза в сутки: список уже показанных приходит снаружи.
 */
object ProactivePlanner {

    const val WORK_NAME = "jarvis-proactive-periodic"
    const val INTERVAL_MINUTES = 60L

    val MORNING_HOURS = 7..8
    val EVENING_HOURS = 21..22
    val WEEK_HOURS = 18..20
    val ANOMALY_HOURS = 9..20

    fun plan(hour: Int, dayOfWeek: DayOfWeek, shownToday: Set<String>): List<ProactiveKind> {
        val kinds = mutableListOf<ProactiveKind>()
        if (hour in MORNING_HOURS) kinds += ProactiveKind.MORNING
        if (hour in EVENING_HOURS) kinds += ProactiveKind.EVENING
        if (dayOfWeek == DayOfWeek.SUNDAY && hour in WEEK_HOURS) kinds += ProactiveKind.WEEK
        if (hour in ANOMALY_HOURS) kinds += ProactiveKind.ANOMALIES
        return kinds.filterNot { shownToday.contains(it.id) }
    }
}

/** Что уже показано за день: без этого повторный запуск покажет сводку снова. */
interface ProactiveShownStore {
    fun shown(date: String): Set<String>
    fun markShown(date: String, kind: String)
}

class InMemoryProactiveShownStore : ProactiveShownStore {

    private val values = mutableMapOf<String, MutableSet<String>>()

    override fun shown(date: String): Set<String> = values[date].orEmpty().toSet()

    override fun markShown(date: String, kind: String) {
        values.getOrPut(date) { mutableSetOf() }.add(kind)
    }
}

class PrefsProactiveShownStore(private val prefs: SyncPrefs) : ProactiveShownStore {

    override fun shown(date: String): Set<String> =
        prefs.getString(key(date)).orEmpty().split('|').filter { it.isNotEmpty() }.toSet()

    override fun markShown(date: String, kind: String) {
        val current = shown(date)
        if (current.contains(kind)) return
        prefs.putString(key(date), (current + kind).joinToString("|"))
    }

    private fun key(date: String): String = "proactive_shown_" + date
}

/** Куда уходит уведомление: на телефоне — NotificationManager, в тестах — список. */
interface ProactiveNotifier {
    fun notify(kind: ProactiveKind, text: String)
}

class AndroidProactiveNotifier(private val context: Context) : ProactiveNotifier {

    override fun notify(kind: ProactiveKind, text: String) {
        if (!granted()) {
            JarvisLog.i("proactive", "нет разрешения на уведомления: " + kind.id)
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(channel())
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(
            context,
            kind.id.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_jarvis)
            .setContentTitle(kind.title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        manager.notify(kind.id.hashCode(), notification)
    }

    /**
     * Разрешение на уведомления появилось в Android 13. На более старых
     * версиях его нет, а уведомления показываются без него: иначе сводки
     * молча пропадали бы на Android 11 и 12.
     */
    private fun granted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun channel(): NotificationChannel = NotificationChannel(
        CHANNEL_ID,
        "Сводки и сигналы",
        NotificationManager.IMPORTANCE_DEFAULT,
    ).apply { description = "Утренняя и вечерняя сводки, сигналы об аномалиях" }

    private companion object {
        const val CHANNEL_ID = "jarvis-proactive"
    }
}

/**
 * Один прогон проактивности: что показывать решает планировщик, текст берётся
 * из того же инструмента, что отвечает на голосовую команду. Пустая сводка и
 * отсутствие сигналов уведомлением не считаются: показывать нечего.
 */
class ProactiveRunner(
    private val registry: ToolRegistry,
    private val settings: SettingsStore,
    private val shown: ProactiveShownStore,
    private val notifier: ProactiveNotifier,
    private val clock: Clock = SystemClock,
) {

    suspend fun runOnce(nowMillis: Long = clock.nowMillis()): List<ProactiveKind> {
        val saved = settings.load()
        val moment = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault())
        val hour = moment.hour
        if (saved.quietNow(hour)) return emptyList()
        val date = moment.toLocalDate().toString()
        val plan = ProactivePlanner.plan(hour, moment.dayOfWeek, shown.shown(date))
        val posted = mutableListOf<ProactiveKind>()
        for (kind in plan) {
            val tool = registry.byId(kind.toolId) ?: continue
            val args = if (tool.spec.args.fields.any { it.name == "date" }) {
                Args.of("date" to ArgValue.Text(date))
            } else {
                Args.EMPTY
            }
            val result = try {
                tool.execute(args, "proactive-" + kind.id + "-" + date)
            } catch (e: Exception) {
                continue
            }
            if (!result.ok) continue
            if (kind == ProactiveKind.ANOMALIES && (result.data["count"]?.toIntOrNull() ?: 0) <= 0) continue
            val text = result.message.trim()
            if (text.isEmpty() || text == EMPTY_DIGEST || text == NO_SIGNALS) continue
            notifier.notify(kind, text)
            shown.markShown(date, kind.id)
            posted += kind
        }
        return posted
    }

    private companion object {
        const val EMPTY_DIGEST = "Сводка пока пустая."
        const val NO_SIGNALS = "Новых сигналов нет."
    }
}
