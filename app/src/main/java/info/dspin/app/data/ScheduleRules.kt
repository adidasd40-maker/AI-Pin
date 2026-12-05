package info.dspin.app.data

/** Чистая логика расписания (без Android) — чтобы её можно было проверить в тестах. */
data class ScheduleRules(
    val enabled: Boolean,
    val weekdayOn: Boolean,
    val weekdayStart: Int,
    val weekdayEnd: Int,
    val weekendOn: Boolean,
    val weekendStart: Int,
    val weekendEnd: Int,
) {
    fun allows(now: Long = System.currentTimeMillis()): Boolean {
        if (!enabled) return true
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = now
        val dow = cal.get(java.util.Calendar.DAY_OF_WEEK)
        val weekend = dow == java.util.Calendar.SATURDAY || dow == java.util.Calendar.SUNDAY
        val on = if (weekend) weekendOn else weekdayOn
        if (!on) return false
        val start = if (weekend) weekendStart else weekdayStart
        val end = if (weekend) weekendEnd else weekdayEnd
        val minutes = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        return when {
            start == end -> false
            start < end -> minutes in start until end
            else -> minutes >= start || minutes < end
        }
    }
}
