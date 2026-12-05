package info.dspin.app.data

/** Одна непрерывная речь, сохраняемая как отдельный аудиофайл и отдельная запись.
 *  displayStart / displayEnd хранят длительность с "хвостами" тишины, как её показываем в интерфейсе,
 *  startMs / endMs — точные границы речи внутри файла. */
data class SegmentRecord(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val displayStart: Long,
    val displayEnd: Long,
    val filePath: String,
    val bytes: Long,
    val transcript: String,
    val status: SegmentStatus,
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0,
    val lastError: String = "",
    val createdAt: Long = 0,
    /** Чтение "от руки" — фрагмент записанно отчётливо, вне общего потока дня. */
    val manual: Boolean = false,
)

enum class SegmentStatus(val db: Int) {
    /** Ждёт отправки в распознавание. */
    PENDING(0),

    /** Отправлено в DeepSeek, ждём ответа. */
    TRANSCRIBING(1),

    /** Расшифровка готова. */
    DONE(2),

    /** Сегмент короткий или без речи — не отправлялся. */
    SKIPPED(3),

    /** Не удалось после всех попыток. */
    ERROR(4),
    ;

    companion object {
        fun fromDb(v: Int) = entries.firstOrNull { it.db == v } ?: PENDING
    }
}

data class MeetingRow(
    val id: Long,
    val day: Long,
    val title: String,
    val summary: String,
    val topics: String,
    val decisions: String,
    val tasks: String,
    val questions: String,
    val quotes: String,
    val startsAt: Long,
    val endsAt: Long,
    val analyzedAt: Long,
    val dirty: Boolean,
)

data class MemoryItem(
    val id: Long,
    val kind: MemoryKind,
    val content: String,
    val context: String,
    val person: String,
    val day: Long,
    val refStart: Long,
    val refEnd: Long,
    val refFile: String,
    val createdAt: Long,
    val done: Boolean,
)

enum class MemoryKind(val db: String) {
    TASK("task"),
    PROMISE("promise"),
    REQUEST("request"),
    FACT("fact"),
    IDEA("idea"),
    ;

    companion object {
        fun fromDb(v: String) = entries.firstOrNull { it.db == v } ?: FACT
    }
}

data class ChatMsg(
    val id: Long,
    val role: String,
    val content: String,
    val createdAt: Long,
)
