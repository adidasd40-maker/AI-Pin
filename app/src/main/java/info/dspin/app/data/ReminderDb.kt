package info.dspin.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Напоминание, созданное голосом («Пин, напомни в 18:29 купить молоко»)
 * или вручную на экране напоминаний.
 */
@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Что нужно сделать: «Купить молоко». */
    val text: String,
    /** Когда действие (мс). */
    val dueAt: Long,
    /** Когда показать уведомление (мс). */
    val notifyAt: Long,
    /** За сколько минут до действия напомнить (0 — в момент действия). */
    val leadMinutes: Int = 0,
    /** Уже показали уведомление. */
    val notified: Boolean = false,
    /** Сделано (убрано из списка активных). */
    val done: Boolean = false,
    /** Откуда взялось: voice — из речи, manual — добавлено вручную. */
    val source: String = "voice",
    /** Реплика, из которой разобрали напоминание. */
    val refStart: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface ReminderDao {
    @Insert
    suspend fun insert(e: ReminderEntity): Long

    @Query("UPDATE reminders SET done = :done WHERE id = :id")
    suspend fun setDone(id: Long, done: Boolean)

    @Query("UPDATE reminders SET notified = 1 WHERE id = :id")
    suspend fun markNotified(id: Long)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM reminders WHERE done = 0 ORDER BY dueAt")
    fun observeActive(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders")
    suspend fun all(): List<ReminderEntity>

    @Query("DELETE FROM reminders")
    suspend fun deleteAll()

    @Query("SELECT * FROM reminders ORDER BY dueAt DESC LIMIT 200")
    fun observeAll(): Flow<List<ReminderEntity>>

    /** Что пора показать: время пришло, ещё не показывали и не сделано. */
    @Query("SELECT * FROM reminders WHERE notified = 0 AND done = 0 AND notifyAt <= :now ORDER BY notifyAt")
    suspend fun due(now: Long): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE done = 0 AND dueAt >= :now ORDER BY dueAt LIMIT 1")
    suspend fun nextUpcoming(now: Long): ReminderEntity?

    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun byId(id: Long): ReminderEntity?

    /** Все незавершённые напоминания — для восстановления будильников после перезагрузки. */
    @Query("SELECT * FROM reminders WHERE done = 0 ORDER BY dueAt")
    suspend fun active(): List<ReminderEntity>

    @Query("SELECT COUNT(*) FROM reminders WHERE done = 0")
    suspend fun activeCount(): Int
}
