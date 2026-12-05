package info.dspin.app.pipeline

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * «Закончились средства на счёте DeepSeek» — отдельное уведомление со ссылкой на пополнение.
 *
 * DeepSeek отвечает ошибкой HTTP 402 (Insufficient Balance), когда баланс исчерпан
 * или закончился лимит токенов. Показываем это один раз (не на каждой фразе) и даём
 * кнопку «Пополнить» → https://platform.deepseek.com/usage
 */
object BalanceAlert {

    const val CHANNEL = "balance"
    const val URL = "https://platform.deepseek.com/usage"
    private const val NOTIF_ID = 9001

    fun channel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL, "Баланс DeepSeek", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Сообщения о том, что закончились средства на счёте DeepSeek"
        }
        nm.createNotificationChannel(ch)
    }

    /** Показать уведомление. Не чаще раза в 10 минут: при ошибке 402 фразы идут подряд. */
    @Volatile
    private var lastShown = 0L

    fun show(context: Context, detail: String = "") {
        val now = System.currentTimeMillis()
        if (now - lastShown < 10 * 60_000L) return
        lastShown = now
        channel(context)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return

        // Кнопка «Пополнить» открывает страницу расходов и пополнения в браузере.
        val open = PendingIntent.getActivity(
            context,
            1,
            Intent(Intent.ACTION_VIEW, Uri.parse(URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = "Расшифровка и разбор разговоров приостановлены, пока не пополните счёт. " +
            "Записи продолжают сохраняться на телефоне." +
            if (detail.isNotBlank()) "\n$detail" else ""
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Закончились средства DeepSeek")
            .setContentText("Расшифровка на паузе — пополните счёт")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(0, "Пополнить", open)
            .addAction(0, "Открыть приложение", appIntent(context))
        runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID, b.build()) }
    }

    private fun appIntent(context: Context): PendingIntent {
        val i = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(Intent.ACTION_MAIN)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        i.putExtra("action", "settings")
        return PendingIntent.getActivity(context, 2, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Пользователь пополнил счёт — убираем старое уведомление. */
    fun clear(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIF_ID) }
        lastShown = 0L
    }
}
