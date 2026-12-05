package info.dspin.app.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import info.dspin.app.data.AppDb
import info.dspin.app.data.DayUtil
import info.dspin.app.data.ReminderEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Напоминания: хранение в базе, будильник на нужное время и уведомление.
 *
 * «Пин, напомни в 18:29 купить молоко» → появится уведомление в 17:59 (за 30 минут),
 * «Пин, напомни 15 марта в 16:37 поздравить друга» → 15 марта в 16:37.
 */
object Reminders {

    const val CHANNEL = "reminders"
    const val ACTION_SHOW = "info.dspin.app.REMINDER"
    private const val EARLY_LEAD_MINUTES = 30

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL, "Напоминания", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Голосовые напоминания: «Пин, напомни в 18:29 купить молоко»"
            enableVibration(true)
        }
        nm.createNotificationChannel(ch)
    }

    /** Разобрать реплику и, если это команда, сохранить напоминание. Возвращает текст или null. */
    suspend fun handleUtterance(context: Context, text: String, refStart: Long): ReminderEntity? {
        if (!ReminderParser.looksLikeCommand(text)) return null
        val cmd = ReminderParser.parse(text) ?: return null
        return withContext(Dispatchers.IO) {
            val db = AppDb.get(context)
            // Если «заранее» не сказали — напоминаем за 30 минут до нужного времени.
            val lead = if (cmd.leadMinutes > 0) cmd.leadMinutes else EARLY_LEAD_MINUTES
            val notifyAt = if (cmd.leadMinutes > 0) cmd.notifyAt else (cmd.dueAt - lead * 60_000L)
            val entity = ReminderEntity(
                text = cmd.text,
                dueAt = cmd.dueAt,
                notifyAt = notifyAt.coerceAtLeast(System.currentTimeMillis() + 30_000L),
                leadMinutes = lead,
                source = "voice",
                refStart = refStart,
            )
            val id = db.reminders().insert(entity)
            val saved = entity.copy(id = id)
            schedule(context, saved)
            saved
        }
    }

    /** Поставить будильник на момент уведомления. */
    fun schedule(context: Context, r: ReminderEntity) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(context, r.id)
        if (Build.VERSION.SDK_INT >= 23 && !am.canScheduleExactAlarms()) {
            // Разрешение «Точные будильники» не выдано — ставим неточный будильник (сдвиг до минуты).
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.notifyAt, pi)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.notifyAt, pi)
        }
    }

    fun cancel(context: Context, id: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pending(context, id))
    }

    private fun pending(context: Context, id: Long): PendingIntent {
        val i = Intent(context, ReminderReceiver::class.java).apply {
            action = ACTION_SHOW
            setPackage(context.packageName)
            putExtra("id", id)
        }
        return PendingIntent.getBroadcast(
            context,
            id.toInt(),
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** Показать уведомление о напоминании. */
    fun show(context: Context, r: ReminderEntity) {
        createChannel(context)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("action", "reminders")
        }
        val contentPi = open?.let {
            PendingIntent.getActivity(context, 100, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val whenText = "${DayUtil.dayLabel(DayUtil.startOfDay(r.dueAt))}, ${DayUtil.time(r.dueAt)}"
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(r.text)
            .setContentText("Напоминание на $whenText")
            .setStyle(NotificationCompat.BigTextStyle().bigText("${r.text}\nКогда: $whenText"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
        contentPi?.let { builder.setContentIntent(it) }
        runCatching {
            NotificationManagerCompat.from(context).notify(2000 + (r.id % 1000).toInt(), builder.build())
        }
    }

    fun nextUpcoming(context: Context): ReminderEntity? = kotlinx.coroutines.runBlocking {
        withContext(Dispatchers.IO) { AppDb.get(context).reminders().nextUpcoming(System.currentTimeMillis()) }
    }

    /** После перезагрузки телефона будильники теряются — ставим заново. */
    /**
     * Восстановить все будущие напоминания (после перезагрузки, обновления или смены времени).
     *
     * Раньше планировалось ТОЛЬКО ближайшее: если оно по какой-то причине не срабатывало,
     * остальные терялись. Теперь ставим будильник на каждое активное напоминание
     * и отдельно — проверку просроченных.
     */
    fun rescheduleAll(context: Context) = scope.launch {
        runCatching {
            val db = AppDb.get(context)
            val now = System.currentTimeMillis()
            val active = db.reminders().active()
            for (r in active) {
                // Уже прошедшие показываем сразу, будущие — по будильнику.
                if (r.notifyAt <= now) show(context, r) else schedule(context, r)
            }
            scheduleNextWake(context)
        }
    }

    /**
     * Будильник «проверять напоминания» каждые 15 минут, пока есть активные.
     * Отдельный сервис не нужен: система сама будит телефон и запускает [ReminderWakeReceiver].
     */
    fun scheduleNextWake(context: Context) = scope.launch {
        runCatching {
            val active = AppDb.get(context).reminders().activeCount()
            if (active == 0) return@runCatching
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val now = System.currentTimeMillis()
            val next = now + 15 * 60_000L
            val nextReminder = AppDb.get(context).reminders().nextUpcoming(now)?.dueAt
            // Просыпаемся либо за 15 минут проверки, либо ровно к следующему напоминанию.
            val at = minOf(next, nextReminder ?: next)
            val pi = PendingIntent.getBroadcast(
                context,
                9001,
                Intent(context, ReminderWakeReceiver::class.java).apply { setPackage(context.packageName) },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }
    /** Проверить, не пора ли что-то показать (после перезагрузки или открытия приложения). */
    fun flushDue(context: Context) = scope.launch {
        val db = AppDb.get(context)
        val now = System.currentTimeMillis()
        for (r in db.reminders().due(now)) {
            show(context, r)
            db.reminders().markNotified(r.id)
        }
        db.reminders().nextUpcoming(now)?.let { schedule(context, it) }
        scheduleNextWake(context)
    }
}

/** Будильник: пришло время — показать уведомление. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Reminders.ACTION_SHOW) return
        val id = intent.getLongExtra("id", 0L)
        if (id == 0L) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = AppDb.get(context)
                val r = db.reminders().byId(id)
                if (r != null && !r.done) {
                    Reminders.show(context, r)
                    db.reminders().markNotified(r.id)
                }
                db.reminders().nextUpcoming(System.currentTimeMillis())?.let { Reminders.schedule(context, it) }
            } finally {
                pending.finish()
            }
        }
    }
}
