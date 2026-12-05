package info.dspin.app.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Акустический отпечаток голоса для простой диаризации (кто говорит первый, второй, третий).
 *
 * На телефоне — без нейросетей: считаем профиль тембра — распределение энергии по 24 полосам
 * и статистику спектра (спектральный центроид, ширина, «плоскость», поток). По этим векторам
 * фрагменты группируются в голоса, а сохранённые голоса людей позволяют узнавать их снова.
 */
object Fingerprint {

    const val BANDS = 24
    const val DIM = BANDS + 8

    private const val N_FFT = 512
    private const val FRAME = 400 // 25 мс при 16 кГц
    private const val HOP = 160 // 10 мс
    private const val PREEMPH = 0.97f

    private val hamming = FloatArray(FRAME) { 0.54f - 0.46f * cos(2.0 * Math.PI * it / (FRAME - 1)).toFloat() }
    private val window = FloatArray(N_FFT)
    private val re = FloatArray(N_FFT)
    private val im = FloatArray(N_FFT)
    private val bitrev = IntArray(N_FFT).also { arr ->
        var j = 0
        for (i in 0 until N_FFT) {
            arr[i] = j
            var m = N_FFT shr 1
            while (m >= 1 && j and m != 0) {
                j = j xor m
                m = m shr 1
            }
            j = j or m
        }
    }

    /** Границы полос в банках спектра (примерно 120 Гц … 7600 Гц), параболически распределены. */
    private val bandEdges: IntArray = run {
        val fMin = 120.0
        val fMax = 7600.0
        IntArray(BANDS + 1) { i ->
            val f = fMin * Math.pow(fMax / fMin, i.toDouble() / BANDS)
            Math.round(f * N_FFT / 16_000.0).toInt().coerceIn(1, N_FFT / 2 - 1)
        }
    }

    /** Инициализация окна (лениво). */
    init {
        for (i in 0 until FRAME) window[i] = hamming[i]
    }

    /** Отпечаток одного фрагмента PCM16 mono 16 кГц. null — если речи слишком мало. */
    fun fromSamples(samples: ShortArray, sampleRate: Int = 16_000): FloatArray? = fromPcm(pcm16Of(samples), sampleRate)

    fun pcm16Of(samples: ShortArray): ByteArray {
        val bb = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { bb.putShort(it) }
        return bb.array()
    }

    fun fromPcm(pcm: ByteArray, sampleRate: Int = 16_000): FloatArray? {
        if (sampleRate != 16_000) return null
        val nSamples = pcm.size / 2
        if (nSamples < FRAME * 5) return null
        val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        val x = FloatArray(nSamples) { bb.short / 32768f }

        // Оценка шума, чтобы отбросить тихие кадры
        val dbFrames = ArrayList<Float>()
        var p = 0
        while (p + FRAME <= nSamples) {
            var s = 0.0
            for (i in 0 until FRAME) {
                val v = x[p + i]
                s += v * v
            }
            dbFrames.add((10 * log10(s / FRAME + 1e-12)).toFloat())
            p += HOP
        }
        if (dbFrames.size < 5) return null
        val sorted = dbFrames.sorted()
        val noise = sorted[(sorted.size * 0.2).toInt()]
        // отсекаем только совсем тихие кадры: иначе в отпечаток попадают паузы, и разные голоса «сливаются»
        val gate = (noise + 3f).coerceAtLeast(-42f)

        val bandSum = DoubleArray(BANDS)
        var centroidS = 0.0
        var spreadS = 0.0
        var flatS = 0.0
        var fluxS = 0.0
        var frameCount = 0
        var prev = FloatArray(BANDS)
        var energySum = 0.0
        var energySq = 0.0
        var zcrSum = 0.0

        p = 0
        var fi = 0
        while (p + FRAME <= nSamples) {
            val db = dbFrames[fi]
            fi++
            if (db < gate) {
                p += HOP
                continue
            }
            // предыскажение + окно
            var prevSample = if (p > 0) x[p - 1] else 0f
            for (i in 0 until N_FFT) {
                re[i] = 0f
                im[i] = 0f
            }
            for (i in 0 until FRAME) {
                val cur = x[p + i]
                val v = (cur - PREEMPH * prevSample) * window[i]
                prevSample = cur
                re[i] = v
            }
            fft()
            // магнитуды 0..N/2
            val mags = FloatArray(N_FFT / 2)
            for (k in 0 until N_FFT / 2) {
                mags[k] = sqrt(re[k] * re[k] + im[k] * im[k])
            }
            var total = 0.0
            var cen = 0.0
            for (k in 1 until N_FFT / 2) {
                total += mags[k].toDouble()
                cen += k.toDouble() * mags[k]
            }
            if (total <= 1e-7) {
                p += HOP
                continue
            }
            centroidS += cen / total
            var spread = 0.0
            val mean = cen / total
            var logSum = 0.0
            for (k in 1 until N_FFT / 2) {
                spread += mags[k] * (k - mean) * (k - mean)
                logSum += ln(mags[k] + 1e-9)
            }
            spreadS += sqrt(spread / total)
            flatS += exp(logSum / (N_FFT / 2 - 1)) / (total / (N_FFT / 2 - 1))

            val frameBands = FloatArray(BANDS)
            var flux = 0.0
            for (b in 0 until BANDS) {
                var e = 0.0
                val a = bandEdges[b]
                val z = bandEdges[b + 1].coerceAtLeast(a + 1)
                for (k in a until z) e += mags[k].toDouble() * mags[k]
                frameBands[b] = (ln(e + 1e-9)).toFloat()
                if (frameCount > 0) {
                    val d = frameBands[b] - prev[b]
                    flux += d * d
                }
            }
            if (frameCount > 0) fluxS += sqrt(flux / BANDS)
            for (b in 0 until BANDS) bandSum[b] += frameBands[b].toDouble()
            prev = frameBands

            // энергия и число переходов через ноль
            var e2 = 0.0
            var zc = 0
            for (i in 0 until FRAME) {
                val v = x[p + i]
                e2 += v * v
                if (i > 0 && (v >= 0) != (x[p + i - 1] >= 0)) zc++
            }
            val rmsDb = 10 * log10(e2 / FRAME + 1e-12)
            energySum += rmsDb
            energySq += rmsDb * rmsDb
            zcrSum += zc.toDouble() / FRAME
            frameCount++
            p += HOP
        }
        if (frameCount < 5) return null

        val f = FloatArray(DIM)
        // энергия по полосам, центрированная
        var meanB = 0.0
        for (b in 0 until BANDS) meanB += bandSum[b] / frameCount
        meanB /= BANDS
        for (b in 0 until BANDS) f[b] = (bandSum[b] / frameCount - meanB).toFloat()
        val cen = centroidS / frameCount
        val spread = spreadS / frameCount
        val flat = flatS / frameCount
        val flux = if (frameCount > 1) fluxS / (frameCount - 1) else 0.0
        val eMean = energySum / frameCount
        val eStd = sqrt((energySq / frameCount - eMean * eMean).coerceAtLeast(0.0))
        val zcr = zcrSum / frameCount
        f[BANDS + 0] = ((cen - 60) / 60).toFloat() // 0..~1 преобладание высоких
        f[BANDS + 1] = (spread / 200).toFloat()
        f[BANDS + 2] = (flat * 50).toFloat() // грубый голос −0.55 … 0.2
        f[BANDS + 3] = (flux * 3).toFloat()
        f[BANDS + 4] = ((eMean + 40) / 30).toFloat() // громкость
        f[BANDS + 5] = (eStd / 10).toFloat() // «динамика»
        f[BANDS + 6] = (zcr * 5).toFloat() // шумность
        f[BANDS + 7] = 0f
        return f
    }

    private fun fft() {
        for (i in 0 until N_FFT) {
            val j = bitrev[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= N_FFT) {
            val ang = -2.0 * Math.PI / len
            val wRe = cos(ang).toFloat()
            val wIm = kotlin.math.sin(ang).toFloat()
            var i = 0
            while (i < N_FFT) {
                var curRe = 1f
                var curIm = 0f
                for (k in 0 until len / 2) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + len / 2] * curRe - im[i + k + len / 2] * curIm
                    val vIm = re[i + k + len / 2] * curIm + im[i + k + len / 2] * curRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + len / 2] = uRe - vRe
                    im[i + k + len / 2] = uIm - vIm
                    val nRe = curRe * wRe - curIm * wIm
                    curIm = curRe * wIm + curIm * wRe
                    curRe = nRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    // ---------------------------------------------------------------- математика

    fun distance(rawA: FloatArray, rawB: FloatArray): Float {
        if (rawA.size != rawB.size) return Float.MAX_VALUE
        val a = normalize(rawA)
        val b = normalize(rawB)
        // полосы сравниваем в одинаковых масштабах (отличия тембра), плюс тонкие показатели
        val sa = std(a, 0, BANDS)
        val sb = std(b, 0, BANDS)
        var s = 0.0
        for (i in 0 until BANDS) {
            val d = (a[i] / sa) - (b[i] / sb)
            s += d * d
        }
        var t = 0.0
        for (i in BANDS until DIM) {
            val d = a[i] - b[i]
            t += d * d
        }
        return (sqrt(s / BANDS) + 0.6 * sqrt(t / (DIM - BANDS))).toFloat()
    }

    private fun std(v: FloatArray, from: Int, to: Int): Float {
        var m = 0.0
        for (i in from until to) m += v[i]
        m /= (to - from)
        var s = 0.0
        for (i in from until to) {
            val d = v[i] - m
            s += d * d
        }
        return (sqrt(s / (to - from)) + 1e-3).toFloat()
    }

    /**
     * Центрирование вектора: вычитаем средний уровень по полосам.
     * Громкость записи (телефон у рта или в кармане) сильно сдвигает все полосы разом,
     * из-за этого один и тот же голос давал расстояние 1.2–1.7. После центрирования
     * сравнивается форма спектра, а не общая громкость.
     */
    fun normalize(v: FloatArray): FloatArray {
        val out = v.copyOf()
        if (v.size < BANDS) return out
        var m = 0.0
        for (i in 0 until BANDS) m += v[i]
        m /= BANDS
        for (i in 0 until BANDS) out[i] = (v[i] - m).toFloat()
        return out
    }

    fun centroidOf(list: List<FloatArray>): FloatArray? {
        if (list.isEmpty()) return null
        val c = FloatArray(DIM)
        for (f in list) for (i in 0 until DIM) c[i] += f[i]
        for (i in 0 until DIM) c[i] /= list.size
        return c
    }

    /**
     * Вектор в строку. ВАЖНО: форматируем с ЛОКАЛЬЮ США — иначе на русском телефоне
     * десятичным разделителем становится запятая, и строка разваливается: вместо 32 чисел
     * получается мусор, deserialize возвращает null, и голос не сохраняется.
     */
    fun serialize(f: FloatArray): String =
        f.joinToString(",") { String.format(java.util.Locale.US, "%.3f", it) }

    fun deserialize(s: String?): FloatArray? {
        if (s.isNullOrBlank()) return null
        return try {
            var parts = s.split(",")
            // Старые записи могли сохран��ться с запятой как разделителем дробной части
            // («-4,812»): тогда чисел получается в два раза больше, чем нужно. Склеиваем пары.
            if (parts.size != DIM) {
                val fixed = StringBuilder()
                var i = 0
                while (i < parts.size) {
                    val p = parts[i].trim()
                    val next = parts.getOrNull(i + 1)?.trim()
                    if (next != null && next.length == 3 && next.all { it.isDigit() }) {
                        fixed.append(p).append('.').append(next).append(',')
                        i += 2
                    } else {
                        fixed.append(p).append(',')
                        i++
                    }
                }
                parts = fixed.toString().trim(',').split(",")
            }
            if (parts.size != DIM) return null
            FloatArray(DIM) { parts[it].toFloat() }
        } catch (_: Exception) {
            null
        }
    }

    /** Прочитать WAV (16-бит PCM) целиком: данные и частоту дискретизации. */
    fun readWav(file: File): Pair<ByteArray, Int>? {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 44) return null
                val header = ByteArray(44)
                raf.readFully(header)
                val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                if (String(header, 0, 4) != "RIFF" || String(header, 8, 4) != "WAVE") return null
                val rate = bb.getInt(24)
                val dataLen = Integer.toUnsignedLong(bb.getInt(40)).toInt()
                val len = minOf(dataLen, (raf.length() - 44).toInt())
                if (len <= 0) return null
                val data = ByteArray(len)
                raf.seek(44)
                raf.readFully(data)
                data to rate
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Колористика для отображения: устойчивый цвет по индексу голоса. */
    fun colorFor(index: Int): Long = when (((index % 6) + 6) % 6) {
        0 -> 0xFF4C8DFF
        1 -> 0xFF3DDC97
        2 -> 0xFFFFC857
        3 -> 0xFFC69CFF
        4 -> 0xFFFF8FA3
        else -> 0xFF5FD3E8
    }

}
