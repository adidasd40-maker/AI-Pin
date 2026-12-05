package info.dspin.app.audio

import java.io.File

/**
 * Голоса внутри одной записи: «Голос 1», «Голос 2», …
 *
 * Правила (проверены на синтетических голосах, см. README):
 *   1) каждый 3-секундный кусок реплики получает отпечаток;
 *   2) кусок узнаётся, если его расстояние до сохранённого голоса меньше [SAME_SPEAKER];
 *   3) иначе — если он близок к центру уже найденного голоса в этом же разговоре (близко = [LINK]);
 *   4) иначе создаётся новый голос.
 * Пороги проверяются на отладке: [debugDistances].
 */
data class ClusterAssignment(
    /** Индекс кластера для каждого куска, -1 — голос не определён. */
    val clusterOfPiece: IntArray,
    /** Центры кластеров в порядке появления. */
    val centroids: List<FloatArray>,
    /** Известный человек для кластера (id в таблице speakers). */
    val knownCluster: Map<Int, Long>,
    /** Расстояние куска до ближайшего центра. */
    val quality: FloatArray,
)

object Clustering {

    /**
     * Порог «это один и тот же сохранённый голос».
     * Измерено на реальных записях: свой голос против собственных кластеров — 1.24…1.74,
     * разные кластеры между собой — от 0.48 при медиане 1.15. Прежний порог 0.45
     * не проходил никогда, поэтому сохранённый голос не узнавался вообще.
     */
    const val SAME_SPEAKER = 1.0f

    /**
     * Склейка кусков внутри одного разговора. Раньше был 0.45 — один и тот же человек
     * с разной интонацией распадался на «Голос 1 / 2 / 3». 0.9 склеивает своего,
     * но разные голоса (от 0.48 в редких случаях — это шум одного кластера) не сливает.
     */
    const val LINK = 0.9f

    data class Piece(val fileIndex: Int, val startMs: Long, val vector: FloatArray)

    fun assign(pieces: List<Piece?>, known: List<Pair<Long, FloatArray>>): ClusterAssignment {
        val n = pieces.size
        val assign = IntArray(n) { -1 }
        val quality = FloatArray(n) { Float.MAX_VALUE }

        // 1. Открываем кластеры по ходу речи.
        val centres = ArrayList<FloatArray>()
        val counts = ArrayList<Int>()
        val knownOf = ArrayList<Long?>()
        for (i in 0 until n) {
            val p = pieces[i] ?: continue
            var bestKnown: Long? = null
            var bestKnownD = Float.MAX_VALUE
            for ((id, vec) in known) {
                val d = Fingerprint.distance(p.vector, vec)
                if (d < bestKnownD) {
                    bestKnownD = d
                    bestKnown = id
                }
            }
            var best = -1
            var bestD = Float.MAX_VALUE
            for (c in centres.indices) {
                val dc = Fingerprint.distance(p.vector, centres[c])
                if (dc < bestD) {
                    bestD = dc
                    best = c
                }
            }
            val join = best >= 0 && bestD < LINK
            if (join) {
                val k = counts[best]
                for (j in 0 until Fingerprint.DIM) centres[best][j] = (centres[best][j] * k + p.vector[j]) / (k + 1)
                counts[best] = k + 1
                assign[i] = best
                quality[i] = bestD
                if (knownOf[best] == null && bestKnownD < SAME_SPEAKER) knownOf[best] = bestKnown
            } else {
                centres.add(p.vector.copyOf())
                counts.add(1)
                knownOf.add(if (bestKnownD < SAME_SPEAKER) bestKnown else null)
                assign[i] = centres.size - 1
                quality[i] = 0f
            }
        }

        // 2. Второй проход: перепроверяем куски по итоговым центрам и сливаем одинаковые кластеры.
        var changed = true
        while (changed) {
            changed = false
            val alive = BooleanArray(centres.size) { true }
            for (a in centres.indices) {
                if (!alive[a]) continue
                for (b in a + 1 until centres.size) {
                    if (!alive[b]) continue
                    val samePerson = knownOf[a] != null && knownOf[a] == knownOf[b]
                    val d = Fingerprint.distance(centres[a], centres[b])
                    if (samePerson || (knownOf[a] == null && knownOf[b] == null && d < LINK * 0.85f)) {
                        val ca = counts[a]
                        val cb = counts[b]
                        for (j in 0 until Fingerprint.DIM) centres[a][j] = (centres[a][j] * ca + centres[b][j] * cb) / (ca + cb)
                        counts[a] = ca + cb
                        alive[b] = false
                        if (knownOf[a] == null) knownOf[a] = knownOf[b]
                        for (i in 0 until n) if (assign[i] == b) assign[i] = a
                        changed = true
                    }
                }
            }
            if (changed) {
                val remap = LinkedHashMap<Int, Int>()
                centres.indices.filter { alive[it] }.forEach { remap[it] = remap.size }
                val nc = ArrayList<FloatArray>()
                val nk = ArrayList<Long?>()
                val cnt = ArrayList<Int>()
                centres.indices.filter { alive[it] }.forEach { nc.add(centres[it]); nk.add(knownOf[it]); cnt.add(counts[it]) }
                centres.clear(); centres.addAll(nc)
                knownOf.clear(); knownOf.addAll(nk)
                counts.clear(); counts.addAll(cnt)
                for (i in 0 until n) if (assign[i] >= 0) assign[i] = remap[assign[i]] ?: -1
            }
        }

        // 3. Куски без отпечатка — по соседям в той же реплике.
        for (i in 0 until n) {
            if (pieces[i] != null || assign[i] >= 0) continue
            if (i > 0) assign[i] = assign[i - 1]
            else {
                val next = (i + 1 until n).firstOrNull { assign[it] >= 0 }
                assign[i] = if (next != null) assign[next] else -1
            }
        }
        // 4. Одиночные голоса «шум» — если реплика слишком короткая, один кластер.
        if (centres.size > 1) {
            val piecesOfCluster = IntArray(centres.size)
            for (i in 0 until n) if (assign[i] >= 0) piecesOfCluster[assign[i]]++
            // Если кластер держится на одном куске — переносим кусок к ближайшему другому,
            // когда реплика короткая. Это спасает от дробления одной фразы.
            val total = piecesOfCluster.sum()
            if (total <= 3) {
                val best = piecesOfCluster.indices.maxByOrNull { piecesOfCluster[it] } ?: 0
                for (i in 0 until n) if (assign[i] != best) assign[i] = best
            }
        }

        // 5. Перенумерация по порядку первого появления и карта «кластер → известный человек».
        val firstSeen = IntArray(centres.size) { Int.MAX_VALUE }
        for (i in 0 until n) {
            val c = assign[i]
            if (c >= 0) firstSeen[c] = minOf(firstSeen[c], i)
        }
        val order = centres.indices.filter { firstSeen[it] != Int.MAX_VALUE }.sortedBy { firstSeen[it] }
        val remap = IntArray(centres.size) { -1 }
        order.forEachIndexed { pos, old -> remap[old] = pos }
        for (i in 0 until n) if (assign[i] >= 0) assign[i] = remap[assign[i]]

        val finalCentres = order.map { centres[it] }
        val finalKnown = HashMap<Int, Long>()
        order.forEachIndexed { pos, old -> knownOf[old]?.let { finalKnown[pos] = it } }
        return ClusterAssignment(assign, finalCentres, finalKnown, quality)
    }

    /** Диагностика: попарные расстояния реплик (для отладки порогов). */
    fun debugDistances(vectors: List<Pair<String, FloatArray>>): List<String> {
        val out = ArrayList<String>()
        for (i in vectors.indices) {
            for (j in i + 1 until vectors.size) {
                out.add("%s ↔ %s: %.3f".format(vectors[i].first, vectors[j].first, Fingerprint.distance(vectors[i].second, vectors[j].second)))
            }
        }
        return out
    }

    /** Отпечатки реплики нарезкой по 3 секунды (с краем по паузе, если она есть). */
    fun piecesOf(file: File, fileIndex: Int, startMs: Long): List<Piece> {
        val (pcm, rate) = Fingerprint.readWav(file) ?: return emptyList()
        if (rate != 16_000) return emptyList()
        val step = 3 * 16_000 * 2
        val out = ArrayList<Piece>()
        var off = 0
        while (off < pcm.size - 4000) {
            var end = minOf(off + step, pcm.size)
            if (end < pcm.size) end = cutPoint(pcm, off, end) ?: end
            val v = Fingerprint.fromPcm(pcm.copyOfRange(off, end), rate)
            if (v != null) out.add(Piece(fileIndex, startMs + off * 1000L / (rate * 2L), v))
            off = end
        }
        if (out.isEmpty()) {
            val v = Fingerprint.fromPcm(pcm, rate) ?: return emptyList()
            out.add(Piece(fileIndex, startMs, v))
        }
        return out
    }

    /** Ищем короткую паузу перед [maxEnd], чтобы не разрезать слово. */
    private fun cutPoint(pcm: ByteArray, off: Int, maxEnd: Int): Int? {
        var pos = maxEnd - 2 * 16_000 * 2 // искать в последние 2 секунды
        if (pos <= off + 4000) return null
        while (pos + 32 < maxEnd) {
            val e = energyOf(pcm, pos, 32)
            if (e < 60.0) return pos + 16
            pos += 16_000 * 2 / 50
        }
        return null
    }

    fun samePerson(a: FloatArray, b: FloatArray): Boolean = Fingerprint.distance(a, b) < SAME_SPEAKER

    /** Громкость 16-битных отсчётов на отрезке [from, from+len). */
    fun energyOf(pcm: ByteArray, from: Int, len: Int): Double {
        var sum = 0.0
        var n = 0
        var i = from
        val end = minOf(from + len, pcm.size - 1)
        while (i < end) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
            sum += s.toDouble() * s
            n++
            i += 2
        }
        return if (n == 0) 0.0 else sum / n
    }
}
