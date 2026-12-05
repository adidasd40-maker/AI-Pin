package info.dspin.app.search

import java.util.Calendar
import java.util.Locale

/**
 * Разбор поискового запроса: слова + дата/время («3 декабря с 13:43 до 14:00», «вчера 14:30»,
 * «3 дня назад», «07.12.2026» и т. п.). Чистая логика, без Android.
 */
data class ParsedQuery(
    /** Слова для поиска по тексту (без даты и времени). */
    val words: List<String>,
    /** Начало интервала (null — без ограничения). */
    val fromMs: Long?,
    /** Конец интервала. */
    val toMs: Long?,
    /** Человеческое описание интервала для экрана. */
    val rangeLabel: String,
    /** Найден ли в запросе явный интервал/день. */
    val hasRange: Boolean,
)

object QueryParser {

    private val MONTHS = listOf(
        "январ", "феврал", "март", "апрел", "ма", "июн", "июл", "август", "сентябр", "октябр", "ноябр", "декабр",
    )
    private val MONTH_NUMBERS = mapOf("янв" to 0, "фев" to 1, "мар" to 2, "апр" to 3, "мая" to 4, "май" to 4,
        "июн" to 5, "июл" to 6, "авг" to 7, "сен" to 8, "окт" to 9, "ноя" to 10, "дек" to 11)
    private val DOW = mapOf(
        "понедельник" to Calendar.MONDAY, "вторник" to Calendar.TUESDAY, "среду" to Calendar.WEDNESDAY,
        "среда" to Calendar.WEDNESDAY, "четверг" to Calendar.THURSDAY, "пятницу" to Calendar.FRIDAY,
        "пятница" to Calendar.FRIDAY, "субботу" to Calendar.SATURDAY, "суббота" to Calendar.SATURDAY,
        "воскресенье" to Calendar.SUNDAY,
    )
    private val NUM_WORDS = mapOf("один" to 1, "два" to 2, "три" to 3, "четыре" to 4, "пять" to 5, "шесть" to 6,
        "семь" to 7, "восемь" to 8, "девять" to 9, "десять" to 10)

    private val TIME = Regex("\\b(\\d{1,2})[:.](\\d{2})\\b")
    private val STOP = setOf(
        "с", "до", "по", "в", "во", "на", "от", "и", "а", "мне", "меня", "что", "как", "когда", "где", "про",
        "говорили", "говорил", "сказали", "сказал", "просили", "просил", "было", "был", "была", "были", "это",
        "этот", "той", "тот", "памяти", "найти", "найди", "покажи", "там", "вот", "часов", "час", "часу", "минут",
        "минуту", "промежутке", "промежуток", "времени", "время", "декабря", "января", "февраля", "марта",
        "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "сейчас", "ещё", "еще",
    )

    /** Метка времени «13:43» → минуты от полуночи. */
    private fun minutes(h: Int, m: Int): Int? =
        if (h in 0..23 && m in 0..59) h * 60 + m else null

    private fun dayStart(cal: Calendar): Long {
        val c = cal.clone() as Calendar
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    private fun fmtDay(ms: Long): String {
        val f = java.text.SimpleDateFormat("d MMMM", Locale("ru"))
        return f.format(java.util.Date(ms))
    }

    fun parse(query: String, now: Long = System.currentTimeMillis()): ParsedQuery {
        val q = query.lowercase(Locale("ru")).replace('ё', 'е')
        val cal = Calendar.getInstance()
        cal.timeInMillis = now

        // ---- день
        var dayStartMs: Long? = null
        var dayLabel = ""
        val dateNum = Regex("\\b(\\d{1,2})\\.(\\d{1,2})(?:\\.(\\d{4}))?\\b").find(q)
        val dayMonth = Regex("\\b(\\d{1,2})(?:-?го)?\\s+(январ|феврал|март|апрел|мая|май|июн|июл|август|сентябр|октябр|ноябр|декабр)").find(q)
        if (dateNum != null) {
            val d = dateNum.groupValues[1].toIntOrNull()
            val m = dateNum.groupValues[2].toIntOrNull()
            val y = dateNum.groupValues[3].toIntOrNull() ?: cal.get(Calendar.YEAR)
            // Проверяем не только диапазон чисел, но и существование даты:
            // 31 февраля Calendar молча превратил бы в 3 марта.
            if (d != null && m != null && d in 1..31 && m in 1..12 && isValidDate(y, m - 1, d)) {
                val c = Calendar.getInstance()
                c.set(y, m - 1, d, 0, 0, 0)
                c.set(Calendar.MILLISECOND, 0)
                if (dateNum.groupValues[3].isEmpty() && c.timeInMillis > now) c.add(Calendar.YEAR, -1)
                dayStartMs = c.timeInMillis
                dayLabel = fmtDay(dayStartMs)
            }
        } else if (dayMonth != null) {
            val d = dayMonth.groupValues[1].toIntOrNull()
            val mn = dayMonth.groupValues[2]
            val m = MONTHS.indexOfFirst { mn.startsWith(it) }.let { if (it < 0) MONTH_NUMBERS[mn.take(3)] ?: -1 else it }
            if (d != null && m >= 0 && d in 1..31) {
                val c = Calendar.getInstance()
                c.set(cal.get(Calendar.YEAR), m, d, 0, 0, 0)
                c.set(Calendar.MILLISECOND, 0)
                if (c.timeInMillis > now) c.add(Calendar.YEAR, -1)
                dayStartMs = c.timeInMillis
                dayLabel = fmtDay(dayStartMs)
            }
        } else if (Regex("\\bпозавчера\\b").containsMatchIn(q)) {
            cal.add(Calendar.DAY_OF_YEAR, -2)
            dayStartMs = dayStart(cal)
            dayLabel = "позавчера"
        } else if (Regex("\\bвчера\\b").containsMatchIn(q)) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
            dayStartMs = dayStart(cal)
            dayLabel = "вчера"
        } else if (Regex("\\bсегодня\\b").containsMatchIn(q)) {
            dayStartMs = dayStart(cal)
            dayLabel = "сегодня"
        } else {
            val daysAgo = Regex("\\b(\\d{1,2})\\s*(?:дн[а-я]*|дня)\\s*назад").find(q)?.groupValues?.get(1)?.toIntOrNull()
                ?: NUM_WORDS.entries.firstOrNull { (w, _) -> Regex("\\b$w\\s+дн[а-я]*\\s*назад").containsMatchIn(q) }?.value
            if (daysAgo != null && daysAgo in 0..365) {
                val c = Calendar.getInstance()
                c.timeInMillis = now
                c.add(Calendar.DAY_OF_YEAR, -daysAgo)
                dayStartMs = dayStart(c)
                dayLabel = if (daysAgo == 0) "сегодня" else if (daysAgo == 1) "вчера" else "$daysAgo дн. назад"
            } else {
                val dow = DOW.entries.firstOrNull { (w, _) -> Regex("\\b$w\\b").containsMatchIn(q) }?.value
                if (dow != null) {
                    val c = Calendar.getInstance()
                    c.timeInMillis = now
                    // Сколько дней назад был этот день недели.
                    // diff == 0 — сегодня, и это НЕ повод уходить на прошлую неделю.
                    // Раньше условие `diff <= 0` отнимало 7 дней, и запрос «воскресенье»
                    // в воскресенье показывал прошлую неделю вместо сегодняшнего дня.
                    var diff = c.get(Calendar.DAY_OF_WEEK) - dow
                    if (diff < 0) diff += 7
                    c.add(Calendar.DAY_OF_YEAR, -diff)
                    dayStartMs = dayStart(c)
                    dayLabel = fmtDay(dayStartMs)
                }
            }
        }

        // ---- время: «с 13:43 до 14:00», «13:43-14:00», «в 14:30»
        val times = TIME.findAll(q).mapNotNull { m ->
            val h = m.groupValues[1].toIntOrNull()
            val min = m.groupValues[2].toIntOrNull()
            if (h == null || min == null) null else minutes(h, min)
        }.toList()
        val dashRange = Regex("(\\d{1,2})[:.](\\d{2})\\s*[-–—]\\s*(\\d{1,2})[:.](\\d{2})").find(q)
        var timeFrom: Int? = null
        var timeTo: Int? = null
        if (dashRange != null) {
            timeFrom = minutes(dashRange.groupValues[1].toIntOrNull() ?: -1, dashRange.groupValues[2].toIntOrNull() ?: -1)
            timeTo = minutes(dashRange.groupValues[3].toIntOrNull() ?: -1, dashRange.groupValues[4].toIntOrNull() ?: -1)
        } else if (times.size >= 2) {
            timeFrom = times[0]
            timeTo = times[1]
        } else if (times.size == 1) {
            timeFrom = times[0]
            timeTo = times[0]
        }

        val baseDay = dayStartMs ?: if (timeFrom != null) dayStart(cal).let {
            // время без даты: сегодня, а если ещё не наступило — за прошлый раз
            val today = cal.clone() as Calendar
            val nowMin = today.get(Calendar.HOUR_OF_DAY) * 60 + today.get(Calendar.MINUTE)
            if (it == dayStart(cal) && (timeTo ?: timeFrom!!) > nowMin) {
                val c = cal.clone() as Calendar
                c.add(Calendar.DAY_OF_YEAR, -1)
                dayStart(c)
            } else it
        } else null

        var fromMs: Long? = null
        var toMs: Long? = null
        var label = ""
        if (baseDay != null) {
            val rangeOfDay = 86_400_000L
            when {
                timeFrom != null && timeTo != null -> {
                    var a = baseDay + timeFrom * 60_000L
                    var b = baseDay + timeTo * 60_000L
                    if (timeTo < timeFrom) b += rangeOfDay // через полночь
                    fromMs = a - 60_000L
                    toMs = b + 60_000L
                    label = if (timeFrom == timeTo) {
                        "${fmtDay(baseDay)}, ${hhmm(timeFrom)}"
                    } else {
                        "${fmtDay(baseDay)}, ${hhmm(timeFrom)}–${hhmm(timeTo)}"
                    }
                }
                dayStartMs != null -> {
                    fromMs = dayStartMs
                    toMs = dayStartMs + rangeOfDay - 1
                    label = if (dayLabel.isNotEmpty() && dayLabel !in listOf("вчера", "позавчера", "сегодня")) {
                        "$dayLabel"
                    } else {
                        "$dayLabel, ${fmtDay(dayStartMs)}"
                    }
                }
            }
        }

        // ---- слова
        // В слова попадают только осмысленные слова запроса: без даты, времени, предлогов и слов-заполнителей.
        val words = Regex("[\\p{L}]+").findAll(q).map { it.value }
            .filter { w ->
                w.length >= 3 && w !in STOP && MONTHS.none { w.startsWith(it) } &&
                    NUM_WORDS.keys.none { w == it || w == it + "а" || w == it + "я" } &&
                    DOW.keys.none { w.startsWith(it) }
            }
            .map { w -> if (w.length > 4) w.trimEnd('а', 'я', 'ы', 'и', 'у', 'ю', 'е', 'о') else w }
            .toList()
            .distinct()

        return ParsedQuery(
            words = words,
            fromMs = fromMs,
            toMs = toMs,
            rangeLabel = label,
            hasRange = fromMs != null,
        )
    }

    /** Обратное преобразование: «4 декабря с 13:43 до 14:00» из миллисекунд. */
    /** Существует ли такая дата в календаре (29 февраля только в високосный год и т. п.). */
    private fun isValidDate(year: Int, month0: Int, day: Int): Boolean {
        val c = java.util.GregorianCalendar(year, month0, day)
        return c.get(Calendar.YEAR) == year &&
            c.get(Calendar.MONTH) == month0 &&
            c.get(Calendar.DAY_OF_MONTH) == day
    }

    fun formatRange(fromMs: Long, toMs: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = fromMs }
        val f = java.text.SimpleDateFormat("d MMMM", java.util.Locale.forLanguageTag("ru"))
        val day = f.format(java.util.Date(fromMs))
        fun hm(ms: Long): String {
            val k = Calendar.getInstance().apply { timeInMillis = ms }
            return "%02d:%02d".format(k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE))
        }
        val startMin = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val endC = Calendar.getInstance().apply { timeInMillis = toMs }
        val endMin = endC.get(Calendar.HOUR_OF_DAY) * 60 + endC.get(Calendar.MINUTE)
        return "$day с ${hm(fromMs)} до ${hm(toMs)}"
    }

    private fun hhmm(min: Int): String = "%02d:%02d".format(min / 60 % 24, min % 60)
}
