package info.dspin.app.audio

import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Отсев «не живого» звука: телевизор, радио, музыка, вентилятор, клацанье.
 *
 * Идея простая и полностью на телефоне (0 токенов): у живой речи рядом с микрофоном
 * другой «слепок» звука, чем у ТВ.
 *
 *  - **Громкость**: у телевизора она ровная и высокая, человек говорит волнами.
 *  - **Паузы**: между фразами живого человека паузы короткие и разные, у эфира
 *    почти нет тишины — «ровный шум».
 *  - **Модуляция**: речь человека сильно меняет уровень от слога к слогу.
 *
 * В итоге считаем три признака по всему фрагменту и решаем: «живая речь рядом» или «эфир/шум».
 */
data class AudioStats(
    /** Средняя громкость, дБ. */
    val meanDb: Float,
    /** Доля кадров громче порога. */
    val voicedRatio: Float,
    /** Разброс громкости (стандартное отклонение, дБ). */
    val dbStd: Float,
    /** Средняя длина пауз между громкими кусками, мс. */
    val meanGapMs: Float,
    /** Число пауз. */
    val gaps: Int,
)

enum class SoundKind {
    /** Живой человек рядом. */
    LIVE,
    /** Похоже на телевизор/радио/эфир. */
    BROADCAST,
    /** Шум: вентилятор, техника, музыка без речи. */
    NOISE,
    /** Слишком короткий фрагмент, чтобы судить. */
    UNCLEAR,
}

object SoundFilter {

    /** Прочитать WAV 16 кГц и посчитать признаки. */
    fun analyze(file: File, thresholdDb: Float): AudioStats? {
        val (pcm, rate) = info.dspin.app.audio.Fingerprint.readWav(file) ?: return null
        if (rate != 16000) return null
        val samples = ShortArray(pcm.size / 2)
        var k = 0
        var i = 0
        while (i + 1 < pcm.size) {
            samples[k++] = ((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)).toShort()
            i += 2
        }
        val frame = 320 // 20 мс
        if (samples.size < frame * 5) return AudioStats(0f, 0f, 0f, 0f, 0)

        val dbs = ArrayList<Float>(samples.size / frame + 1)
        var pos = 0
        while (pos + frame <= samples.size) {
            var sum = 0.0
            for (j in pos until pos + frame) {
                val v = samples[j] / 32768.0
                sum += v * v
            }
            val rms = sqrt(sum / frame)
            dbs.add((20 * kotlin.math.log10(rms.coerceAtLeast(1e-7))).toFloat())
            pos += frame
        }
        val mean = dbs.average().toFloat()
        val std = sqrt(dbs.sumOf { ((it - mean) * (it - mean)).toDouble() } / dbs.size).toFloat()
        val voiced = dbs.count { it > thresholdDb }
        val ratio = voiced.toFloat() / dbs.size

        // Паузы: сколько подряд тихих кадров между громкими кусками.
        val gaps = ArrayList<Int>()
        var run = 0
        for (d in dbs) {
            if (d > thresholdDb) {
                if (run > 0) gaps.add(run)
                run = 0
            } else {
                run++
            }
        }
        val meanGap = if (gaps.isEmpty()) 0f else gaps.average().toFloat() * 20f
        return AudioStats(mean, ratio, std, meanGap, gaps.size)
    }

    /**
     * Решение для голосовых моделей (GigaAM, Zipformer):
     * отсекаем эфир и ровный шум, живая речь остаётся.
     */
    fun classify(stats: AudioStats): SoundKind {
        // Меньше ~1,2 с звука — не судим (короткие «да», «ага» не должны пропадать).
        if (stats.voicedRatio <= 0f) return SoundKind.NOISE
        // Ровный гул/музыка: почти всё время громко и без разброса.
        if (stats.voicedRatio > 0.92f && stats.dbStd < 4.5f) return SoundKind.BROADCAST
        // Телевизор: звук почти не прерывается, но речь есть.
        if (stats.voicedRatio > 0.85f && stats.meanGapMs < 260f && stats.dbStd < 7.5f) return SoundKind.BROADCAST
        // Модуляция живой речи заметно выше.
        if (stats.dbStd >= 8.5f) return SoundKind.LIVE
        // Без пауз и без модуляции — скорее шум, чем человек.
        if (stats.voicedRatio > 0.75f && stats.meanGapMs < 200f) return SoundKind.NOISE
        return SoundKind.LIVE
    }

    fun describe(kind: SoundKind, stats: AudioStats?): String = when (kind) {
        SoundKind.LIVE -> "живая речь"
        SoundKind.BROADCAST -> "похоже на телевизор/радио"
        SoundKind.NOISE -> "шум, не речь"
        SoundKind.UNCLEAR -> "не понять"
    }
}
