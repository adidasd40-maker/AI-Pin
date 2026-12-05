package info.dspin.app.tools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * Служебный плеер для отладки диаризации: проигрывает файлы по очереди с громкостью в динамик.
 * Управление — только по отладочной команде (adb), в обычном интерфейсе недоступно.
 */
class TestPlaybackReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val files = intent.getStringExtra("files")?.split("|")?.filter { it.isNotBlank() } ?: return
        val gapMs = intent.getIntExtra("gap", 4000).toLong()
        if (job?.isActive == true) job?.cancel()
        job = scope.launch {
            for (path in files) {
                val f = File(path)
                if (!f.exists()) {
                    Log.w("DSPinTest", "нет файла $path")
                    continue
                }
                val mp = MediaPlayer()
                try {
                    mp.setDataSource(context, Uri.fromFile(f))
                    mp.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC)
                    mp.setVolume(1f, 1f)
                    mp.setOnCompletionListener { }
                    mp.prepare()
                    mp.start()
                    Log.i("DSPinTest", "играю ${f.name}")
                    while (mp.isPlaying) delay(200)
                } catch (e: Exception) {
                    Log.e("DSPinTest", "ошибка: ${e.message}")
                }
                mp.release()
                delay(gapMs)
            }
            Log.i("DSPinTest", "готово")
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var job: Job? = null
    }
}
