package info.dspin.app.speakers

import android.content.Context
import info.dspin.app.audio.Clustering
import info.dspin.app.audio.Fingerprint
import info.dspin.app.data.AppDb
import info.dspin.app.data.DayUtil
import info.dspin.app.data.SegmentEntity
import info.dspin.app.data.SpeakerClusterEntity
import info.dspin.app.data.SpeakerEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Голоса в записях: разбивка реплики на говорящих, сохранение голоса под именем и узнавание.
 *
 * Работает без сети: отпечатки считаются на телефоне, поэтому функцию можно проверить
 * даже без ключа DeepSeek.
 */
class SpeakerEngine(context: Context) {

    private val app = context.applicationContext
    private val db = AppDb.get(app)

    private val songs = File(app.filesDir, "voices").apply { mkdirs() }

    // ---------------------------------------------------------------- голоса людей

    suspend fun knownCenters(): List<Pair<Long, FloatArray>> =
        db.speakers().all().mapNotNull { sp ->
            Fingerprint.deserialize(sp.center)?.let { sp.id to it }
        }

    fun observeSpeakers() = db.speakers().observeAll()

    suspend fun selfSpeaker(): SpeakerEntity? = db.speakers().self()

    /**
     * Сохранить/обновить голос. Если [id] = 0 — создаём новую запись.
     * [vectors] — отпечатки присланных образцов; центр обновляется с учётом прежнего.
     */
    suspend fun saveVoice(
        id: Long,
        name: String,
        vectors: List<FloatArray>,
        isSelf: Boolean = false,
        color: Long? = null,
        gender: String? = null,
    ): Long = withContext(Dispatchers.IO) {
        val center = Fingerprint.centroidOf(vectors) ?: return@withContext 0L
        val now = System.currentTimeMillis()
        // Свой голос всегда один: при повторной записи обновляем запись, а не плодим новые.
        // Раньше каждая запись создавала ещё одного «Я», и «Удалить голос» как будто не работал.
        val existing = when {
            id > 0 -> db.speakers().byId(id)
            // Свой голос всегда один: новый образец дописываем к уже сохранённому,
            // иначе получалось два «человека» с одним голосом и узнавание путалось.
            isSelf -> db.speakers().self()
            // Безымянный образец, а свой голос ещё не задан — это тоже владелец.
            db.speakers().self() != null && name.isBlank() -> db.speakers().self()
            else -> null
        }
        return@withContext if (existing != null) {
            val prev = Fingerprint.deserialize(existing.center)
            val merged = if (prev != null) {
                val w = existing.sampleCount.coerceAtMost(20)
                FloatArray(Fingerprint.DIM) { (prev[it] * w + center[it]) / (w + 1) }
            } else center
            db.speakers().update(
                existing.copy(
                    name = name.ifBlank { existing.name },
                    center = Fingerprint.serialize(merged),
                    sampleCount = existing.sampleCount + 1,
                    gender = gender?.takeIf { it.isNotBlank() } ?: existing.gender,
                    isSelf = isSelf || existing.isSelf,
                    color = color ?: existing.color,
                    updatedAt = now,
                ),
            )
            existing.id
        } else {
            val colorValue = color ?: Fingerprint.colorFor(db.speakers().all().size + 1)
            db.speakers().insert(
                SpeakerEntity(
                    name = name.ifBlank { "Без имени" },
                    center = Fingerprint.serialize(center),
                    sampleCount = 1,
                    color = colorValue,
                    gender = gender ?: "",
                    isSelf = isSelf,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
    }

    suspend fun rename(id: Long, name: String) = withContext(Dispatchers.IO) {
        db.speakers().byId(id)?.let { db.speakers().update(it.copy(name = name, updatedAt = System.currentTimeMillis())) }
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        // Сначала отвязываем кластеры: без этого удалённый голос сразу «находился» заново
        // по старым образцам, и кнопка «Удалить голос» выглядела нерабочей.
        runCatching { db.speakers().unlinkSpeaker(id) }
        db.speakers().delete(id)
    }

    suspend fun setSelf(isSelf: Boolean) = withContext(Dispatchers.IO) {
        db.speakers().all().forEach { if (it.isSelf != isSelf) db.speakers().update(it.copy(isSelf = isSelf)) }
    }

    /** Сохранить исходник образца голоса (для прослушивания и повторной обработки). */
    fun storeSample(source: File, name: String): File? = runCatching {
        val dest = File(songs, "${name}_${System.currentTimeMillis()}.wav")
        source.copyTo(dest, overwrite = true)
        dest
    }.getOrNull()

    /** Отпечатки из записанного образца (один файл — разбиваем на куски по несколько секунд). */
    suspend fun vectorsFromFile(file: File): List<FloatArray> = withContext(Dispatchers.IO) {
        val (pcm, rate) = Fingerprint.readWav(file) ?: return@withContext emptyList()
        val step = 3 * 16_000 * 2 // по 3 секунды
        val out = ArrayList<FloatArray>()
        var off = 0
        while (off < pcm.size) {
            val end = minOf(off + step, pcm.size)
            Fingerprint.fromPcm(pcm.copyOfRange(off, end), rate)?.let { out.add(it) }
            off = end
        }
        out
    }

    // ---------------------------------------------------------------- диаризация реплики

    /** Разбить реплику на голоса и сохранить результаты. Возвращает кластеры. */
    suspend fun process(seg: SegmentEntity): List<SpeakerClusterEntity> = withContext(Dispatchers.IO) {
        if (seg.filePath.isBlank()) return@withContext emptyList()
        val file = File(seg.filePath)
        if (!file.exists()) return@withContext emptyList()
        val pieces = Clustering.piecesOf(file, 0, seg.startMs)
        if (pieces.isEmpty()) return@withContext emptyList()
        val known = knownCenters()
        val res = Clustering.assign(pieces.map { it }, known)
        val created = ArrayList<SpeakerClusterEntity>()
        for (i in res.centroids.indices) {
            val center = res.centroids[i]
            val speakerId = res.knownCluster[i] ?: 0L
            // временные границы: начало первого куска этого кластера и конец последнего
            val idx = pieces.indices.filter { res.clusterOfPiece[it] == i }
            if (idx.isEmpty()) continue
            val start = pieces[idx.first()].startMs
            val lastPieceEnd = pieces[idx.last()].startMs + 15_000
            val end = minOf(lastPieceEnd, seg.endMs)
            val e = SpeakerClusterEntity(
                segmentId = seg.id,
                index = i,
                startMs = start,
                endMs = if (i == res.centroids.size - 1) seg.endMs else end,
                center = Fingerprint.serialize(center),
                speakerId = speakerId,
                source = if (speakerId > 0) "known" else "auto",
            )
            val id = db.speakers().insertCluster(e)
            created.add(e.copy(id = id))
        }
        db.speakers().clustersOf(seg.id)
    }

    suspend fun clustersOf(segmentId: Long) = withContext(Dispatchers.IO) { db.speakers().clustersOf(segmentId) }

    /**
     * Дать имя авто-голосу и запомнить его как человека.
     * Все «неизвестные» голоса с похожим отпечатком в той же встрече тоже получают это имя.
     */
    suspend fun enroll(
        clusterId: Long,
        name: String,
        rangeFrom: Long,
        rangeTo: Long,
    ): Long = withContext(Dispatchers.IO) {
        val inRange = db.speakers().clustersInRange(rangeFrom, rangeTo)
        val cluster = inRange.firstOrNull { it.id == clusterId } ?: return@withContext 0L
        val center = Fingerprint.deserialize(cluster.center) ?: return@withContext 0L
        val colors = db.speakers().all().map { it.color }.toHashSet()
        var color = Fingerprint.colorFor(colors.size + 1)
        var k = 2
        while (colors.contains(color)) color = Fingerprint.colorFor(k++)
        val id = saveVoice(0, name.ifBlank { "Без имени" }, listOf(center), color = color)
        if (id > 0) {
            db.speakers().updateCluster(
                db.speakers().clustersOf(cluster.segmentId).first { it.id == clusterId }
                    .copy(speakerId = id, source = "named", nameHint = ""),
            )
            val sameSeg = db.speakers().clustersOf(cluster.segmentId).filter { it.speakerId == 0L }
            for (c in sameSeg) {
                val v = Fingerprint.deserialize(c.center) ?: continue
                if (Clustering.samePerson(v, center)) {
                    db.speakers().updateCluster(c.copy(speakerId = id, source = "named"))
                }
            }
            db.speakers().linkUnknownsInRange(rangeFrom, rangeTo, id)
        }
        id
    }

    /**
     * Дать имя голосу № [index] в разговоре.
     *  - имя сразу подставляется в подписи (speakerId у всех кластеров этого номера);
     *  - новый голос сохраняется в «люди» и узнаётся в следующих встречах;
     *  - если у голоса уже было имя — просто переименовываем.
     */
    /**
     * Дать имя голосу в разговоре. Если [linkToId] > 0 — не создавать нового человека,
     * а привязать этот голос к уже существующему (например, склеить «Голос 1» с «Вы»).
     */
    suspend fun nameInMeeting(
        index: Int,
        from: Long,
        to: Long,
        name: String,
        linkToId: Long = 0L,
        gender: String? = null,
    ) = withContext(Dispatchers.IO) {
        val clean = name.trim()
        val clusters = db.speakers().clustersInRange(from, to).filter { it.index == index }
        if (clusters.isEmpty()) return@withContext
        // Привязка к готовому человеку: это тот же голос, новую запись не создаём.
        if (linkToId > 0L) {
            for (c in clusters) {
                db.speakers().updateCluster(
                    SpeakerClusterEntity(
                        id = c.id,
                        segmentId = c.segmentId,
                        index = c.index,
                        startMs = c.startMs,
                        endMs = c.endMs,
                        center = c.center,
                        speakerId = linkToId,
                        source = "named",
                        sample = c.sample,
                    ),
                )
            }
            db.speakers().setNameHint(index, from, to, "")
            return@withContext
        }
        if (clean.isEmpty()) return@withContext
        val alreadyNamed = clusters.firstOrNull { it.speakerId > 0 }?.speakerId
        if (alreadyNamed != null) {
            rename(alreadyNamed, clean)
            db.speakers().setNameHint(index, from, to, "")
            return@withContext
        }
        val center = clusters.firstNotNullOfOrNull { Fingerprint.deserialize(it.center) } ?: return@withContext
        val colors = db.speakers().all().map { it.color }.toHashSet()
        var color = Fingerprint.colorFor(colors.size + 1)
        var k = 2
        while (colors.contains(color)) color = Fingerprint.colorFor(k++)
        val id = saveVoice(0, clean, listOf(center), color = color, gender = gender)
        if (id > 0) {
            // Имя, данное вручную, относится ко ВСЕМУ голосу с этим номером в разговоре:
            // привязываем все его кластеры, иначе часть реплик остаётся «Голос 1/2/3».
            for (c in clusters) {
                if (c.speakerId == 0L) {
                    db.speakers().updateCluster(
                        SpeakerClusterEntity(
                            id = c.id,
                            segmentId = c.segmentId,
                            index = c.index,
                            startMs = c.startMs,
                            endMs = c.endMs,
                            center = c.center,
                            speakerId = id,
                            source = "named",
                            nameHint = "",
                            sample = c.sample,
                        ),
                    )
                }
            }
        }
        db.speakers().setNameHint(index, from, to, clean)
    }

    /** Диаризация ещё не посчитана даже для последних реплик. */
    suspend fun pendingSegments(limit: Int = 40): List<SegmentEntity> = withContext(Dispatchers.IO) {
        val from = DayUtil.startOfDay(System.currentTimeMillis()) - 3 * 86_400_000L
        db.segments().transcriptRange(from, System.currentTimeMillis())
            .filter { it.filePath.isNotBlank() && File(it.filePath).exists() }
            .filter { db.speakers().clustersOf(it.id).isEmpty() }
            .takeLast(limit)
    }

    suspend fun clearClusters() = withContext(Dispatchers.IO) { db.speakers().deleteAllClusters() }
}
