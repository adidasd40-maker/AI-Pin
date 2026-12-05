package info.dspin.app.asr

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Скачивание офлайн-модели прямо на телефон (один раз, без компьютера).
 * Модель выбирается в настройках ([spec]), файлы качаются с Hugging Face,
 * прогресс показывается на экране.
 */
class ModelDownloader(context: Context) {

    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    data class State(
        val downloading: Boolean = false,
        val bytesDone: Long = 0,
        val bytesTotal: Long = 0,
        val currentFile: String = "",
        val speedKbps: Long = 0,
        val error: String = "",
        val done: Boolean = false,
    ) {
        val progress: Float get() = if (bytesTotal <= 0) 0f else (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f)
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Какую модель качать. */
    var spec: ModelSpec = ModelSpec.GIGAAM_V3
        set(value) {
            field = value
            _state.update { it.copy(error = "", done = false, bytesDone = 0, bytesTotal = value.totalBytes) }
        }

    private fun dir(spec: ModelSpec) = File(app.filesDir, "asr/${spec.dir}")

    fun neededMb(): Long = spec.totalBytes / 1024 / 1024

    fun freeMb(): Long {
        val stat = StatFs(app.filesDir.absolutePath)
        return stat.availableBytes / 1024 / 1024
    }

    fun start(specOverride: ModelSpec? = null) {
        if (job?.isActive == true) return
        if (specOverride != null) spec = specOverride
        val chosen = spec
        val need = neededMb() + 200
        if (freeMb() < need) {
            _state.update { it.copy(error = "Мало места на телефоне: нужно ещё $need МБ") }
            return
        }
        val target = dir(chosen).apply { mkdirs() }
        val tmp = File(app.cacheDir, "asr/").apply { mkdirs() }
        _state.update {
            it.copy(downloading = true, error = "", done = false, bytesDone = 0, bytesTotal = chosen.totalBytes)
        }
        job = scope.launch {
            try {
                val downloaded = mutableMapOf<String, File>()
                for (file in chosen.files) {
                    val part = File(tmp, "${chosen.dir}_${file.name}.part")
                    val ready = File(target, file.name)
                    val needsProcessing = file.transform != ModelFile.Transform.NONE
                    if (!needsProcessing && ready.exists() && ready.length() == file.size) {
                        _state.update { it.copy(bytesDone = it.bytesDone + file.size, currentFile = file.name) }
                        downloaded[file.name] = ready
                        continue
                    }
                    downloadOne(chosen, file, part)
                    downloaded[file.name] = part
                }
                // 17: проверяем, что скачались ровно те размеры, что указаны в каталоге.
                // Недокачанный или битый файл не должен попасть в установку —
                // иначе модель «установлена», но распознавание падает.
                for (f in chosen.files) {
                    val got = downloaded[f.name] ?: continue
                    if (got.length() != f.size) {
                        throw IOException(
                            "Файл ${f.name} скачан не полностью: ${got.length()} из ${f.size} байт",
                        )
                    }
                }
                _state.update { it.copy(currentFile = "устанавливаю модель…") }
                LocalAsr(app).install(chosen, downloaded)
                // после установки промежуточные файлы не нужны
                downloaded.values.forEach { f -> if (f.parentFile?.absolutePath == tmp.absolutePath) f.delete() }
                _state.update { it.copy(downloading = false, done = true, currentFile = "") }
            } catch (e: Exception) {
                _state.update { it.copy(downloading = false, error = "Не удалось скачать: ${e.message}") }
            }
        }
    }

    /**
     * Скачать файл с продолжением.
     *
     * Если прошлая попытка оборвалась, в .part уже лежит часть файла — просим у сервера
     * только остаток через заголовок Range. Раньше файл каждый раз открывался с нуля
     * (FileOutputStream), и при плохой сети модель не удавалось докачать никогда.
     */
    private fun downloadOne(spec: ModelSpec, file: ModelFile, part: File) {
        val have = if (part.exists()) part.length() else 0L
        if (have > 0 && have == file.size) return // уже скачано целиком
        val builder = Request.Builder().url(spec.url(file.name))
        if (have > 0) builder.header("Range", "bytes=$have-")
        val req = builder.build()
        client.newCall(req).execute().use { resp ->
            // 206 — сервер отдал остаток, 200 — начал сначала (тогда пишем с нуля).
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val append = have > 0 && resp.code == 206
            if (!append && part.exists()) part.delete()
            val body = resp.body ?: throw IOException("Пустое тело")
            val total = if (body.contentLength() > 0) body.contentLength() else file.size
            val base = _state.value.bytesDone
            _state.update { it.copy(currentFile = file.name) }
            body.byteStream().use { input ->
                // Дозапись в конец, если сервер продолжил с места обрыва.
                FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(256 * 1024)
                    var written = 0L
                    var lastTick = System.currentTimeMillis()
                    var lastBytes = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        written += n
                        val now = System.currentTimeMillis()
                        if (now - lastTick > 500) {
                            val kbps = (written - lastBytes) * 1000 / 1024 / maxOf(1, now - lastTick)
                            lastTick = now
                            lastBytes = written
                            _state.update {
                                it.copy(
                                    bytesDone = base + written,
                                    bytesTotal = maxOf(it.bytesTotal, base + total),
                                    speedKbps = kbps,
                                )
                            }
                        }
                    }
                }
            }
        }
        val got = part.length()
        if (file.size > 0 && got != file.size) throw IOException("Файл ${file.name} скачался не полностью ($got из ${file.size})")
        _state.update { it.copy(bytesDone = _state.value.bytesDone.coerceAtLeast(0)) }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _state.update { it.copy(downloading = false) }
    }

    /** Удалить модель с телефона. */
    fun delete(spec: ModelSpec = this.spec) = scope.launch {
        dir(spec).deleteRecursively()
        _state.update { State() }
    }

    fun clearError() = _state.update { it.copy(error = "", done = false) }
}
