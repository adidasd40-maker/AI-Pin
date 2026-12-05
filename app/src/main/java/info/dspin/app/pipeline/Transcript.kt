package info.dspin.app.pipeline

import info.dspin.app.data.ChatEntity
import info.dspin.app.data.ClusterWithStart
import info.dspin.app.data.DayUtil
import info.dspin.app.data.SegmentEntity
import info.dspin.app.data.SpeakerEntity

/** Один кусок реплики под одним голосом. */
data class SpeakerRun(
    val speakerId: Long,
    val autoIndex: Int,
    val name: String,
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

/**
 * Расшифровка для модели и для экрана: реплики, разбитые по голосам.
 * Говорящий подписывается так, как его зовут (или «Голос 2», «Вы»).
 */
object Transcript {

    fun build(
        segs: List<SegmentEntity>,
        clusters: List<ClusterWithStart>,
        speakers: List<SpeakerEntity>,
    ): String {
        val sb = StringBuilder()
        val byId = speakers.associateBy { it.id }
        val selfId = speakers.firstOrNull { it.isSelf }?.id
        segs.sortedBy { it.startMs }.forEach { s ->
            val segClusters = clusters.filter { it.segmentId == s.id }.sortedBy { it.index }
            val runs = runsOf(s, segClusters, byId, selfId)
            if (runs.isEmpty()) {
                val text = s.transcript.trim()
                if (text.isNotEmpty()) sb.appendLine("[${DayUtil.timeSec(s.startMs)}] $text")
                return@forEach
            }
            runs.forEach { r ->
                if (r.text.isBlank()) return@forEach
                sb.appendLine("[${DayUtil.timeSec(r.startMs)}] ${r.name}: ${r.text}")
            }
        }
        return sb.toString().trim()
    }

    /** Разложить текст реплики по говорящим. */
    fun runsOf(
        seg: SegmentEntity,
        clusters: List<ClusterWithStart>,
        speakers: Map<Long, SpeakerEntity>,
        selfId: Long?,
    ): List<SpeakerRun> {
        val text = seg.transcript.trim()
        if (text.isEmpty() || clusters.isEmpty()) return emptyList()
        val list = clusters.sortedBy { it.index }
        if (list.size == 1) {
            val c = list[0]
            return listOf(SpeakerRun(c.speakerId, c.index, nameOf(c, speakers, selfId), seg.startMs, seg.endMs, text))
        }
        // Делим текст на предложения и распределяем по длительности голосов.
        val sentences = text.split(Regex("(?<=[.!?…])\\s+")).filter { it.isNotBlank() }
        if (sentences.isEmpty()) return emptyList()
        val totalChars = sentences.sumOf { it.length }.coerceAtLeast(1)
        val durations = list.map { (it.endMs - it.startMs).coerceAtLeast(1).toDouble() }
        val totalDur = durations.sum().coerceAtLeast(1.0)
        val result = ArrayList<SpeakerRun>()
        var current = 0
        var buffer = StringBuilder()
        var assigned = 0
        for (sentence in sentences) {
            buffer.append(sentence).append(' ')
            assigned += sentence.length
            val share = durations.getOrElse(current) { durations.last() } / totalDur
            if (current < list.size - 1 && assigned.toDouble() / totalChars >= share) {
                val c = list[current]
                result.add(SpeakerRun(c.speakerId, c.index, nameOf(c, speakers, selfId), c.startMs, c.endMs, buffer.toString().trim()))
                buffer = StringBuilder()
                current++
            }
        }
        if (buffer.isNotBlank()) {
            val c = list[current.coerceAtMost(list.size - 1)]
            result.add(SpeakerRun(c.speakerId, c.index, nameOf(c, speakers, selfId), c.startMs, c.endMs, buffer.toString().trim()))
        }
        return result
    }

    fun nameOf(c: ClusterWithStart, speakers: Map<Long, SpeakerEntity>, selfId: Long?): String {
        val sp = if (c.speakerId > 0) speakers[c.speakerId] else null
        if (sp != null) {
            if (sp.isSelf && sp.id == selfId) return "Вы"
            return sp.name.ifBlank { "Голос ${c.index + 1}" }
        }
        return "Голос ${c.index + 1}"
    }

    /** История чата для модели (не больше [n] сообщений). */
    fun historyFor(items: List<ChatEntity>, n: Int = 8): List<Pair<String, String>> =
        items.takeLast(n).map { it.role to it.content }
}
