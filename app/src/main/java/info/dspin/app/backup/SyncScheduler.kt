package info.dspin.app.backup

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import info.dspin.app.data.Settings
import java.util.Calendar

/**
 * Условия авт��матической синхронизации с Яндекс.Диском.
 *
 * Режимы (настраиваются в разделе «Резерв»):
 *  - только вручную;
 *  - при подключении к Wi-Fi (мобильный интернет не тратим);
 *  - по расписанию (конкретный час, повтор каждый N часов);
 *  - при любой сети, сразу после изменений.
 */
object SyncScheduler {

    /** Решение: можно ли сейчас запускать синхронизацию. */
    data class Decision(val allowed: Boolean, val reason: String, val retryInMinutes: Long = 0)

    /** Проверить условия и, если всё хорошо, запустить копирование. */
    fun maybeRun(context: Context, watcher: SyncWatcher) {
        val settings = Settings(context)
        if (settings.yandexToken.isBlank()) return
        val decision = check(context, settings)
        if (!decision.allowed) {
            // Если причина — время, ставим будильник на «когда можно».
            if (decision.retryInMinutes > 0) scheduleWake(context, decision.retryInMinutes)
            return
        }
        watcher.startAutoSync()
    }

    /** Условия: сеть, режим, интервал, расписание. */
    fun check(context: Context, settings: Settings = Settings(context)): Decision {
        val mode = settings.syncMode
        if (mode == INFO_MANUAL) return Decision(false, "синхронизация по кнопке")

        // 1. Сеть.
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val anyNet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        if (!anyNet) return Decision(false, "нет интернета", retryInMinutes = 15)
        if (settings.syncMode == INFO_WIFI && !wifi) {
            return Decision(false, "ждём Wi-Fi", retryInMinutes = 20)
        }

        // 2. Режим «по расписанию»: ждём нужного часа.
        if (mode == INFO_SCHEDULE) {
            val mins = minutesUntilWindow(settings)
            if (mins > 0) return Decision(false, "до окна синхронизации ${mins / 60} ч ${mins % 60} мин", retryInMinutes = mins.toLong())
        }

        // 3. Не чаще заданного интервала.
        val since = System.currentTimeMillis() - settings.lastBackupAt
        val minGap = settings.syncMinIntervalMin * 60_000L
        if (settings.lastBackupAt > 0 && since < minGap) {
            val left = (minGap - since) / 60_000L
            return Decision(false, "недавно синхронизировано, подождите $left мин", retryInMinutes = left)
        }

        return Decision(true, "можно синхронизировать")
    }

    /** Сколько минут до следующего окна синхронизации. 0 — окно сейчас. */
    fun minutesUntilWindow(settings: Settings, now: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val target = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, settings.syncStartHour)
            set(Calendar.MINUTE, settings.syncStartMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        // Если точка уже прошла — смотрим период повторения.
        val period = settings.syncPeriodHours.coerceIn(1, 24) * 60L
        while (target.timeInMillis <= cal.timeInMillis) {
            target.add(Calendar.MINUTE, period.toInt())
        }
        val diff = (target.timeInMillis - cal.timeInMillis) / 60_000L
        // «Сейчас» — если до окна меньше минуты.
        return if (diff <= 1) 0 else diff
    }

    /** Будим приложение в нужное время: без этого расписание не сработает в фоне. */
    fun scheduleWake(context: Context, inMinutes: Long) {
        if (inMinutes <= 0) return
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, SyncReceiver::class.java).setAction(SyncReceiver.ACTION_SYNC_ALARM)
        val pi = PendingIntent.getBroadcast(
            context,
            7001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val at = System.currentTimeMillis() + inMinutes * 60_000L
        // Неточный будильник: синхронизация не критична ко времени, а точные требуют разрешения.
        runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
    }

    /** Перепланировать будильник после смены настроек. */
    fun reschedule(context: Context) {
        val settings = Settings(context)
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context,
            7001,
            Intent(context, SyncReceiver::class.java).setAction(SyncReceiver.ACTION_SYNC_ALARM),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (settings.yandexToken.isBlank() || settings.syncMode == Settings.SYNC_MANUAL) {
            runCatching { am.cancel(pi) }
            return
        }
        val mins = when (settings.syncMode) {
            Settings.SYNC_SCHEDULE -> minutesUntilWindow(settings)
            else -> settings.syncMinIntervalMin.toLong()
        }
        runCatching { am.cancel(pi) }
        if (mins > 0) scheduleWake(context, mins)
    }

    // Значения режимов продублированы, чтобы сравнение не зависело от импорта.
    private const val INFO_MANUAL = Settings.SYNC_MANUAL
    private const val INFO_WIFI = Settings.SYNC_WIFI
    private const val INFO_SCHEDULE = Settings.SYNC_SCHEDULE
}

/** Кто именно выполняет копирование, когда условия разрешают. */
interface SyncWatcher {
    fun startAutoSync()
}
