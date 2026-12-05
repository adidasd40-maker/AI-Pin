package info.dspin.app.asr

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import info.dspin.app.audio.Fingerprint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer

/**
 * Офлайн-распознавание речи на телефоне через sherpa-onnx.
 *
 * Поддерживаются модели из [ModelSpec]: GigaAM (Сбер, CTC) и Zipformer-RU (transducer).
 * Модель лежит в files/asr/<dir>/, выбор модели — в настройках приложения.
 */
class LocalAsr(private val context: Context) {

    private val recognizerLock = Mutex()
    private var recognizer: OfflineRecognizer? = null
    private var loadedDir: String? = null

    data class ModelInfo(val installed: Boolean, val files: List<String>, val sizeMb: Long)

    /**
     * Каталоги моделей, которые текущая sherpa-onnx не читает.
     * Пусто: обновились до sherpa-onnx 2.0.1 — она поддерживает GigaAM v4 и Multilingual v2.
     */
    private val UNSUPPORTED_DIRS = setOf("gigaam-v4", "gigaam-multilingual")

    fun dirFor(spec: ModelSpec): File = File(context.filesDir, "asr/${spec.dir}")

    /** Имя файла на телефоне (может отличаться от имени в репозитории). */
    fun localName(f: ModelFile): String = f.asName ?: f.name

    fun isInstalled(spec: ModelSpec): Boolean =
        spec.files.all { f -> File(dirFor(spec), localName(f)).let { it.exists() && it.length() > 0 } }

    fun info(spec: ModelSpec = ModelSpec.GIGAAM_V3): ModelInfo {
        val files = spec.files.map { localName(it) to File(dirFor(spec), localName(it)) }
        val installed = files.all { it.second.exists() && it.second.length() > 0 }
        return ModelInfo(installed, files.filter { it.second.exists() }.map { it.first }, files.sumOf { it.second.length() } / 1024 / 1024)
    }

    /** Готова ли модель (установлена и загружена в память). */
    fun isReady(spec: ModelSpec = ModelSpec.GIGAAM_V3): Boolean = isInstalled(spec)

    /**
     * Установка скачанных файлов: копируем с нужными правками (BPE-токены и т. п.).
     * Вызывается из [ModelDownloader] после загрузки.
     */
    /**
     * Проверка совместимости модели с установленной sherpa-onnx.
     * GigaAM v4 и Multilingual v2 используют новый ONNX-граф, которого нет в 1.13.8:
     * попытка загрузки роняет процесс (нативное падение, не исключение).
     */
    fun isSupported(spec: ModelSpec): Boolean = spec.dir !in UNSUPPORTED_DIRS

    fun install(spec: ModelSpec, downloaded: Map<String, File>) {
        val dir = dirFor(spec)
        dir.mkdirs()
        for (f in spec.files) {
            val src = downloaded[f.name] ?: continue
            val target = File(dir, localName(f))
            when (f.transform) {
                ModelFile.Transform.NONE -> if (src.absolutePath != target.absolutePath) src.copyTo(target, overwrite = true)
                ModelFile.Transform.PATCH_BPE -> {
                    // SentencePiece-модель: sherpa транзиция требует <blk> на месте <unk>.
                    val lines = src.readLines().map { line ->
                        val id = line.substringAfterLast(' ', "").trim()
                        if (line.startsWith("<unk>") && id == "0") "<blk> 0" else line
                    }
                    target.writeText(lines.joinToString("\n") + "\n")
                }
                ModelFile.Transform.FIX_TOKENS -> {
                    // CTC: вместо <blk> sherpa ждёт <blank>.
                    target.writeText(src.readLines().joinToString("\n") { l -> if (l.startsWith("<blk>")) l.replace("<blk>", "<blank>") else l } + "\n")
                }
            }
        }
        // новая модель — старый распознаватель освобождаем и загрузим заново при первом файле
        runCatching { recognizer?.release() }
        recognizer = null
        loadedDir = null
        // служебный файл от прежних версий GigaAM
        File(dir, "tokens_sherpa.txt").delete()
    }

    private suspend fun ensureRecognizer(spec: ModelSpec): OfflineRecognizer = recognizerLock.withLock {
        recognizer?.takeIf { loadedDir == spec.dir }?.let { return it }
        runCatching { recognizer?.release() }
        recognizer = null
        val dir = dirFor(spec)
        if (!isSupported(spec)) throw IllegalStateException("Модель «${spec.title}» требует более новую sherpa-onnx — выберите другую")
        if (!isInstalled(spec)) throw IllegalStateException("Офлайн-модель «${spec.title}» не скачана")
        val tokens = File(dir, "tokens.txt")
        // GigaAM (v3, v4, Multilingual) ждёт 64 признака, Zipformer — 80.
        // Раньше для всех стояло 80, и загрузка GigaAM v4 падала в нативном коде без исключения.
        val featureDim = when (spec.family) {
            ModelSpec.Family.GIGAAM -> 64
            ModelSpec.Family.ZIPFORMER -> 80
        }
        val feat = FeatureConfig(sampleRate = 16_000, featureDim = featureDim)
        val modelConfig = when (spec.kind) {
            ModelSpec.Kind.CTC -> OfflineModelConfig(
                nemo = OfflineNemoEncDecCtcModelConfig(model = File(dir, "model.int8.onnx").absolutePath),
                tokens = tokens.absolutePath,
                numThreads = 2,
                // ВАЖНО: тип определяет загрузчик sherpa. Для GigaAM v3/v4/Multilingual нужен
                // "gigaam"; "nemo_ctc" подходит только старому формату и роняет процесс на v4.
                modelType = if (spec.family == ModelSpec.Family.GIGAAM) "gigaam" else "nemo_ctc",
            )
            ModelSpec.Kind.TRANSDUCER -> OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = File(dir, "encoder.int8.onnx").absolutePath,
                    decoder = File(dir, "decoder.onnx").absolutePath,
                    joiner = File(dir, "joiner.int8.onnx").absolutePath,
                ),
                tokens = tokens.absolutePath,
                numThreads = 2,
                modelType = "zipformer",
            )
        }
        // decoding_method обязателен: с пустой строкой sherpa-onnx падает в нативном коде.
        val config = OfflineRecognizerConfig(
            featConfig = feat,
            modelConfig = modelConfig,
            decodingMethod = "greedy_search",
        )
        // assetManager = null: модель лежит на внутреннем диске приложения.
        val r = OfflineRecognizer(null, config)
        recognizer = r
        loadedDir = spec.dir
        return r
    }

    /** Расшифровать файл WAV 16 кГц выбранной моделью. */
    suspend fun transcribe(file: File, spec: ModelSpec = ModelSpec.GIGAAM_V3): String = withContext(Dispatchers.Default) {
        val (pcm, rate) = Fingerprint.readWav(file) ?: return@withContext ""
        if (rate != 16000) return@withContext ""
        val samples = FloatArray(pcm.size / 2)
        val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        var i = 0
        while (bb.remaining() >= 2) samples[i++] = bb.short / 32768f
        val rec = ensureRecognizer(spec)
        val stream = rec.createStream()
        try {
            stream.acceptWaveform(samples, 16000)
            rec.decode(stream)
            polish(rec.getResult(stream).text)
        } finally {
            runCatching { stream.release() }
        }
    }

    private fun polish(text: String): String {
        var t = text.replace('▁', ' ').replace("\u2581", " ")
        t = t.replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return ""
        t = Normalizer.normalize(t, Normalizer.Form.NFC)
        return t.replaceFirstChar { it.uppercase() }
    }

    fun release() {
        runCatching { recognizer?.release() }
        recognizer = null
        loadedDir = null
    }

    companion object {
        /** Шаблон «как есть» для старых вызовов (только сохранение совместимости имён). */
        const val TOTAL_MB = 215L
    }
}
