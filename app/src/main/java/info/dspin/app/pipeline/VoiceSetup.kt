package info.dspin.app.pipeline

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import info.dspin.app.record.WavWriter
import info.dspin.app.speakers.SpeakerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Запись образца голоса (по умолчанию 30 секунд).
 *
 * Пишет отдельный поток с телефона (не мешая записи дня), считает отпечатки тембра
 * и сохраняет голос под именем. Владельцу достаточно одного образца — дальше этот голос
 * узнаётся в любой записи и подписывается в расшифровке.
 */
class VoiceSetup(context: Context) {

    private val app = context.applicationContext
    private val engine = SpeakerEngine(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    data class State(
        val recording: Boolean = false,
        val secondsLeft: Int = 0,
        val level: Float = -90f,
        val savedName: String = "",
        val error: String = "",
        val resultId: Long = 0,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun engine() = engine

    fun start(name: String, isSelf: Boolean, seconds: Int = 30) {
        if (job != null) return
        if (!hasPermission()) {
            _state.update { it.copy(error = "Нет разрешения на микрофон") }
            return
        }
        _state.update { it.copy(recording = true, secondsLeft = seconds, level = -90f, error = "", savedName = "", resultId = 0) }
        job = scope.launch {
            val out = File(app.filesDir, "voices/tmp_${System.currentTimeMillis()}.wav")
            out.parentFile?.mkdirs()
            var ar: AudioRecord? = null
            try {
                val rate = 16_000
                val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    .coerceAtLeast(4096)
                ar = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
                if (ar.state != AudioRecord.STATE_INITIALIZED) {
                    _state.update { it.copy(recording = false, error = "Микрофон недоступен — закройте другие приложения с микрофоном") }
                    return@launch
                }
                val writer = WavWriter(out, rate)
                ar.startRecording()
                val buf = ByteArray(minBuf)
                val started = System.currentTimeMillis()
                var levelPaint = 0L
                while (true) {
                    val elapsedSec = (System.currentTimeMillis() - started) / 1000
                    val left = (seconds - elapsedSec).coerceAtLeast(0L).toInt()
                    val n = ar.read(buf, 0, buf.size)
                    if (n > 0) {
                        writer.write(buf, n)
                        if (System.currentTimeMillis() - levelPaint > 120) {
                            levelPaint = System.currentTimeMillis()
                            _state.update { it.copy(secondsLeft = left, level = rmsDb(buf, n)) }
                        }
                    }
                    if (left <= 0) break
                    _state.update { it.copy(secondsLeft = left) }
                }
                writer.finish()
                val vectors = engine.vectorsFromFile(out)
                if (vectors.isEmpty()) {
                    _state.update { it.copy(recording = false, error = "Тишина в записи. Говорите ближе к микрофону и громче.") }
                    return@launch
                }
                val displayName = name.ifBlank { if (isSelf) "Я" else "Без имени" }
                val id = engine.saveVoice(0, displayName, vectors, isSelf = isSelf)
                engine.storeSample(out, if (isSelf) "владелец" else displayName)
                _state.update {
                    it.copy(recording = false, resultId = id, savedName = displayName, secondsLeft = 0, level = -90f)
                }
            } catch (t: Throwable) {
                _state.update { it.copy(recording = false, error = t.message ?: t.javaClass.simpleName) }
            } finally {
                try {
                    ar?.stop()
                } catch (_: Exception) {
                }
                ar?.release()
                out.delete()
                job = null
            }
        }
    }

    private fun rmsDb(buf: ByteArray, n: Int): Float {
        var sum = 0.0
        var i = 0
        var count = 0
        while (i + 1 < n) {
            val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt()
            sum += s.toDouble() * s
            count++
            i += 2
        }
        if (count == 0) return -90f
        val rms = Math.sqrt(sum / count)
        return (20 * Math.log10((rms / 32768.0).coerceAtLeast(1e-9))).toFloat()
    }

    fun cancel() {
        job?.cancel()
        job = null
        _state.update { it.copy(recording = false) }
    }

    fun clearResult() = _state.update { it.copy(resultId = 0, savedName = "", error = "") }
}
