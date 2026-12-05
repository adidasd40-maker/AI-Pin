package info.dspin.app.data

import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Тонкая обёртка над базой: всё, что нужно сервисам и экранам. */
class Repo(val db: AppDb) {

    val segments get() = db.segments()
    val meetings get() = db.meetings()
    val memory get() = db.memory()
    val chat get() = db.chat()

    suspend fun range(from: Long, to: Long) = segments.range(from, to)

    suspend fun saveTranscript(id: Long, text: String) {
        val e = segments.byId(id) ?: return
        segments.update(e.copy(transcript = text.trim(), status = SegmentStatus.DONE.db, lastError = ""))
    }

    suspend fun markSkipped(id: Long, reason: String) {
        val e = segments.byId(id) ?: return
        segments.update(e.copy(status = SegmentStatus.SKIPPED.db, lastError = reason))
    }

    suspend fun markError(id: Long, message: String) {
        val e = segments.byId(id) ?: return
        segments.update(e.copy(status = SegmentStatus.ERROR.db, lastError = message.take(300)))
    }

    suspend fun resetForRetry(id: Long) {
        val e = segments.byId(id) ?: return
        segments.update(e.copy(status = SegmentStatus.PENDING.db, attempts = 0, nextAttemptAt = 0, lastError = ""))
    }

    suspend fun retryAllFailed() {
        segments.pendingList().filter { it.status == SegmentStatus.ERROR.db }.forEach {
            segments.update(it.copy(status = SegmentStatus.PENDING.db, attempts = 0, nextAttemptAt = 0))
        }
    }

    suspend fun emptyDays(): List<Long> = emptyList()
}

/** Утилиты времени. Дни считаются по локальному часовому поясу. */
object DayUtil {
    private val tz: TimeZone get() = TimeZone.getDefault()

    fun calendar(): Calendar = Calendar.getInstance(tz)

    fun startOfDay(ts: Long): Long {
        val c = calendar()
        c.timeInMillis = ts
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun dayStart(day: Long): Long {
        val c = calendar()
        c.timeInMillis = day
        return startOfDay(c.timeInMillis)
    }

    fun dayEnd(day: Long): Long {
        val c = calendar()
        c.timeInMillis = dayStart(day)
        c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis - 1
    }

    fun shiftDay(day: Long, deltaDays: Int): Long {
        val c = calendar()
        c.timeInMillis = dayStart(day)
        c.add(Calendar.DAY_OF_YEAR, deltaDays)
        return c.timeInMillis
    }

    fun daysBetween(a: Long, b: Long): Int =
        Math.round((dayStart(b) - dayStart(a)).toDouble() / 86_400_000.0).toInt()

    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val timeSecFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val dateFmt = SimpleDateFormat("d MMMM", Locale("ru"))
    private val dateFmtEn = SimpleDateFormat("d MMM", Locale.ENGLISH)
    private val dateTimeFmt = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("ru"))
    private val monthYearFmt = SimpleDateFormat("LLLL yyyy", Locale("ru"))
    private val monthYearEn = SimpleDateFormat("MMMM yyyy", Locale.ENGLISH)

    private fun ru(): Boolean = Locale.getDefault().language.startsWith("ru")

    fun time(ts: Long): String = timeFmt.format(Date(ts))
    fun timeSec(ts: Long): String = timeSecFmt.format(Date(ts))
    fun date(ts: Long): String = (if (ru()) dateFmt else dateFmtEn).format(Date(ts))
    fun dateTime(ts: Long): String = dateTimeFmt.format(Date(ts))
    fun monthYear(ts: Long): String = (if (ru()) monthYearFmt else monthYearEn).format(Date(ts))

    fun dayLabel(day: Long): String {
        val today = startOfDay(System.currentTimeMillis())
        val d = dayStart(day)
        val diff = Math.round((today - d).toDouble() / 86_400_000.0).toInt()
        return when (diff) {
            0 -> if (ru()) "Сегодня" else "Today"
            1 -> if (ru()) "Вчера" else "Yesterday"
            2 -> if (ru()) "Позавчера" else "2 days ago"
            in 3..6 -> "${date(d)} (${agoShort(diff)})"
            else -> "${date(d)} ${SimpleDateFormat("yyyy", Locale.ENGLISH).format(Date(d))}"
        }
    }

    fun dayLabelWithDate(day: Long): String = "${dayLabel(day)} · ${date(dayStart(day))}"

    /** "три дня назад" */
    fun agoShort(days: Int): String = when {
        days == 1 -> if (ru()) "вчера" else "yesterday"
        days < 7 -> if (ru()) "$days дн. назад" else "$days days ago"
        days < 30 -> if (ru()) "${days / 7} нед. назад" else "${days / 7} weeks ago"
        else -> if (ru()) "${days / 30} мес. назад" else "${days / 30} months ago"
    }

    fun ago(ts: Long): String {
        val diff = System.currentTimeMillis() - ts
        return when {
            diff < 60_000 -> if (ru()) "только что" else "just now"
            diff < 3_600_000 -> if (ru()) "${diff / 60_000} мин назад" else "${diff / 60_000} min ago"
            diff < 86_400_000 -> if (ru()) "${diff / 3_600_000} ч назад" else "${diff / 3_600_000} h ago"
            diff < 2 * 86_400_000L -> if (ru()) "вчера" else "yesterday"
            else -> date(ts)
        }
    }

    fun rangeLabel(from: Long, to: Long): String {
        val a = startOfDay(from)
        val b = startOfDay(to)
        return when {
            a == b -> dayLabel(a)
            a == shiftDay(b, -1) -> "${dayLabel(a)} – ${dayLabel(b)}"
            else -> "${date(a)} – ${date(b)}"
        }
    }

    /** Примерное локальное время ISO для модели, вида "вчера, 14:05". */
    fun humanDateTime(ts: Long): String {
        val d = startOfDay(ts)
        val today = startOfDay(System.currentTimeMillis())
        val diff = Math.round((today - d).toDouble() / 86_400_000.0).toInt()
        val base = when (diff) {
            0 -> dayLabel(d)
            1 -> dayLabel(d)
            2 -> dayLabel(d)
            else -> "${date(d)} ${SimpleDateFormat("yyyy", Locale.ENGLISH).format(Date(d))}"
        }
        return "$base, ${time(ts)}"
    }
}

object Fmt {
    fun duration(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 60 -> "${s} с"
            s < 3600 -> "${s / 60} мин"
            else -> "${s / 3600} ч ${(s % 3600) / 60} мин"
        }
    }

    fun shortDuration(ms: Long): String {
        val s = (ms / 1000).toInt()
        return if (s < 60) "$s с" else "${s / 60}:${"%02d".format(s % 60)}"
    }

    fun size(bytes: Long): String = when {
        bytes < 1024 -> "$bytes Б"
        bytes < 1024 * 1024 -> "${bytes / 1024} КБ"
        bytes < 1024L * 1024 * 1024 -> "%.1f МБ".format(bytes / 1024.0 / 1024.0)
        else -> "%.2f ГБ".format(bytes / 1024.0 / 1024.0 / 1024.0)
    }

    fun localFile(path: String): File = File("file://$path".removePrefix("file://"))
}
