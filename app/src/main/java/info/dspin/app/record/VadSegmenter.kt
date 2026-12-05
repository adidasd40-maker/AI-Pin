package info.dspin.app.record

import info.dspin.app.data.Settings
import java.io.File
import java.util.ArrayDeque
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Детектор речи + нарезка.
 *
 * Работает так же, как "умные микрофоны" Пина: сначала решается, есть ли в кадре речь,
 * и только речь складывается в файл. Кадры без речи хранятся в кольцевом буфере и приклеиваются
 * как хвост тишины (pre-roll), чтобы не обрезать начало фразы.
 *
 * Сегмент начинается быстрым маркером активности (перебивания, короткая реплика),
 * а заканчивается только после паузы silenceHoldMs или после принудительного разделения
 * слишком длинного монолога (не больше 120 секунд — лимита ASR).
 */
class VadSegmenter(
    private val settings: Settings,
    private val listener: Listener,
) {
    interface Listener {
        fun onSegmentReady(file: File, startOfSpeechMs: Long, endOfSpeechMs: Long, displayStart: Long, displayEnd: Long, manual: Boolean)
        fun onLevel(db: Float, speaking: Boolean)
        fun onError(message: String)
    }

    var dir: File = File("/")
        set(value) {
            field = value
            value.mkdirs()
        }

    private val sampleRate = settings.sampleRate
    private val frameMs = settings.frameMs
    private val frameBytes = sampleRate * frameMs / 1000 * 2
    private val preRollFrames = (settings.preRollMs / frameMs).coerceAtLeast(3)
    private val maxChunkFrames = (((settings.maxChunkSec * 1000L - 150) / frameMs)).coerceAtLeast(100L)

    private val accum = ByteArray(frameBytes)
    private var accumLen = 0
    private val ring = ArrayDeque<ByteArray>()
    private var writtenBytes = 0L

    private var active = false
    private var speechStartMs = 0L
    private var lastVoiceMs = 0L
    private var silenceFrames = 0
    private var segFrames = 0L
    private var hasSpeech = false
    private var writer: WavWriter? = null
    private var currentFile: File? = null

    private var manualMode = false

    private var smoothDb = -90f
    private var noiseDb = -72f
    private var frames = 0L

    /** Сброс состояния (при перезапуске микрофона). */
    fun reset() {
        ring.clear()
        if (active) {
            writer?.finish()
            currentFile?.delete()
        }
        active = false
        writer = null
        currentFile = null
        accumLen = 0
        segFrames = 0
        hasSpeech = false
        silenceFrames = 0
        manualMode = false
    }

    /**
     * Подача аудио. [baseMs] — время самого первого байта в буфере.
     */
    fun feed(buf: ByteArray, baseMs: Long, readable: Int) {
        var off = 0
        while (off < readable) {
            val take = minOf(frameBytes - accumLen, readable - off)
            System.arraycopy(buf, off, accum, accumLen, take)
            off += take
            accumLen += take
            if (accumLen == frameBytes) {
                // время конца кадра
                val frameEnd = baseMs + (writtenBytes + frameBytes) * 1000L / (sampleRate * 2L)
                writtenBytes += frameBytes
                processFrame(accum.copyOf(), frameEnd)
                accumLen = 0
            }
        }
    }

    private fun processFrame(frame: ByteArray, frameEndMs: Long) {
        val db = rmsDb(frame)
        smoothDb = if (frames == 0L) db else smoothDb * 0.55f + db * 0.45f
        frames++

        val manualThreshold = settings.thresholdDb
        val adaptive = (noiseDb + 9f).coerceAtLeast(manualThreshold - 5f)
        val threshold = if (manualMode) manualThreshold - 6f else maxOf(manualThreshold, adaptive)
        val voiced = smoothDb > threshold

        if (!voiced) noiseDb = (noiseDb * 0.995f + db * 0.005f).coerceAtLeast(-85f)

        // Только настоящий голос. Раньше здесь было `voiced || active`: пока открыт сегмент,
        // индикатор горел "речь" и в полной тишине — диаграмма становилась зелёной навсегда.
        listener.onLevel(smoothDb, voiced)

        if (!active) {
            ring.addLast(frame)
            while (ring.size > preRollFrames) ring.removeFirst()
            if (voiced || manualMode) {
                beginSegment(frameEndMs - frameMs, preRoll = preRollFrames)
                silenceFrames = 0
                hasSpeech = true
                lastVoiceMs = frameEndMs
            }
            return
        }

        // запись идёт
        writer?.write(frame, frame.size)
        segFrames++
        if (voiced) {
            hasSpeech = true
            lastVoiceMs = frameEndMs
            silenceFrames = 0
        } else {
            silenceFrames++
        }

        if (segFrames >= maxChunkFrames) {
            // Монолог не прерываем: продолжаем новый файл с этого же кадра,
            // режим ручной записи (если был) сохраняется.
            endSegment(frameEndMs, manual = false)
            beginSegment(frameEndMs, preRoll = 0)
            writer?.write(frame, frame.size)
            segFrames = 1
            hasSpeech = voiced || silenceFrames == 0
            if (voiced) lastVoiceMs = frameEndMs
            return
        }

        if (silenceFrames > 0 && frameEndMs - lastVoiceMs >= settings.silenceHoldMs) {
            endSegment(lastVoiceMs, manual = false)
        }
    }

    private fun beginSegment(speechStart: Long, preRoll: Int) {
        val manual = manualMode
        val file = File(dir, WavWriter.segmentName(speechStart, manual))
        val w = WavWriter(file, sampleRate)
        currentManual = manual
        var n = minOf(preRoll, ring.size)
        // если pre-roll больше, чем есть — берём всё
        var i = ring.size - n
        while (i < ring.size) {
            val f = ring.elementAt(i)
            w.write(f, f.size)
            i++
        }
        ring.clear()
        writer = w
        currentFile = file
        active = true
        hasSpeech = false
        segFrames = n.toLong()
        speechStartMs = speechStart
        lastVoiceMs = speechStart
        silenceFrames = 0
    }

    private var currentManual = false

    private fun endSegment(speechEnd: Long, manual: Boolean) {
        val w = writer ?: return
        w.finish()
        val file = currentFile
        val wasManual = currentManual
        writer = null
        currentFile = null
        active = false
        currentManual = false
        val start = speechStartMs
        val end = speechEnd.coerceAtLeast(start + frameMs)
        if (file != null) {
            val duration = Wav.durationMs(file)
            if (hasSpeech && duration >= 500 && Wav.validate(file) == null) {
                listener.onSegmentReady(file, start, end, start, end + settings.tailMs, wasManual)
            } else {
                file.delete()
            }
        }
        hasSpeech = false
        segFrames = 0
        silenceFrames = 0
        manualMode = false
    }

    /** Ручная запись "сколько надо" — держим, пока пользователь не остановит. */
    fun startManual() {
        manualMode = true
        if (!active) {
            beginSegment(System.currentTimeMillis(), preRoll = preRollFrames.coerceAtMost(ring.size))
            manualMode = true
        }
    }

    /** Закрыть текущий сегмент сейчас (перед остановкой записи), чтобы он попал в базу. */
    fun flush() {
        if (!active) return
        // endSegment закрывает текущий фрагмент и сохраняет его в базу.
        endSegment(System.currentTimeMillis(), manualMode)
    }
    fun stopManual() {
        if (manualMode && active) {
            endSegment(System.currentTimeMillis(), manual = true)
        }
        manualMode = false
    }

    val isRecording: Boolean get() = active

    val isManualActive: Boolean get() = active && manualMode

    companion object {
        fun rmsDb(frame: ByteArray): Float {
            var sum = 0.0
            var i = 0
            while (i + 1 < frame.size) {
                val lo = frame[i].toInt() and 0xFF
                val hi = frame[i + 1].toInt()
                val s = ((hi shl 8) or lo).toShort().toInt()
                sum += s.toDouble() * s
                i += 2
            }
            if (i == 0) return -90f
            val rms = sqrt(sum / (i / 2))
            return (20 * log10((rms / 32768.0).coerceAtLeast(1e-9))).toFloat()
        }
    }
}
