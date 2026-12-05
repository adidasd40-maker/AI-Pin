package info.dspin.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "segments", indices = [Index("status"), Index("startMs")])
data class SegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMs: Long,
    val endMs: Long,
    val displayStart: Long,
    val displayEnd: Long,
    val filePath: String,
    val bytes: Long = 0,
    val transcript: String = "",
    val status: Int = SegmentStatus.PENDING.db,
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0,
    val lastError: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val manual: Boolean = false,
    /** Текст расшифрован локальной офлайн-моделью (GigaAM), а не DeepSeek. */
    val local: Boolean = false,
) {
    fun toRecord() = SegmentRecord(
        id = id,
        startMs = startMs,
        endMs = endMs,
        displayStart = displayStart,
        displayEnd = displayEnd,
        filePath = filePath,
        bytes = bytes,
        transcript = transcript,
        status = SegmentStatus.fromDb(status),
        attempts = attempts,
        nextAttemptAt = nextAttemptAt,
        lastError = lastError,
        createdAt = createdAt,
        manual = manual,
    )
}

@Entity(tableName = "meetings", indices = [Index("day")])
data class MeetingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val day: Long,
    val title: String = "",
    val summary: String = "",
    val topics: String = "",
    val decisions: String = "",
    val tasks: String = "",
    val questions: String = "",
    val quotes: String = "",
    val startsAt: Long,
    val endsAt: Long,
    val analyzedAt: Long = 0,
    val dirty: Boolean = true,
) {
    fun toRow() = MeetingRow(
        id = id,
        day = day,
        title = title,
        summary = summary,
        topics = topics,
        decisions = decisions,
        tasks = tasks,
        questions = questions,
        quotes = quotes,
        startsAt = startsAt,
        endsAt = endsAt,
        analyzedAt = analyzedAt,
        dirty = dirty,
    )
}

@Entity(tableName = "memory_items", indices = [Index("day"), Index("refStart"), Index("done")])
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val content: String,
    val context: String = "",
    val person: String = "",
    val day: Long,
    val refStart: Long,
    val refEnd: Long,
    val refFile: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val done: Boolean = false,
)

@Entity(tableName = "chat_messages")
data class ChatEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
)

data class DayCount(val day: Long, val count: Int)

/** Сегмент вместе с названием встречи (для лент и модели). */
data class SegmentRow(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val displayStart: Long,
    val displayEnd: Long,
    val transcript: String,
    val status: Int,
    val manual: Boolean,
    /** Расшифровано офлайн-моделью на телефоне. */
    val local: Boolean,
    val meetingId: Long?,
    val meetingTitle: String?,
)

data class MeetingWithStats(
    val id: Long,
    val day: Long,
    val title: String,
    val summary: String,
    val startsAt: Long,
    val endsAt: Long,
    val dirty: Boolean,
    val segCount: Int,
)

@Dao
interface SegmentDao {
    @Insert
    suspend fun insert(e: SegmentEntity): Long

    @Update
    suspend fun update(e: SegmentEntity)

    @Query("SELECT * FROM segments WHERE id = :id")
    suspend fun byId(id: Long): SegmentEntity?

    @Query("SELECT * FROM segments WHERE status IN (0, 1) AND nextAttemptAt <= :now ORDER BY startMs LIMIT 1")
    suspend fun nextToProcess(now: Long): SegmentEntity?

    /** Сколько фраз ждёт расшифровки — нужно, чтобы не гасить сервис раньше времени. */
    @Query("SELECT COUNT(*) FROM segments WHERE status IN (0, 1)")
    suspend fun pendingCount(): Int

    @Query("SELECT * FROM segments WHERE status IN (0, 1, 4) ORDER BY startMs")
    suspend fun pendingList(): List<SegmentEntity>

    @Query("SELECT * FROM segments ORDER BY startMs DESC")
    fun observeAll(): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM segments WHERE startMs >= :from AND startMs <= :to ORDER BY startMs")
    suspend fun range(from: Long, to: Long): List<SegmentEntity>

    @Query("SELECT * FROM segments WHERE startMs >= :from AND startMs <= :to ORDER BY startMs")
    fun observeRange(from: Long, to: Long): Flow<List<SegmentEntity>>

    @Query(
        "SELECT s.id AS id, s.startMs AS startMs, s.endMs AS endMs, s.displayStart AS displayStart, s.displayEnd AS displayEnd, " +
            "s.transcript AS transcript, s.status AS status, s.manual AS manual, s.local AS local, " +
            "m.id AS meetingId, m.title AS meetingTitle " +
            "FROM segments s LEFT JOIN meetings m ON m.startsAt < s.endMs AND m.endsAt > s.startMs " +
            "WHERE s.startMs >= :from AND s.startMs <= :to AND s.transcript != '' ORDER BY s.startMs",
    )
    fun observeRows(from: Long, to: Long): Flow<List<SegmentRow>>

    /** Сегменты, у которых ещё нет памяти/выводов (используется для "крышки дня"). */
    @Query("SELECT * FROM segments WHERE startMs >= :from AND startMs <= :to AND transcript != '' ORDER BY startMs")
    suspend fun transcriptRange(from: Long, to: Long): List<SegmentEntity>

    @Query("SELECT * FROM segments WHERE startMs < :before AND filePath != '' ORDER BY startMs DESC")
    suspend fun olderWithFile(before: Long): List<SegmentEntity>

    @Query("UPDATE segments SET filePath = '', bytes = 0 WHERE startMs < :from")
    suspend fun clearFilesBefore(from: Long): Int

    @Query("SELECT COUNT(*) FROM segments WHERE startMs >= :from AND startMs <= :to")
    fun observeCount(from: Long, to: Long): Flow<Int>

    @Query("SELECT substr(startMs / 1000, 1, 8) AS day, COUNT(*) AS count FROM segments WHERE startMs >= :from AND startMs <= :to GROUP BY substr(startMs / 1000, 1, 8)")
    suspend fun countsSince(from: Long, to: Long): List<DayCount>

    @Query("SELECT COALESCE(SUM(bytes), 0) FROM segments WHERE filePath != ''")
    fun observeTotalBytes(): Flow<Long>

    @Query("SELECT COALESCE(SUM(displayEnd - displayStart), 0) FROM segments WHERE startMs >= :from AND startMs <= :to AND status IN (2, 3, 4)")
    suspend fun heardMs(from: Long, to: Long): Long

    @Query("SELECT COALESCE(SUM(endMs - startMs), 0) FROM segments WHERE startMs >= :from AND startMs <= :to")
    suspend fun audioMs(from: Long, to: Long): Long

    @Query("DELETE FROM segments WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM segments")
    suspend fun deleteAll()

    @Query("SELECT COALESCE(SUM(displayEnd - displayStart), 0) FROM segments WHERE startMs >= :from AND startMs <= :to")
    fun observeHeardMs(from: Long, to: Long): Flow<Long>

    @Query("SELECT * FROM segments WHERE id = :id")
    fun observeById(id: Long): Flow<SegmentEntity?>

    @Query("SELECT COUNT(*) FROM segments WHERE status = 0")
    fun observePending(): Flow<Int>

    @Query("SELECT COUNT(*) FROM segments WHERE status = 1")
    fun observeTranscribing(): Flow<Int>

    @Query("SELECT COUNT(*) FROM segments WHERE status = 4")
    fun observeErrors(): Flow<Int>
}

@Dao
interface MeetingDao {
    @Insert
    suspend fun insert(e: MeetingEntity): Long

    @Update
    suspend fun update(e: MeetingEntity)

    @Query("SELECT * FROM meetings WHERE id = :id")
    suspend fun byId(id: Long): MeetingEntity?

    @Query("SELECT * FROM meetings WHERE id = :id")
    fun observeById(id: Long): Flow<MeetingEntity?>

    @Query("SELECT * FROM meetings ORDER BY startsAt DESC")
    fun observeAll(): Flow<List<MeetingEntity>>

    @Query("SELECT * FROM meetings WHERE startsAt <= :t AND endsAt >= :t LIMIT 1")
    suspend fun containing(t: Long): MeetingEntity?

    @Query("SELECT * FROM meetings WHERE id != :id AND startsAt <= :t AND endsAt >= :t LIMIT 1")
    suspend fun containingOther(t: Long, id: Long): MeetingEntity?

    /** Встречи, в которые попадает диапазон. */
    @Query("SELECT * FROM meetings WHERE startsAt < :end AND endsAt > :start")
    suspend fun overlapping(start: Long, end: Long): List<MeetingEntity>

    /** Ближайшая встреча, закончившаяся до момента t (для продолжения разговора). */
    @Query("SELECT * FROM meetings WHERE endsAt <= :t AND endsAt > :sinceT ORDER BY endsAt DESC LIMIT 1")
    suspend fun lastEndingBefore(t: Long, sinceT: Long): MeetingEntity?

    @Query("SELECT * FROM meetings WHERE dirty = 1 AND endsAt < :before ORDER BY startsAt LIMIT 3")
    suspend fun dirtyBefore(before: Long): List<MeetingEntity>

    @Query("SELECT MIN(startsAt) FROM meetings WHERE endsAt >= :t")
    suspend fun nextStart(t: Long): Long?

    @Query("SELECT * FROM meetings WHERE startsAt < :end AND endsAt > :start ORDER BY startsAt")
    fun observeOverlapping(start: Long, end: Long): Flow<List<MeetingEntity>>

    @Query("SELECT m.id AS id, m.day AS day, m.title AS title, m.summary AS summary, m.startsAt AS startsAt, m.endsAt AS endsAt, m.dirty AS dirty, (SELECT COUNT(*) FROM segments s WHERE s.startMs < m.endsAt AND s.endMs > m.startsAt) AS segCount FROM meetings m ORDER BY m.startsAt DESC")
    fun observeWithStats(): Flow<List<MeetingWithStats>>

    @Query("DELETE FROM meetings WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM meetings")
    suspend fun deleteAll()
}

@Dao
interface MemoryDao {
    @Insert
    suspend fun insert(e: MemoryEntity): Long

    @Update
    suspend fun update(e: MemoryEntity)

    @Query("SELECT * FROM memory_items ORDER BY day DESC, refStart DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memory_items ORDER BY day DESC, refStart DESC")
    suspend fun all(): List<MemoryEntity>

    @Query("SELECT * FROM memory_items WHERE day >= :from ORDER BY refStart DESC")
    suspend fun since(from: Long): List<MemoryEntity>

    @Query("UPDATE memory_items SET done = :done WHERE id = :id")
    suspend fun setDone(id: Long, done: Boolean)

    @Query("SELECT id FROM memory_items WHERE refStart >= :from AND refStart <= :to")
    suspend fun idsInRange(from: Long, to: Long): List<Long>

    @Query("DELETE FROM memory_items WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM memory_items")
    suspend fun deleteAll()
}

@Dao
interface ChatDao {
    @Insert
    suspend fun insert(e: ChatEntity): Long

    @Query("SELECT * FROM chat_messages ORDER BY id")
    fun observeAll(): Flow<List<ChatEntity>>

    @Query("SELECT * FROM chat_messages ORDER BY id DESC LIMIT :n")
    suspend fun last(n: Int): List<ChatEntity>

    @Query("DELETE FROM chat_messages")
    suspend fun clear()
}

@Database(
    entities = [
        SegmentEntity::class,
        MeetingEntity::class,
        MemoryEntity::class,
        ChatEntity::class,
        SpeakerEntity::class,
        SpeakerClusterEntity::class,
        ReminderEntity::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class AppDb : RoomDatabase() {
    abstract fun segments(): SegmentDao
    abstract fun meetings(): MeetingDao
    abstract fun memory(): MemoryDao
    abstract fun chat(): ChatDao
    abstract fun speakers(): SpeakerDao

    abstract fun reminders(): ReminderDao

    companion object {
        @Volatile
        private var inst: AppDb? = null

        /**
         * ВАЖНО: автоматическое удаление базы при несовместимой миграции УБРАНО.
         * Приложение хранит месяцы личных записей — потеря их при обновлении недопустима.
         * Если миграции не хватает, Room выбросит IllegalStateException, и это будет видно
         * в логах, а не приведёт к молчаливой потере данных.
         */

        /** v4 → v5: у голоса появился пол. Данные не трогаем, только добавляем колонку. */
        private val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE speakers ADD COLUMN gender TEXT NOT NULL DEFAULT ''")
            }
        }

        /** Забыть открытую базу: нужно после подмены файла при восстановлении копии. */
        fun forget() {
            synchronized(this) { inst = null }
        }

        fun get(context: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(context.applicationContext, AppDb::class.java, "dspin.db")
                .addMigrations(MIGRATION_4_5)
                .build()
                .also { inst = it }
        }
    }
}
