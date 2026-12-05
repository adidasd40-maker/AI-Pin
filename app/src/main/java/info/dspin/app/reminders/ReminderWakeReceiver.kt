package info.dspin.app.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * «Сквозной» будильник: пока есть активные напоминания, раз в 15 минут будит телефон
 * и проверяет, не пора ли показать уведомление. Так напоминания приходят, даже если
 * фоновый сервис записи выключен (расписание вне окна) и телефон спит —
 * отдельный вечный сервис для этого не нужен.
 */
class ReminderWakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Reminders.flushDue(context)
            } finally {
                pending.finish()
            }
        }
    }
}

/** После перезагрузки ставим будильник следующего напоминания и добиваем пропущенные. */
class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Reminders.flushDue(context)
                Reminders.scheduleNextWake(context)
            } finally {
                pending.finish()
            }
        }
    }
}
