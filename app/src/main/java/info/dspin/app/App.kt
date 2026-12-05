package info.dspin.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        // Канал и проверка напоминаний при запуске: если что-то пропустили, покажем сразу.
        info.dspin.app.reminders.Reminders.createChannel(this)
        info.dspin.app.pipeline.BalanceAlert.channel(this)
        info.dspin.app.reminders.Reminders.flushDue(this)
        // Отладка: команды для разработчика лежат в files/cmd_*.txt (кладём через adb).
        // Формат: первая строка — команда, результат — files/cmd_result.txt.
        scope.launch {
            val dir = filesDir
            val asrFile = File(dir, "cmd_asr.txt")
            if (asrFile.exists()) {
                val path = asrFile.readText().trim()
                asrFile.delete()
                val out = File(dir, "cmd_result.txt")
                try {
                    out.writeText("start $path\n")
                    val engine = info.dspin.app.asr.LocalAsr(this@App)
                    val t0 = System.currentTimeMillis()
                    val text = engine.transcribe(File(path))
                    out.appendText("ready=${engine.isReady()} ms=${System.currentTimeMillis() - t0}\nTEXT: $text")
                } catch (t: Throwable) {
                    out.appendText("ERROR: ${t.stackTraceToString()}")
                }
            }
        }
    }

    companion object {
        lateinit var instance: App
            private set
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
