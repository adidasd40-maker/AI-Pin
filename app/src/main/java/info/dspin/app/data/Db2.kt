package info.dspin.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Сохранённый голос человека: имя и «центр» отпечатка. */
@Entity(tableName = "speakers")
data class SpeakerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val center: String,
    val sampleCount: Int = 1,
    val color: Long = 0xFF4C8DFF,
    /** Пол голоса: "m" — мужской, "f" — женский, "" — ещё не определён. */
    val gender: String = "",
    /** Владелец телефона (свой голос). */
    val isSelf: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** Отдельный файл-образец длинной записи голоса (необязательно). */
    val samplePath: String = "",
)

/** Эпизод речи под одним голосом внутри реплики (сегмента). */
@Entity(tableName = "speaker_clusters", indices = [androidx.room.Index("segmentId")])
data class SpeakerClusterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val segmentId: Long,
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val center: String,
    val speakerId: Long = 0,
    val source: String = "auto",
    val nameHint: String = "",
    val sample: Float = 0f,
    val createdAt: Long = System.currentTimeMillis(),
)

data class ClusterWithStart(
    val id: Long,
    val segmentId: Long,
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val center: String,
    val speakerId: Long,
    val source: String,
    val sample: Float,
    val segStart: Long,
)

@Dao
interface SpeakerDao {
    @Insert
    suspend fun insert(e: SpeakerEntity): Long

    @Update
    suspend fun update(e: SpeakerEntity)

    @Query("SELECT * FROM speakers ORDER BY isSelf DESC, name")
    fun observeAll(): Flow<List<SpeakerEntity>>

    @Query("SELECT * FROM speakers ORDER BY isSelf DESC, name")
    suspend fun all(): List<SpeakerEntity>

    @Query("SELECT * FROM speakers WHERE id = :id")
    suspend fun byId(id: Long): SpeakerEntity?

    @Query("SELECT * FROM speakers WHERE isSelf = 1 LIMIT 1")
    suspend fun self(): SpeakerEntity?

    @Query("DELETE FROM speakers WHERE id = :id")
    suspend fun delete(id: Long)

    /** Отвязать кластеры от удаляемого голоса, иначе он «всплывает» снова. */
    @Query("UPDATE speaker_clusters SET speakerId = 0, source = '' WHERE speakerId = :id")
    suspend fun unlinkSpeaker(id: Long)

    @Query("SELECT * FROM speaker_clusters WHERE segmentId = :segmentId ORDER BY `index`")
    suspend fun clustersOf(segmentId: Long): List<SpeakerClusterEntity>

    @Insert
    suspend fun insertCluster(e: SpeakerClusterEntity): Long

    @Update
    suspend fun updateCluster(e: SpeakerClusterEntity)

    @Query("UPDATE speaker_clusters SET speakerId = :speakerId, source = 'named' WHERE speakerId = 0 AND segmentId IN (SELECT id FROM segments WHERE startMs >= :from AND startMs <= :to)")
    suspend fun linkUnknownsInRange(from: Long, to: Long, speakerId: Long): Int

    @Query("UPDATE speaker_clusters SET nameHint = :name WHERE id = :id")
    suspend fun setHint(id: Long, name: String)

    @Query("UPDATE speaker_clusters SET nameHint = :name WHERE segmentId IN (SELECT id FROM segments WHERE startMs >= :from AND startMs <= :to) AND `index` = :index AND nameHint = ''")
    suspend fun setNameHint(index: Int, from: Long, to: Long, name: String): Int

    @Query(
        "SELECT c.id AS id, c.segmentId AS segmentId, c.`index` AS `index`, c.startMs AS startMs, c.endMs AS endMs, " +
            "c.center AS center, c.speakerId AS speakerId, c.source AS source, c.sample AS sample, s.startMs AS segStart " +
            "FROM speaker_clusters c JOIN segments s ON s.id = c.segmentId ORDER BY c.segmentId, c.`index`",
    )
    fun observeAllClusters(): Flow<List<ClusterWithStart>>

    @Query("SELECT c.id AS id, c.segmentId AS segmentId, c.`index` AS `index`, c.startMs AS startMs, c.endMs AS endMs, " +
        "c.center AS center, c.speakerId AS speakerId, c.source AS source, c.sample AS sample, s.startMs AS segStart " +
        "FROM speaker_clusters c JOIN segments s ON s.id = c.segmentId WHERE s.startMs >= :from AND s.startMs <= :to ORDER BY s.startMs, c.`index`")
    suspend fun clustersInRange(from: Long, to: Long): List<ClusterWithStart>

    @Query("DELETE FROM speaker_clusters")
    suspend fun deleteAllClusters()
}
