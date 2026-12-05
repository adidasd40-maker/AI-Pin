package info.dspin.app.reminders

import java.util.Calendar
import java.util.Locale

/**
 * Разбор команды «Пин, напомни 18:29 купить молоко» и «напомни 15 марта в 16:37 поздравить друга».
 *
 * Работает без сети: понимает время (18:29, «в половине седьмого»), дату
 * (сегодня, завтра, 15 марта, 15.03, в пятницу) и во сколько напомнить заранее
 * («за полчаса», «за 2 часа», «за день»).
 */
data class ReminderCommand(
    /** Текст напоминания: «купить молоко». */
    val text: String,
    /** Когда нужно действие (миллисекунды). */
    val dueAt: Long,
    /** Когда показать уведомление (dueAt минус «заранее»). */
    val notifyAt: Long,
    /** Человеческое описание для интерфейса: «сегодня, 18:29». */
    val whenLabel: String,
    /** За сколько минут до действия напомнить. */
    val leadMinutes: Int,
)

object ReminderParser {

    private val MONTHS = listOf(
        "январ", "феврал", "март", "апрел", "мая", "июня", "июля", "августа", "сентября",
        "октября", "ноября", "декабря",
    )
    private val MONTH_MAP = mapOf(
        "янв" to 0, "фев" to 1, "мар" to 2, "апр" to 3, "май" to 4, "мая" to 4, "июн" to 5,
        "июл" to 6, "авг" to 7, "сен" to 8, "окт" to 9, "ноя" to 10, "дек" to 11,
    )
    private val DAY_WORDS = mapOf(
        "понедельник" to Calendar.MONDAY, "вторник" to Calendar.TUESDAY, "среду" to Calendar.WEDNESDAY,
        "сред" to Calendar.WEDNESDAY, "четверг" to Calendar.THURSDAY, "пятницу" to Calendar.FRIDAY,
        "пятниц" to Calendar.FRIDAY, "субботу" to Calendar.SATURDAY, "суббот" to Calendar.SATURDAY,
        "воскресенье" to Calendar.SUNDAY, "воскресен" to Calendar.SUNDAY,
    )

    /** Ключевые слова, после которых реплика считается обращением к приложению. */
    private val WAKE = Regex("\\b(пин|пинн|пиин)\\b", RegexOption.IGNORE_CASE)
        // Внимание: \b в Java «не видит» кириллицу, поэтому границы слов заданы явно через группы.
    /** «Запомни / запиши / сохрани» — тоже просьба что-то не забыть. */
    private val REMEMBER = Regex("(?:^|[^а-яё])(запомни|запомните|запиши|запишите|сохрани|сохраните|не забудь|не забудьте)(?:[^а-яё]|$)", RegexOption.IGNORE_CASE)

    private val REMIND = Regex("(?:^|[^а-яё])(напомни|напомнить|напомните|напоминание|не забыть)(?:[^а-яё]|$)", RegexOption.IGNORE_CASE)

    /**
     * Похоже ли на просьбу напомнить. Кроме прямого «напомни» понимаем просьбы вида
     * «запомни, что мне нужно 23 декабря в 12:30 записаться к врачу» — там есть дата,
     * время и слово «запомни», то есть человек явно просит запомнить событие.
     */
    fun looksLikeCommand(text: String): Boolean {
        if (REMIND.containsMatchIn(text)) return true
        val lower = text.lowercase(Locale.forLanguageTag("ru"))
        val wantsRemember = REMEMBER.containsMatchIn(lower)
        if (!wantsRemember) return false
        val hasDate = Regex("\\d{1,2}\\s*(январ|феврал|март|апрел|мая|июня|июля|августа|сентября|октября|ноября|декабря)").containsMatchIn(lower) ||
            Regex("\\b\\d{1,2}\\.\\d{1,2}").containsMatchIn(lower) ||
            Regex("\\b(сегодня|завтра|послезавтра)\\b").containsMatchIn(lower)
        val hasTime = Regex("\\d{1,2}[:.]\\d{2}").containsMatchIn(lower)
        return hasDate && hasTime
    }

    /** Разбирает команду; null — если не понял ни текст, ни время. */
    fun parse(raw: String, now: Long = System.currentTimeMillis()): ReminderCommand? {
        val src = raw.lowercase(Locale.forLanguageTag("ru")).replace('ё', 'е')
        // Условие «это просьба напомнить» уже проверил looksLikeCommand (включая «запомни … дата … время»).
        // Здесь только убеждаемся, что есть хоть одно слово-просьба, иначе это обычная речь.
        if (!REMIND.containsMatchIn(src) && !REMEMBER.containsMatchIn(src)) return null

        // «за полчаса», «за 2 часа», «за день», «за 15 минут»
        var lead = 0
        Regex("за\\s+(\\d+)\\s*(минут|час|дн|мин)").find(src)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: 0
            lead = when {
                m.groupValues[2].startsWith("минут") || m.groupValues[2] == "мин" -> n
                m.groupValues[2].startsWith("час") -> n * 60
                else -> n * 24 * 60
            }
        }
        if (Regex("за\\s+полчаса").containsMatchIn(src)) lead = 30
        if (Regex("за\\s+час").containsMatchIn(src)) lead = 60
        if (Regex("за\\s+день").containsMatchIn(src)) lead = 24 * 60

        // «15 марта» — это дата, а не время: вырезаем её заранее, иначе 15 попадёт в часы.
        val dayMonthFirst = Regex("(\\d{1,2})\\s+(январ|феврал|март|апрел|мая|июня|июля|августа|сентября|октября|ноября|декабря)").find(src)
        val srcForTime = if (dayMonthFirst != null) src.replace(dayMonthFirst.value, " ") else src

        // Время: 18:29 / 18.29, «в 18 часов 29 минут», «в 7 утра/вечера»
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        var hour: Int? = null
        var minute: Int? = null
        Regex("(\\d{1,2})[:.](\\d{2})").find(srcForTime)?.let {
            hour = it.groupValues[1].toIntOrNull()
            minute = it.groupValues[2].toIntOrNull()
        }
        if (hour == null) {
            Regex("в\\s+(\\d{1,2})\\s*(?:часов|часа|ч)\\s*(?:(\\d{1,2})\\s*(?:минут|мин))?").find(srcForTime)?.let {
                hour = it.groupValues[1].toIntOrNull()
                minute = it.groupValues[2].toIntOrNull() ?: 0
            }
        }
        if (hour == null) {
            Regex("в\\s+(\\d{1,2})\\s*(утра|дня|вечера|ночи)").find(srcForTime)?.let {
                var h = it.groupValues[1].toIntOrNull() ?: return@let
                when (it.groupValues[2]) {
                    "вечера", "дня" -> if (h < 12) h += 12
                    "ночи" -> if (h == 12) h = 0
                }
                hour = h
                minute = 0
            }
        }
        if (hour == null) return null
        if (hour !in 0..23 || (minute ?: 0) !in 0..59) return null

        // Дата
        val dayStart: Long
        val label: String
        val explicitDay = Regex("\\b(\\d{1,2})\\s+(январ|феврал|март|апрел|мая|июня|июля|августа|сентября|октября|ноября|декабря)").find(src)
        val numDate = Regex("\\b(\\d{1,2})\\.(\\d{1,2})(?:\\.(\\d{4}))?").find(src)
        val c = Calendar.getInstance()
        when {
            explicitDay != null -> {
                val d = explicitDay.groupValues[1].toInt()
                val m = MONTHS.indexOfFirst { explicitDay.groupValues[2].startsWith(it) }
                c.timeInMillis = now
                c.set(Calendar.MONTH, if (m >= 0) m else 0)
                c.set(Calendar.DAY_OF_MONTH, d)
                c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0)
                c.set(Calendar.MILLISECOND, 0)
                if (c.timeInMillis < startOfDay(now)) c.add(Calendar.YEAR, 1)
                dayStart = c.timeInMillis
                label = "%d %s".format(d, monthName(if (m >= 0) m else 0))
            }
            numDate != null && hour != null -> {
                val d = numDate.groupValues[1].toIntOrNull() ?: 1
                val m = numDate.groupValues[2].toIntOrNull() ?: 1
                c.timeInMillis = now
                c.set(Calendar.MONTH, m - 1)
                c.set(Calendar.DAY_OF_MONTH, d)
                c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0)
                c.set(Calendar.MILLISECOND, 0)
                if (c.timeInMillis < startOfDay(now)) c.add(Calendar.YEAR, 1)
                dayStart = c.timeInMillis
                label = "%d %s".format(d, monthName(m - 1))
            }
            Regex("\\bпослезавтра\\b").containsMatchIn(src) -> {
                c.timeInMillis = now; c.add(Calendar.DAY_OF_YEAR, 2); dayStart = startOfDay(c.timeInMillis); label = "послезавтра"
            }
            Regex("\\bзавтра\\b").containsMatchIn(src) -> {
                c.timeInMillis = now; c.add(Calendar.DAY_OF_YEAR, 1); dayStart = startOfDay(c.timeInMillis); label = "завтра"
            }
            else -> {
                val dow = DAY_WORDS.entries.firstOrNull { (w, _) -> Regex("\\bв\\s+" + w).containsMatchIn(src) }?.value
                if (dow != null) {
                    val t = Calendar.getInstance()
                    t.timeInMillis = now
                    var diff = (dow - t.get(Calendar.DAY_OF_WEEK) + 7) % 7
                    if (diff == 0) diff = 7
                    t.add(Calendar.DAY_OF_YEAR, diff)
                    dayStart = startOfDay(t.timeInMillis)
                    label = "в " + dowName(dow)
                } else {
                    // Время «в 18:29»: если уже прошло сегодня — переносим на завтра.
                    val today = Calendar.getInstance().apply {
                        timeInMillis = startOfDay(now)
                        set(Calendar.HOUR_OF_DAY, hour!!)
                        set(Calendar.MINUTE, minute ?: 0)
                    }
                    dayStart = if (today.timeInMillis <= now) startOfDay(now) + 86_400_000L else startOfDay(now)
                    label = if (dayStart != startOfDay(now)) "завтра" else "сегодня"
                }
            }
        }

        val due = Calendar.getInstance().apply {
            timeInMillis = dayStart
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute ?: 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        // Текст: убираем обращение и служебные слова.
        val text = cleanText(raw)
        if (text.isBlank()) return null

        // Если дата/время в прошлом (например, сказали 18:29 в 19:00) — не ставим в прошлое.
        val finalDue = if (due <= now && dayStart == startOfDay(now)) due + 86_400_000L else due
        val notify = (finalDue - lead * 60_000L).let { if (it <= now) maxOf(now + 60_000L, finalDue - 60_000L) else it }
        return ReminderCommand(
            text = text,
            dueAt = finalDue,
            notifyAt = notify,
            whenLabel = "$label, %02d:%02d".format(hour, minute ?: 0),
            leadMinutes = lead,
        )
    }

    private fun cleanText(raw: String): String {
        var t = raw
        t = WAKE.replace(t, " ")
        t = REMIND.replace(t, " ")
        t = t.replace(Regex("\\b(пожалуйста|пж|плиз)\\b", RegexOption.IGNORE_CASE), " ")
        // «18:29», «15 марта в 16:37», «за полчаса» — из текста убираем: это служебные части.
        t = t.replace(Regex("\\d{1,2}[:.]\\d{2}"), " ")
        // «15 марта» — целиком вместе с числом (иначе в тексте остаётся «15»).
        t = t.replace(Regex("\\d{1,2}\\s+(январ|феврал|март|апрел|мая|июня|июля|августа|сентября|октября|ноября|декабря)\\p{L}*", RegexOption.IGNORE_CASE), " ")
        t = t.replace(Regex("\\b\\d{1,2}\\.\\d{1,2}(?:\\.\\d{4})?\\b"), " ")
        t = t.replace(Regex("\\b(январ|феврал|март|апрел|мая|июня|июля|августа|сентября|октября|ноября|декабря)\\p{L}*", RegexOption.IGNORE_CASE), " ")
        t = t.replace(Regex("\\b(сегодня|завтра|послезавтра|утра|вечера|дня|ночи)\\b", RegexOption.IGNORE_CASE), " ")
        t = t.replace(Regex("\\bв\\s+(понедельник|вторник|сред\\p{L}*|четверг|пятниц\\p{L}*|суббот\\p{L}*|воскресен\\p{L}*)", RegexOption.IGNORE_CASE), " ")
        t = t.replace(Regex("за\\s+(полчаса|час\\p{L}*|\\d+\\s*\\p{L}*)"), " ")
        t = t.replace(Regex("\\b(напомни|напомнить|напомните|напоминание)\\p{L}*", RegexOption.IGNORE_CASE), " ")
        // «запомни, что мне нужно … записаться к ЛОР» → «Записаться к ЛОР»
        t = t.replace(Regex("\\b(запомни|запомните|запиши|запишите|сохрани|сохраните)\\p{L}*", RegexOption.IGNORE_CASE), " ")
        t = t.replace(Regex("^[\\s,]*(что|чтобы|как)?\\s*(мне|нам)?\\s*(нужно|надо|необходимо)?\\s*", RegexOption.IGNORE_CASE), "")
        t = t.replace(Regex("^(ть|ть чтобы|что|чтобы)\\b", RegexOption.IGNORE_CASE), " ")
        // Время уже вырезано, но могли остаться одиночные предлоги: «в 20:15» → «в».
        t = t.replace(Regex("(^|\\s)(в|на|до|с|по)\\s", RegexOption.IGNORE_CASE), " ")
        // «к» не вырезаем: «записаться к ЛОР» — важная часть смысла.
        t = t.replace(Regex("\\s+"), " ").trim(' ', ',', '.', '—', '-', ':')
        return t.replaceFirstChar { it.uppercase() }.take(300)
    }

    private fun startOfDay(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    private fun monthName(index: Int): String = listOf(
        "января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря",
    ).getOrElse(index) { "" }

    private fun dowName(dow: Int): String = when (dow) {
        Calendar.MONDAY -> "понедельник"
        Calendar.TUESDAY -> "вторник"
        Calendar.WEDNESDAY -> "среду"
        Calendar.THURSDAY -> "четверг"
        Calendar.FRIDAY -> "пятницу"
        Calendar.SATURDAY -> "субботу"
        else -> "воскресенье"
    }
}
