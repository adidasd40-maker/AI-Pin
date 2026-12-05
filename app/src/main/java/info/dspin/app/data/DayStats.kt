package info.dspin.app.data

/** Итоги дня: используется на главном экране и в крышке дня. */
data class DayStats(
    val day: Long,
    val speechMs: Long = 0,
    val heardMs: Long = 0,
    val segCount: Int = 0,
    val firstAt: Long? = null,
    val lastAt: Long? = null,
    val taskCount: Int = 0,
    val promiseCount: Int = 0,
    val openTaskCount: Int = 0,
    val pendingCount: Int = 0,
    val transcribingCount: Int = 0,
    val errorCount: Int = 0,
    val chatCount: Int = 0,
) {
    val coverage: Float get() = if (heardMs <= 0) 0f else (speechMs.toFloat() / heardMs).coerceIn(0f, 1f)
}
