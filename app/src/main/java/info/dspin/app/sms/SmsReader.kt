package info.dspin.app.sms

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.Telephony
import androidx.core.content.ContextCompat
import info.dspin.app.data.DayUtil

/**
 * Расшифровка сообщений (SMS) — добавка к записи разговоров.
 * Работает, только если пользователь разрешил доступ к SMS и включил его в настройках.
 *
 * Ничего не отправляется автоматически: варианты ответа готовятся здесь,
 * а отправка зависит от того, разрешено ли это на устройстве
 * (по умолчанию Android не даёт сторонним приложениям отправлять SMS без явного назначения).
 */
class SmsReader(private val context: Context) {

    data class Msg(
        val threadId: Long,
        val address: String,
        val body: String,
        val date: Long,
        val incoming: Boolean,
    )

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /** Отправка SMS: Android всё равно требует подтверждения, разрешение не запрашиваем. */
    fun canSend(): Boolean = false

    /** Сообщения за последние [days] дней. */
    fun recent(days: Int = 3, limit: Int = 300): List<Msg> {
        if (!hasPermission()) return emptyList()
        val since = System.currentTimeMillis() - days * 86_400_000L
        val out = ArrayList<Msg>()
        val cr: ContentResolver = context.contentResolver
        val proj = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
        )
        val cur: Cursor? = cr.query(
            Telephony.Sms.CONTENT_URI,
            proj,
            "${Telephony.Sms.DATE} >= ?",
            arrayOf(since.toString()),
            "${Telephony.Sms.DATE} DESC",
        )
        cur?.use { c ->
            val iThread = c.getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
            val iAddr = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val iBody = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val iDate = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            val iType = c.getColumnIndexOrThrow(Telephony.Sms.TYPE)
            while (c.moveToNext() && out.size < limit) {
                val type = c.getInt(iType)
                out.add(
                    Msg(
                        threadId = c.getLong(iThread),
                        address = c.getString(iAddr) ?: "",
                        body = c.getString(iBody) ?: "",
                        date = c.getLong(iDate),
                        incoming = type == Telephony.Sms.MESSAGE_TYPE_INBOX,
                    ),
                )
            }
        }
        return out
    }

    /** Текст для модели: история переписки по номерам. */
    fun digest(days: Int = 3): String {
        val msgs = recent(days).groupBy { it.address }
        if (msgs.isEmpty()) return ""
        val sb = StringBuilder()
        msgs.entries.sortedByDescending { (_, v) -> v.maxOf { it.date } }.take(20).forEach { (addr, list) ->
            sb.appendLine("Переписка с $addr:")
            list.sortedBy { it.date }.forEach { m ->
                val who = if (m.incoming) addr else "Я"
                sb.appendLine("  [${DayUtil.humanDateTime(m.date)}] $who: ${m.body}")
            }
        }
        return sb.toString()
    }
}
