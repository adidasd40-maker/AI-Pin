package info.dspin.app.audio

import android.content.Context
import android.media.MediaPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Проигрывание записанного дня прямо в приложении.
 *
 * Что умеет:
 *  - проиграть весь разговор по порядку (фрагмент за фрагментом);
 *  - проиграть один участок (одну реплику);
 *  - проиграть выбранный диапазон фрагментов;
 *  - остановиться в любой момент и продолжить с того же места.
 *
 * Зачем: расшифровка ошибается («поставь стёлку» вместо «поставь стенку»),
 * и понять смысл можно только послушав оригинал.
 */
object AudioPlayback {

    data class State(
        val playing: Boolean = false,
        val currentSegmentId: Long = -1,
        /** Что показываем в подписи: «Реплика 3 из 12» или название разговора. */
        val title: String = "",
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        /** true — играем очередь (весь разговор или диапазон), false — одну реплику. */
        val queueMode: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private var queue: List<Pair<Long, String>> = emptyList()
    private var queuePos = 0

    /** Проиграть один файл (одна реплика). */
    fun playOne(segmentId: Long, file: File, title: String = "") {
        stopInternal()
        queue = emptyList()
        queuePos = 0
        startFile(segmentId, file, title, queueMode = false)
    }

    /**
     * Проиграть список файлов по порядку.
     * [items] — пары «id реплики → путь к файлу».
     */
    fun playQueue(items: List<Pair<Long, String>>, title: String = "") {
        if (items.isEmpty()) return
        stopInternal()
        queue = items
        queuePos = 0
        val (id, path) = items[0]
        val f = File(path)
        if (!f.exists()) {
            queuePos = 1
            playNextInQueue()
            return
        }
        startFile(id, f, "$title · 1 из ${items.size}", queueMode = true)
    }

    /** Пауза или продолжение. */
    fun togglePause() {
        val p = player ?: return
        runCatching {
            if (p.isPlaying) {
                p.pause()
                _state.value = _state.value.copy(playing = false)
            } else {
                p.start()
                _state.value = _state.value.copy(playing = true)
            }
        }
    }

    /** Остановить и сбросить очередь. */
    fun stop() {
        stopInternal()
        _state.value = State()
    }

    private fun stopInternal() {
        ticker?.cancel()
        ticker = null
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        queue = emptyList()
        queuePos = 0
    }

    private fun startFile(segmentId: Long, file: File, title: String, queueMode: Boolean, seekMs: Int = 0) {
        if (!file.exists() || file.length() == 0L) {
            if (queueMode) {
                queuePos++
                playNextInQueue()
            } else {
                _state.value = State(playing = false, title = "Запись этого фрагмента удалена")
            }
            return
        }
        val mp = MediaPlayer()
        player = mp
        runCatching {
            mp.setDataSource(file.absolutePath)
            mp.prepare()
            if (seekMs > 0) mp.seekTo(seekMs)
            mp.start()
        }.onFailure {
            runCatching { mp.release() }
            player = null
            _state.value = State(playing = false, title = "Не удалось включить запись")
            return
        }
        _state.value = State(
            playing = true,
            currentSegmentId = segmentId,
            title = title,
            positionMs = seekMs.toLong(),
            durationMs = mp.duration.toLong(),
            queueMode = queueMode,
        )
        mp.setOnCompletionListener {
            if (queueMode) {
                queuePos++
                playNextInQueue()
            } else {
                _state.value = _state.value.copy(playing = false, positionMs = _state.value.durationMs)
            }
        }
        ticker?.cancel()
        ticker = scope.launch {
            while (player === mp) {
                runCatching {
                    if (mp.isPlaying) {
                        _state.value = _state.value.copy(positionMs = mp.currentPosition.toLong())
                    }
                }
                delay(250)
            }
        }
    }

    private fun playNextInQueue() {
        if (queuePos >= queue.size) {
            stopInternal()
            _state.value = State()
            return
        }
        val (id, path) = queue[queuePos]
        val total = queue.size
        startFile(id, File(path), "${_state.value.title.substringBefore(" · ")} · ${queuePos + 1} из $total", queueMode = true)
        // Если файл не открылся, startFile сам перейдёт к следующему.
    }

    /** Перемотка внутри текущего файла. */
    fun seekTo(ms: Long) {
        val p = player ?: return
        runCatching {
            p.seekTo(ms.toInt())
            _state.value = _state.value.copy(positionMs = ms)
        }
    }

    fun formatTime(ms: Long): String {
        val total = (ms / 1000).toInt()
        return "%d:%02d".format(total / 60, total % 60)
    }
}
