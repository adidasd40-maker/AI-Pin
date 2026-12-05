package info.dspin.app.tools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import info.dspin.app.asr.LocalAsr
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Отладочные команды через adb (в интерфейсе недоступны):
 *  - cmd=asr   path=/sdcard/Download/x.wav — прогнать файл через офлайн-модель;
 *  - cmd=file  path=... — положить разложенный JSON-запрос и отчёт в общую папку Download
 *    (в релизе внутренние файлы недоступны через run-as, поэтому пишем во внешнюю память).
 */
class TestToolsReceiver : BroadcastReceiver() {

    private fun out(context: Context, name: String): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, name)

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val logFile = out(app, "test_result.txt")
        val sb = StringBuilder()
        fun log(line: String) {
            sb.appendLine(line)
            runCatching { logFile.writeText(sb.toString()) }
        }
        val cmd = intent.getStringExtra("cmd") ?: return
        try {
            when (cmd) {
                "remind" -> {
                    // Тест голосовой команды: как будто распознали фразу целиком.
                    // Текст можно передать обычной строкой или HEX-ом (пробелы ломает adb shell).
                    val hex = intent.getStringExtra("hex")
                    val phrase = if (hex != null) {
                        val bytes = ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
                        String(bytes, Charsets.UTF_8)
                    } else {
                        intent.getStringExtra("text") ?: return
                    }
                    log("phrase: $phrase")
                    val r = kotlinx.coroutines.runBlocking {
                        info.dspin.app.reminders.Reminders.handleUtterance(app, phrase, System.currentTimeMillis())
                    }
                    if (r == null) {
                        log("NOT A REMINDER")
                    } else {
                        val f = java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.forLanguageTag("ru"))
                        log("REMINDER #${r.id}: «${r.text}»")
                        log("  действие: ${f.format(java.util.Date(r.dueAt))}")
                        log("  уведомление: ${f.format(java.util.Date(r.notifyAt))} (за ${r.leadMinutes} мин)")
                    }
                }
                "asrv4" -> {
                    // Проверка распознавания на GigaAM v4 напрямую.
                    kotlinx.coroutines.runBlocking {
                        try {
                            val asr = info.dspin.app.asr.LocalAsr(app)
                            val spec = info.dspin.app.asr.ModelSpec.GIGAAM_V4
                            log("v4 установлена: " + asr.isInstalled(spec))
                            val f = java.io.File(app.filesDir, "asr/test_rus.wav")
                            log("файл есть: " + f.exists() + " " + f.length())
                            log("НАЧИНАЮ РАСПОЗНАВАНИЕ v4")
                            val t = asr.transcribe(f, spec)
                            log("РЕЗУЛЬТАТ v4: [" + t.take(200) + "]")
                        } catch (t: Throwable) {
                            log("ОШИБКА v4: " + t.javaClass.simpleName + ": " + t.message)
                            log(t.stackTraceToString().take(600))
                        }
                    }
                }                "balance" -> {
                    // Проверка уведомления «кончились средства DeepSeek».
                    info.dspin.app.pipeline.BalanceAlert.show(app, "Пополнение: ${info.dspin.app.pipeline.BalanceAlert.URL}")
                    log("balance alert shown")
                }
                "showdue" -> {
                    info.dspin.app.reminders.Reminders.flushDue(app)
                    log("flushDue done")
                }
                "asr" -> {
                    // Модель для проверки берётся из extra model (каталог), по умолчанию GigaAM.
                    val wanted = info.dspin.app.asr.ModelSpec.byDir(intent.getStringExtra("model"))
                        ?: info.dspin.app.asr.ModelSpec.GIGAAM_V3
                    log("model=${wanted.dir} (${wanted.title})")
                    // Для проверки на эмуляторе: модель можно заранее положить в общую папку
                    // Android/data/<pkg>/files/asr/<dir>/ — здесь она устанавливается штатным путём.
                    val asr = LocalAsr(app)
                    if (!asr.isInstalled(wanted)) {
                        val src = out(app, "asr/${wanted.dir}")
                        val files = wanted.files.associate { f -> f.name to File(src, f.name) }.filterValues { it.exists() }
                        if (files.isNotEmpty()) {
                            asr.install(wanted, files)
                            log("model installed from external storage: ${files.keys}")
                        }
                    }
                    val path = intent.getStringExtra("path") ?: return
                    val dst = File(app.filesDir, "test_input.wav")
                    File(path).inputStream().use { i -> FileOutputStream(dst).use { i.copyTo(it) } }
                    log("copied ${dst.length()} bytes, installed=${asr.isInstalled(wanted)}")
                    log("файлы модели: " + wanted.files.joinToString { f ->
                        val x = File(asr.dirFor(wanted), f.name)
                        "${f.name}=${x.length()}"
                    })
                    val t0 = System.currentTimeMillis()
                    val text = kotlinx.coroutines.runBlocking { asr.transcribe(dst, wanted) }
                    log("DONE ${System.currentTimeMillis() - t0} ms")
                    log("TEXT: $text")
                    dst.delete()
                }
            }
        } catch (e: Throwable) {
            val sw = StringWriter()
            e.printStackTrace(PrintWriter(sw))
            log("ERROR: $sw")
        }
    }
}
