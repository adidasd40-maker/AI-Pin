package info.dspin.app.audio

import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Пол голоса по основному тону (F0).
 *
 * Мужской голос — примерно 85–180 Гц, женский — 165–255 Гц. Берём медиану F0 по кадрам
 * с достаточной громкостью: отдельные выбросы не мешают. Диапазон между 155 и 175 Гц
 * оставляем «неизвестным» — там голоса пересекаются, и угадывать не нужно.
 */
object VoiceGender {

    const val MALE = "m"
    const val FEMALE = "f"
    const val UNKNOWN = ""

    /** Нижняя граница «мужского» тона. */
    private const val FEMALE_FROM = 175.0
    /** Верхняя граница «мужского» тона. */
    private const val MALE_TO = 155.0

    /**
     * Определить пол по аудиофайлу. Возвращает "m", "f" или "" (не удалось).
     * Считается на телефоне, без сети.
     */
    fun detect(file: File): String {
        val (pcm, rate) = Fingerprint.readWav(file) ?: return UNKNOWN
        return detect(pcm, rate)
    }

    fun detect(pcm: ByteArray, sampleRate: Int = 16_000): String {
        val pitches = ArrayList<Double>()
        val frameSize = (sampleRate * 0.04).toInt().coerceAtLeast(256) // 40 мс
        val hop = frameSize / 2
        var off = 0
        // Смотрим не весь файл: 20 секунд более чем достаточно для медианы.
        val limit = minOf(pcm.size, sampleRate * 2 * 20)
        while (off + frameSize * 2 <= limit) {
            val frame = DoubleArray(frameSize)
            var energy = 0.0
            var i = 0
            while (i < frameSize) {
                val lo = pcm[off + i * 2].toInt() and 0xFF
                val hi = pcm[off + i * 2 + 1].toInt()
                val s = ((hi shl 8) or lo).toShort().toInt() / 32768.0
                frame[i] = s
                energy += s * s
                i++
            }
            val rms = sqrt(energy / frameSize)
            // Тихие кадры пропускаем: в них автокорреляция даёт случайный тон.
            if (rms > 0.012) {
                autocorrelationPitch(frame, sampleRate)?.let { pitches.add(it) }
            }
            off += hop * 2
        }
        if (pitches.size < 6) return UNKNOWN
        pitches.sort()
        val median = pitches[pitches.size / 2]
        return when {
            median >= FEMALE_FROM -> FEMALE
            median <= MALE_TO -> MALE
            else -> UNKNOWN
        }
    }

    /** Оценка основного тона через автокорреляцию. null — тон не найден. */
    private fun autocorrelationPitch(frame: DoubleArray, sampleRate: Int): Double? {
        val minLag = (sampleRate / 400.0).toInt().coerceAtLeast(2)  // до 400 Гц
        val maxLag = (sampleRate / 70.0).toInt().coerceAtMost(frame.size - 1) // от 70 Гц
        var bestLag = 0
        var bestCorr = 0.0
        for (lag in minLag..maxLag) {
            var corr = 0.0
            var n = 0
            var i = 0
            while (i + lag < frame.size) {
                corr += frame[i] * frame[i + lag]
                n++
                i++
            }
            if (n == 0) continue
            corr /= n.toDouble()
            if (corr > bestCorr) {
                bestCorr = corr
                bestLag = lag
            }
        }
        // Слишком плоская корреляция — это шум, а не голос.
        var mean = 0.0
        for (v in frame) mean += v
        mean /= frame.size
        var varSum = 0.0
        for (v in frame) varSum += (v - mean) * (v - mean)
        val variance = varSum / frame.size
        if (variance <= 1e-9) return null
        if (abs(bestCorr) / variance < 0.25) return null
        if (bestLag <= 0) return null
        return sampleRate.toDouble() / bestLag
    }

    /** Подпись для интерфейса. */
    fun label(gender: String): String = when (gender) {
        MALE -> "мужской"
        FEMALE -> "женский"
        else -> ""
    }
}
