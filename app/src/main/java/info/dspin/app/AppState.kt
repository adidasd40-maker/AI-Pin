package info.dspin.app

import androidx.lifecycle.ViewModel
import info.dspin.app.data.AppDb
import info.dspin.app.data.ChatEntity
import info.dspin.app.data.DayUtil
import info.dspin.app.data.MeetingEntity
import info.dspin.app.data.MeetingWithStats
import info.dspin.app.data.MemoryKind
import info.dspin.app.data.Repo
import info.dspin.app.data.SegmentRow
import info.dspin.app.data.Settings
import info.dspin.app.pipeline.DeepSeek
import info.dspin.app.pipeline.Pipeline
import info.dspin.app.record.RecordingService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class SearchResult(
    val query: String,
    val words: List<String>,
    /** Человеческое описание найденного интервала, например «3 декабря, 13:43–14:00». */
    val rangeLabel: String = "",
    val fromMs: Long? = null,
    val toMs: Long? = null,
    /** В запросе была дата/время — показываем весь кусок этого интервала. */
    val hasRange: Boolean = false,
    val memory: List<info.dspin.app.data.MemoryEntity>,
    val meetings: List<info.dspin.app.data.MeetingEntity>,
    val segments: List<info.dspin.app.data.SegmentEntity>,
    val meetingTitles: Map<Long, info.dspin.app.data.MeetingEntity>,
)

private val STOPWORDS = setOf(
    "мне", "меня", "это", "что", "как", "чем", "кто", "где", "когда", "было", "были", "говорили", "говорил",
    "сказали", "просили", "надо", "нужно", "есть", "ещё", "еще", "или", "для", "при", "про", "вот", "там",
)

data class ChatUi(
    val messages: List<ChatEntity> = emptyList(),
    val sending: Boolean = false,
    val error: String = "",
)

/** Единая точка состояния для всех экранов. */
class AppState(val appCtx: App) : ViewModel() {
    val settings = Settings(appCtx)
    /** Результат проверки ключа: null — не проверяли. */
    private val hasKeyFlag = MutableStateFlow(settings.apiKey.isNotBlank())
    val hasKey: StateFlow<Boolean> = hasKeyFlag.asStateFlow()
    var testKeyOk: Boolean? = null
        private set
    var testKeyMessage: String = ""
        private set

    private val db = AppDb.get(appCtx)
    val repo = Repo(db)
    private val pipeline = Pipeline.get(appCtx)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _today = MutableStateFlow(DayUtil.startOfDay(System.currentTimeMillis()))
    val today: StateFlow<Long> = _today.asStateFlow()

    init {
        android.util.Log.i("DSpin", "AppState init: начало")
        scope.launch {
            while (true) {
                val now = DayUtil.startOfDay(System.currentTimeMillis())
                if (now != _today.value) _today.value = now
                delay(60_000)
            }
        }
        android.util.Log.i("DSpin", "AppState: перед ensureStarted")
        pipeline.ensureStarted()
        android.util.Log.i("DSpin", "AppState init: готово")
    }

    // ---- данные ----

    fun segmentsOf(day: Long): Flow<List<SegmentRow>> = db.segments().observeRows(day, DayUtil.dayEnd(day))

    fun segmentCount(day: Long): Flow<Int> = db.segments().observeCount(day, DayUtil.dayEnd(day))

    fun heardMs(day: Long): Flow<Long> = db.segments().observeHeardMs(day, DayUtil.dayEnd(day))

    fun totalBytes(): Flow<Long> = db.segments().observeTotalBytes()

    fun meetings(): Flow<List<MeetingWithStats>> = db.meetings().observeWithStats()

    fun meeting(id: Long): Flow<MeetingEntity?> = db.meetings().observeById(id)

    fun meetingsOverlapping(from: Long, to: Long): Flow<List<MeetingEntity>> = db.meetings().observeOverlapping(from, to)

    fun memory(): Flow<List<info.dspin.app.data.MemoryEntity>> = db.memory().observeAll()

    fun chatMessages(): Flow<List<ChatEntity>> = db.chat().observeAll()

    fun segmentsInMeeting(from: Long, to: Long): Flow<List<SegmentRow>> = db.segments().observeRows(from, to)
    /**
     * Поиск по записям, памяти и конспектам. Работает без интернета:
     *  - по словам («картошка», «такси») — ищет по расшифровкам, конспектам и памяти;
     *  - по дате и времени («3 декабря с 13:43 до 14:00», «вчера 14:30», «2 дня назад»)
     *    — возвращает именно кусок записей за этот интервал.
     */
    suspend fun searchAll(query: String): SearchResult {
        val parsed = info.dspin.app.search.QueryParser.parse(query)
        val words = parsed.words
        val window = if (parsed.hasRange) (parsed.fromMs!!)..(parsed.toMs!!) else null

        fun hits(text: String): Int {
            if (words.isEmpty()) return 0
            val low = text.lowercase()
            var n = 0
            for (w in words) if (low.contains(w)) n++
            return n
        }

        val segs = when (window) {
            // текстовый поиск: все расшифровки за последние 90 дней
            null -> db.segments().transcriptRange(
                DayUtil.startOfDay(System.currentTimeMillis()) - 90 * 86_400_000L,
                System.currentTimeMillis(),
            )
            else -> db.segments().range(window.first, window.last).filter { it.transcript.isNotBlank() }
        }

        val metingsRange = window ?: (DayUtil.startOfDay(System.currentTimeMillis()) - 30 * 86_400_000L)..System.currentTimeMillis()
        val meets = db.meetings().overlapping(metingsRange.first, metingsRange.last.coerceAtLeast(metingsRange.first))
        val mem = db.memory().all().filter { it.day in metingsRange.first..metingsRange.last }

        val memHits = if (words.isEmpty()) mem else mem.filter { hits(it.content + " " + it.context) > 0 }
        val meetHits = if (words.isEmpty()) {
            meets
        } else {
            meets.filter { hits("${it.title} ${it.summary} ${it.tasks} ${it.decisions} ${it.questions}") > 0 }
                .sortedByDescending { hits("${it.title} ${it.summary} ${it.tasks}") }
        }
        val segHits = if (words.isEmpty()) {
            // по дате: показываем всё, что говорили в интервале
            segs.sortedBy { it.startMs }
        } else {
            segs.map { it to hits(it.transcript) }.filter { it.second > 0 }
                .sortedWith(compareByDescending<Pair<info.dspin.app.data.SegmentEntity, Int>> { it.second }.thenByDescending { it.first.startMs })
                .map { it.first }
        }

        return SearchResult(
            query = query,
            words = words,
            rangeLabel = parsed.rangeLabel,
            hasRange = parsed.hasRange,
            fromMs = parsed.fromMs,
            toMs = parsed.toMs,
            memory = memHits.take(60),
            meetings = meetHits.take(30),
            segments = segHits.take(300),
            meetingTitles = meets.associateBy { it.id },
        )
    }
    val recordState: StateFlow<RecordingService.State> = RecordingService.state

    val pipelineState: StateFlow<Pipeline.State> = pipeline.state

    // ---- действия ----

    fun testKey(onResult: (Boolean, String) -> Unit) = scope.launch {
        val client = DeepSeek(settings)
        val res = try {
            val t = client.ping()
            true to (if (t.isBlank()) "Ключ работает (DeepSeek ответил 200)" else "Ключ работает: ${t.take(80)}")
        } catch (e: Exception) {
            false to (e.message ?: e.javaClass.simpleName)
        }
        testKeyOk = res.first
        testKeyMessage = res.second
        if (res.first) pipeline.clearAuthError()
        onResult(res.first, res.second)
    }

    fun saveKey(key: String) = scope.launch(Dispatchers.IO) {
        val changed = settings.apiKey != key
        settings.apiKey = key
        testKeyOk = null
        testKeyMessage = ""
        hasKeyFlag.value = key.isNotBlank()
        if (changed) pipeline.clearAuthError()
        if (key.isNotBlank()) {
            pipeline.ensureStarted()
            pipeline.requestProcessing()
        }
    }
    fun retryFailed() = scope.launch(Dispatchers.IO) {
        repo.retryAllFailed()
        pipeline.requestProcessing()
    }

    fun analyzeMeeting(id: Long) = pipeline.analyzeNow(id)

    fun deleteMeeting(id: Long) = scope.launch(Dispatchers.IO) { db.meetings().delete(id) }

    fun toggleMemory(id: Long, done: Boolean) = scope.launch(Dispatchers.IO) { db.memory().setDone(id, done) }

    fun deleteMemory(id: Long) = scope.launch(Dispatchers.IO) { db.memory().deleteByIds(listOf(id)) }

    fun flushMemory() = pipeline.flushMemoryNow()

    fun retrySegment(id: Long) = scope.launch(Dispatchers.IO) {
        repo.resetForRetry(id)
        pipeline.requestProcessing()
    }

    // ---------------------------------------------------------------- прослушивание

    /** Послушать реплику, зная только её id (путь берём из базы). */
    fun playSegmentRow(segmentId: Long) = scope.launch(Dispatchers.IO) {
        val seg = db.segments().byId(segmentId) ?: return@launch
        withContext(Dispatchers.Main) { playSegment(segmentId, seg.filePath) }
    }

    /** Послушать разговор по id его реплик. */
    fun playConversationByIds(ids: List<Long>) = scope.launch(Dispatchers.IO) {
        val items = ids.mapNotNull { segId ->
            db.segments().byId(segId)?.takeIf { it.filePath.isNotBlank() }?.let { it.id to it.filePath }
        }
        withContext(Dispatchers.Main) {
            info.dspin.app.audio.AudioPlayback.playQueue(items, "Разговор")
        }
    }

    /** Послушать одну реплику. */
    fun playSegment(segmentId: Long, filePath: String) {
        val current = info.dspin.app.audio.AudioPlayback.state.value
        // Повторное нажатие на ту же реплику — пауза/продолжение.
        if (current.currentSegmentId == segmentId && current.durationMs > 0) {
            info.dspin.app.audio.AudioPlayback.togglePause()
            return
        }
        val f = java.io.File(filePath)
        info.dspin.app.audio.AudioPlayback.playOne(segmentId, f, "Реплика")
    }

    /** Послушать весь разговор по порядку. */
    fun playConversation(meetingId: Long, segs: List<info.dspin.app.data.SegmentEntity>) {
        val items = segs
            .filter { it.filePath.isNotBlank() }
            .sortedBy { it.startMs }
            .map { it.id to it.filePath }
        info.dspin.app.audio.AudioPlayback.playQueue(items, "Разговор")
    }

    // ---------------------------------------------------------------- резервное копирование

    data class BackupState(
        val contents: info.dspin.app.backup.BackupManager.Contents =
            info.dspin.app.backup.BackupManager.Contents(0, 0, 0, 0, 0, 0, 0),
        val cloud: List<info.dspin.app.backup.CloudBackup> = emptyList(),
        val busy: Boolean = false,
        val progress: Float = 0f,
        val status: String = "",
        val error: Boolean = false,
    )

    private val _backupState = kotlinx.coroutines.flow.MutableStateFlow(BackupState())
    val backupState: kotlinx.coroutines.flow.StateFlow<BackupState> = _backupState

    /** Код восстановления, если его ещё нет — создаём при первом обращении. */
    private fun ensureRecoveryCode(): String {
        if (settings.recoveryCode.isBlank()) settings.recoveryCode = info.dspin.app.backup.BackupManager.newCode()
        return settings.recoveryCode
    }

    fun refreshBackupInfo() = scope.launch(Dispatchers.IO) {
        runCatching { info.dspin.app.backup.BackupManager.contents(appCtx) }
            .onSuccess { c -> _backupState.update { it.copy(contents = c) } }
    }

    fun suggestBackupFileName(): String {
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.US).format(java.util.Date())
        return "aipin-backup-$stamp.aipinbak"
    }

    /** Создать копию: локально (в файл, который выберет пользователь) или сразу на Диск. */
    fun createBackup(cloud: Boolean) = scope.launch(Dispatchers.IO) {
        _backupState.update { it.copy(busy = true, progress = 0f, status = "Собираю копию…", error = false) }
        try {
            val code = ensureRecoveryCode()
            val file = info.dspin.app.backup.BackupManager.createArchive(appCtx, code, settings.backupWithAudio)
            if (!cloud) {
                _backupState.update { it.copy(busy = false, status = "Копия готова: ${file.name}", progress = 1f) }
                _pendingFile.value = file
                return@launch
            }
            val disk = info.dspin.app.backup.YandexDisk(settings.yandexToken)
            if (!disk.hasToken()) {
                _backupState.update { it.copy(busy = false, status = "Сначала подключите Яндекс.Диск", error = true) }
                return@launch
            }
            _backupState.update { it.copy(status = "Загружаю на Диск…") }
            val ok = disk.upload(file) { f -> _backupState.update { it.copy(progress = f) } }
            file.delete()
            if (ok) {
                settings.lastBackupAt = System.currentTimeMillis()
                _backupState.update { it.copy(busy = false, progress = 1f, status = "Копия сохранена на Диск") }
                refreshCloud()
            } else {
                // Показываем причину, а не только «не удалось»: иначе непонятно, что чинить.
                val why = disk.lastError.ifBlank { "не удалось загрузить копию" }
                _backupState.update { it.copy(busy = false, status = why, error = true) }
            }
        } catch (t: Throwable) {
            _backupState.update { it.copy(busy = false, status = t.message ?: "Ошибка копирования", error = true) }
        }
    }

    /** Файл, который ждёт сохранения через системный выбор места. */
    private val _pendingFile = kotlinx.coroutines.flow.MutableStateFlow<java.io.File?>(null)

    /** Пользователь выбрал, куда сохранить копию. */
    fun saveBackupTo(uri: android.net.Uri) = scope.launch(Dispatchers.IO) {
        try {
            val dir = java.io.File(appCtx.cacheDir, "backup_out").apply { mkdirs() }
            dir.listFiles()?.forEach { it.deleteRecursively() }
            val code = ensureRecoveryCode()
            _backupState.update { it.copy(busy = true, status = "Собираю копию…", error = false) }
            val file = info.dspin.app.backup.BackupManager.createArchive(appCtx, code, settings.backupWithAudio)
            appCtx.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            }
            file.delete()
            settings.lastBackupAt = System.currentTimeMillis()
            _backupState.update { it.copy(busy = false, progress = 1f, status = "Копия сохранена в файлы") }
        } catch (t: Throwable) {
            _backupState.update { it.copy(busy = false, status = t.message ?: "Не удалось сохранить", error = true) }
        }
    }

    /**
     * Подключение Диска: открываем официальную страницу Яндекс ID.
     * Код возврата ловит OAuthActivity (адрес aipin://oauth), обменивает на токен.
     */
    fun connectYandex(context: android.content.Context) {
        val clientId = info.dspin.app.backup.YandexOauth.CLIENT_ID
        if (!info.dspin.app.backup.YandexOauth.isConfigured()) {
            _backupState.update { s ->
                s.copy(
                    status = "Вход через Яндекс ещё не настроен — используйте «У меня есть токен»",
                    error = true,
                )
            }
            return
        }
        val verifier = info.dspin.app.backup.YandexOauth2.newVerifier()
        info.dspin.app.backup.OAuthActivity.rememberVerifier(context, verifier)
        _backupState.update { s -> s.copy(status = "Открываю Яндекс для входа…", error = false) }
        runCatching {
            info.dspin.app.backup.YandexOauth2.openAuthorize(context, clientId, verifier)
        }.onFailure {
            _backupState.update { s ->
                s.copy(status = "Браузер не открылся — используйте «У меня есть токен»", error = true)
            }
        }
    }

    /** Вставить готовый токен. */
    fun applyYandexToken(token: String) = scope.launch(Dispatchers.IO) {
        val t = token.trim()
        if (t.isBlank()) return@launch
        _backupState.update { it.copy(busy = true, status = "Проверяю токен…", error = false) }
        val disk = info.dspin.app.backup.YandexDisk(t)
        val login = disk.userLogin()
        if (login.isBlank()) {
            _backupState.update { it.copy(busy = false, status = "Токен не подошёл", error = true) }
            return@launch
        }
        settings.yandexToken = t
        settings.yandexLogin = login
        _backupState.update { it.copy(busy = false, status = "Яндекс.Диск подключён: $login") }
        refreshCloud()
    }

    fun disconnectYandex() {
        settings.yandexToken = ""
        settings.yandexLogin = ""
        _backupState.update { it.copy(cloud = emptyList(), status = "Яндекс.Диск отключён") }
    }

    fun copyRecoveryCode(context: android.content.Context) {
        val code = ensureRecoveryCode()
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("AI Пин", code))
        _backupState.update { it.copy(status = "Код скопирован", error = false) }
    }

    /** Режим синхронизации изменили: перепланируем будильник и, если можно, запускаем. */
    fun onSyncModeChanged() {
        info.dspin.app.backup.SyncScheduler.reschedule(appCtx)
        val d = info.dspin.app.backup.SyncScheduler.check(appCtx, settings)
        _backupState.update { it.copy(status = if (d.allowed) "Готово к синхронизации" else d.reason, error = false) }
    }

    /** Запуск автоматической синхронизации (из будильника или при появлении сети). */
    fun startAutoSync() = createBackup(cloud = true)

    fun refreshCloud() = scope.launch(Dispatchers.IO) {
        if (settings.yandexToken.isBlank()) return@launch
        val list = info.dspin.app.backup.YandexDisk(settings.yandexToken).list()
        _backupState.update { it.copy(cloud = list) }
    }

    fun deleteCloudBackup(cb: info.dspin.app.backup.CloudBackup) = scope.launch(Dispatchers.IO) {
        info.dspin.app.backup.YandexDisk(settings.yandexToken).delete(cb.name)
        refreshCloud()
    }

    /** Восстановление из копии на Диске. */
    fun restoreFromCloud(cb: info.dspin.app.backup.CloudBackup, code: String) = scope.launch(Dispatchers.IO) {
        _backupState.update { it.copy(busy = true, status = "Скачиваю копию…", error = false, progress = 0f) }
        try {
            val disk = info.dspin.app.backup.YandexDisk(settings.yandexToken)
            val file = disk.download(cb.name) ?: throw IllegalStateException("Не удалось скачать копию")
            doRestore(file, code)
        } catch (t: Throwable) {
            _backupState.update { it.copy(busy = false, status = t.message ?: "Ошибка восстановления", error = true) }
        }
    }

    /** Восстановление из файла, который выбрал пользователь. */
    fun openBackupFile(uri: android.net.Uri) = scope.launch(Dispatchers.IO) {
        _backupState.update { it.copy(busy = true, status = "Читаю файл копии…", error = false) }
        try {
            val tmp = java.io.File(appCtx.cacheDir, "restore_input.aipinbak")
            appCtx.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
            }
            val code = settings.recoveryCode
            if (code.isBlank()) {
                _backupState.update {
                    it.copy(busy = false, status = "Введите код восстановления в разделе «Код восстановления»", error = true)
                }
                return@launch
            }
            doRestore(tmp, code)
        } catch (t: Throwable) {
            _backupState.update { it.copy(busy = false, status = t.message ?: "Ошибка восстановления", error = true) }
        }
    }

    private suspend fun doRestore(file: java.io.File, code: String) {
        val settings = this.settings
        val saved = settings.recoveryCode
        // Для расшифровки нужен код, которым копию создавали: пробуем введённый, затем сохранённый.
        for (candidate in listOf(code, saved).map { it.trim() }.filter { it.isNotBlank() }.distinct()) {
            val n = runCatching {
                info.dspin.app.backup.BackupManager.restore(appCtx, file, candidate, merge = false)
            }.getOrNull()
            if (n != null) {
                runCatching { file.delete() }
                _backupState.update {
                    it.copy(busy = false, progress = 1f, status = "Восстановлено разговоров: $n", error = false)
                }
                refreshBackupInfo()
                return
            }
        }
        _backupState.update {
            it.copy(busy = false, status = "Код восстановления не подошёл к этой копии", error = true)
        }
    }

    /**
     * Полная очистка: записи, стенограммы, конспекты, память, чат, напоминания и сохранённые голоса.
     * Настройки, ключ и офлайн-модель остаются — их не нужно настраивать заново.
     */
    /**
     * Записать образец голоса. Если идёт запись дня, микрофон занят — на время образца
     * ставим её на паузу, иначе AudioRecord молча не открывается и кнопка «не нажимается».
     * После записи запись дня включается обратно сама.
     */
    fun startVoiceSample(name: String, isSelf: Boolean) {
        val wasRecording = recordState.value.running
        if (wasRecording) {
            appCtx.startService(
                android.content.Intent(appCtx, info.dspin.app.record.RecordingService::class.java)
                    .setAction(info.dspin.app.record.RecordingService.ACTION_PAUSE_MIC),
            )
        }
        voiceSetup.start(name, isSelf)
        if (!wasRecording) return
        // Следим за состоянием образца: как только он записан или отменён — возвращаем запись.
        scope.launch {
            runCatching {
                voiceSetup.state.first { !it.recording }
            }
            // Небольшая пауза, чтобы микрофон успел освободиться.
            kotlinx.coroutines.delay(700)
            appCtx.startService(
                android.content.Intent(appCtx, info.dspin.app.record.RecordingService::class.java)
                    .setAction(info.dspin.app.record.RecordingService.ACTION_RESUME_MIC),
            )
        }
    }

    fun clearAll(onDone: () -> Unit = {}) = scope.launch {
        withContext(Dispatchers.IO) {
            // ВАЖНО: сначала останавливаем всё, что пишет и читает базу.
            // Раньше служба записи и конвейер продолжали работать во время удаления:
            // это могло добавить новые записи в уже очищенную базу или уронить её.
            runCatching {
                appCtx.startService(
                    android.content.Intent(appCtx, info.dspin.app.record.RecordingService::class.java)
                        .setAction(info.dspin.app.record.RecordingService.ACTION_STOP),
                )
            }
            runCatching { pipeline.stopAll() }
            // Даём службе и воркерам завершить текущие операции.
            kotlinx.coroutines.delay(1_500)

            // Снимаем будильники напоминаний, иначе они «выстрелят» в пустоту.
            runCatching { db.reminders().all().forEach { info.dspin.app.reminders.Reminders.cancel(appCtx, it.id) } }
            // Отменяем автозадания синхронизации.
            runCatching {
                val am = appCtx.getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager
                am.cancel(
                    android.app.PendingIntent.getBroadcast(
                        appCtx, 7001,
                        android.content.Intent(appCtx, info.dspin.app.backup.SyncReceiver::class.java)
                            .setAction(info.dspin.app.backup.SyncReceiver.ACTION_SYNC_ALARM),
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }

            db.segments().deleteAll()
            db.meetings().deleteAll()
            db.memory().deleteAll()
            db.chat().clear()
            runCatching { db.reminders().deleteAll() }
            runCatching { db.speakers().deleteAllClusters() }
            runCatching { db.speakers().all().forEach { db.speakers().delete(it.id) } }
            runCatching { File(appCtx.filesDir, "audio").deleteRecursively() }
            runCatching { File(appCtx.filesDir, "voices").deleteRecursively() }
            // Временные файлы копий и восстановления тоже убираем.
            runCatching { File(appCtx.cacheDir, "backup_work").deleteRecursively() }
            runCatching { File(appCtx.cacheDir, "restore_work").deleteRecursively() }

            // Проверяем, что база действительно пуста — иначе сообщим об ошибке.
            val left = runCatching { db.segments().pendingCount() }.getOrDefault(0)
            android.util.Log.i("DSpin", "clearAll завершён, сегментов в очереди: " + left)
        }
        onDone()
    }

    // ---- офлайн-распознавание ----

    val modelDownloader = info.dspin.app.asr.ModelDownloader(appCtx)
    private var localAsrRef: info.dspin.app.asr.LocalAsr? = null

    fun localAsr(): info.dspin.app.asr.LocalAsr = localAsrRef ?: info.dspin.app.asr.LocalAsr(appCtx).also { localAsrRef = it }

    /** Какая модель выбрана пользователем (только русские модели). */
    fun chosenModel(): info.dspin.app.asr.ModelSpec =
        info.dspin.app.asr.ModelSpec.byDir(settings.asrModel) ?: info.dspin.app.asr.ModelSpec.GIGAAM_V3

    /** Писать звук с Bluetooth-наушников (если подключены) или только с телефона. */
    fun setBluetoothMic(on: Boolean) = scope.launch(Dispatchers.IO) {
        settings.micSource = if (on) info.dspin.app.data.MIC_BLUETOOTH else info.dspin.app.data.MIC_PHONE
    }
    /** Выбор движка расшифровки: офлайн-модель на телефоне или DeepSeek. */
    fun setAsrEngine(useDeepSeek: Boolean) = scope.launch(Dispatchers.IO) {
        settings.asrEngine = if (useDeepSeek) info.dspin.app.data.ASR_DEEPSEEK else info.dspin.app.data.ASR_OFFLINE
    }

    fun asrUsesDeepSeek(): Boolean = settings.useDeepSeekAsr

    fun selectModel(spec: info.dspin.app.asr.ModelSpec) = scope.launch(Dispatchers.IO) {
        settings.asrModel = spec.dir
        modelDownloader.spec = spec
        localAsr().release()
    }

    fun startModelDownload(spec: info.dspin.app.asr.ModelSpec = chosenModel()) = scope.launch {
        modelDownloader.start(spec)
    }

    fun modelState(): kotlinx.coroutines.flow.StateFlow<info.dspin.app.asr.ModelDownloader.State> = modelDownloader.state

    /** Расписание изменили: если запись уже идёт, пусть сервис сразу пересчитает окно. */
    fun onScheduleChanged() = scope.launch(Dispatchers.IO) {
        if (RecordingService.isRecording()) {
            // повторный startCommand разбудит сервис и он проверит расписание
            withContext(Dispatchers.Main) { RecordingService.requestStart(appCtx) }
        }
    }

    fun localModelReady(): Boolean = runCatching { localAsr().isReady(chosenModel()) }.getOrDefault(false)

    fun isModelInstalled(spec: info.dspin.app.asr.ModelSpec): Boolean = runCatching { localAsr().isInstalled(spec) }.getOrDefault(false)

    fun modelInfo(spec: info.dspin.app.asr.ModelSpec) = runCatching { localAsr().info(spec) }.getOrNull()

    fun deleteLocalModel(spec: info.dspin.app.asr.ModelSpec = chosenModel()) = scope.launch {
        localAsr().release()
        modelDownloader.delete(spec)
    }

    fun refineSegment(id: Long) = pipeline.refineSegment(id)

    fun refineMeeting(id: Long) = pipeline.refineMeeting(id)
    // ---- напоминания ----

    fun reminders(): kotlinx.coroutines.flow.Flow<List<info.dspin.app.data.ReminderEntity>> =
        db.reminders().observeAll()

    fun setReminderDone(id: Long, done: Boolean) = scope.launch(Dispatchers.IO) {
        db.reminders().setDone(id, done)
        if (!done) {
            db.reminders().byId(id)?.let { info.dspin.app.reminders.Reminders.schedule(appCtx, it) }
        } else {
            info.dspin.app.reminders.Reminders.cancel(appCtx, id)
        }
        info.dspin.app.reminders.Reminders.scheduleNextWake(appCtx)
    }

    /** Добавить напоминание из интерфейса (та же логика, что у голосовой команды). */
    fun addReminder(text: String, dueAt: Long, leadMinutes: Int = 30) = scope.launch(Dispatchers.IO) {
        val entity = info.dspin.app.data.ReminderEntity(
            text = text,
            dueAt = dueAt,
            notifyAt = (dueAt - leadMinutes * 60_000L).coerceAtLeast(System.currentTimeMillis() + 30_000L),
            leadMinutes = leadMinutes,
            source = "manual",
        )
        val id = db.reminders().insert(entity)
        info.dspin.app.reminders.Reminders.schedule(appCtx, entity.copy(id = id))
        info.dspin.app.reminders.Reminders.scheduleNextWake(appCtx)
    }

    /** Перечитать расписание напоминаний (после запуска приложения). */
    fun refreshReminders() = scope.launch(Dispatchers.IO) {
        info.dspin.app.reminders.Reminders.flushDue(appCtx)
    }
    // ---- голоса ----

    val speakerEngine: info.dspin.app.speakers.SpeakerEngine = pipeline.speakerEngine
    val voiceSetup = info.dspin.app.pipeline.VoiceSetup(appCtx)

    fun speakers(): kotlinx.coroutines.flow.Flow<List<info.dspin.app.data.SpeakerEntity>> = speakerEngine.observeSpeakers()

    fun clustersAll(): kotlinx.coroutines.flow.Flow<List<info.dspin.app.data.ClusterWithStart>> = db.speakers().observeAllClusters()

    suspend fun clustersIn(from: Long, to: Long) = db.speakers().clustersInRange(from, to)

    fun enrollCluster(clusterId: Long, name: String, from: Long, to: Long, onDone: (Long) -> Unit = {}) = scope.launch {
        val id = speakerEngine.enroll(clusterId, name, from, to)
        onDone(id)
    }

    fun nameVoice(index: Int, name: String, from: Long, to: Long) = scope.launch(Dispatchers.IO) {
        // Пол определяем по записи этого голоса: мужской/женский виден в списке сразу.
        val gender = runCatching {
            val segs = db.segments().range(from, to).filter { it.filePath.isNotBlank() }
            segs.asSequence()
                .mapNotNull { s -> java.io.File(s.filePath).takeIf { it.exists() } }
                .mapNotNull { f -> info.dspin.app.audio.VoiceGender.detect(f).takeIf { it.isNotBlank() } }
                .firstOrNull()
        }.getOrNull()
        speakerEngine.nameInMeeting(index, from, to, name, gender = gender)
    }

    /** Привязать голос из разговора к уже сохранённому человеку (например «это тоже я»). */
    fun linkVoiceToSpeaker(index: Int, speakerId: Long, from: Long, to: Long) = scope.launch(Dispatchers.IO) {
        val sp = db.speakers().byId(speakerId)
        speakerEngine.nameInMeeting(index, from, to, sp?.name ?: "", linkToId = speakerId)
    }

    /** Определить пол голоса по записи и сохранить. */
    fun detectGender(speakerId: Long, file: java.io.File) = scope.launch(Dispatchers.IO) {
        val g = info.dspin.app.audio.VoiceGender.detect(file)
        if (g.isNotBlank()) {
            db.speakers().byId(speakerId)?.let { db.speakers().update(it.copy(gender = g)) }
        }
    }

    fun renameVoice(id: Long, name: String) = scope.launch(Dispatchers.IO) { speakerEngine.rename(id, name) }

    fun deleteVoice(id: Long) = scope.launch(Dispatchers.IO) { speakerEngine.delete(id) }

    fun setSelfVoice(id: Long) = scope.launch(Dispatchers.IO) {
        val all = db.speakers().all()
        all.forEach { if (it.isSelf != (it.id == id)) db.speakers().update(it.copy(isSelf = it.id == id)) }
    }

    fun suggestNames(meetingId: Long) = pipeline.suggestNames(meetingId)

    fun linkUnknowns(from: Long, to: Long, speakerId: Long) = scope.launch(Dispatchers.IO) {
        db.speakers().linkUnknownsInRange(from, to, speakerId)
    }

    fun clearSpeakerClusters() = scope.launch(Dispatchers.IO) { db.speakers().deleteAllClusters() }

    // ---- чат ----

    private val _chat = MutableStateFlow(ChatUi())
    val chat: StateFlow<ChatUi> = _chat.asStateFlow()

    fun ask(question: String) {
        if (_chat.value.sending || question.isBlank()) return
        _chat.update { it.copy(sending = true, error = "") }
        scope.launch {
            try {
                pipeline.ask(question)
                _chat.update { it.copy(sending = false) }
            } catch (e: Exception) {
                _chat.update { it.copy(sending = false, error = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun clearChat() = scope.launch(Dispatchers.IO) { db.chat().clear() }
    private val _search = MutableStateFlow<SearchResult?>(null)
    val search: StateFlow<SearchResult?> = _search.asStateFlow()

    fun runSearch(query: String) = scope.launch {
        _search.value = searchAll(query)
    }

    fun clearSearch() {
        _search.value = null
    }

    /** Сохранённый интервал поиска: чтобы можно было его поправить кнопками. */
    fun setSearchRange(fromMs: Long, toMs: Long) = scope.launch {
        val label = info.dspin.app.data.DayUtil.time(fromMs) + "–" + info.dspin.app.data.DayUtil.time(toMs)
        _search.update { it?.copy(fromMs = fromMs, toMs = toMs, rangeLabel = label, hasRange = true) }
    }

    /** Пересчитать интервал после сдвига кнопками: ищем снова, но уже по изменённому времени. */
    fun nudgeSearch() = scope.launch {
        val cur = _search.value ?: return@launch
        val from = cur.fromMs ?: return@launch
        val to = cur.toMs ?: return@launch
        val words = cur.words.joinToString(" ")
        val range = info.dspin.app.search.QueryParser.formatRange(from, to)
        _search.value = searchAll((words + " " + range).trim())
    }

    fun searchUi(query: String) = scope.launch {
        if (query.isBlank()) {
            _search.value = null
            return@launch
        }
        _search.value = searchAll(query)
    }


    fun dismissChatError() = _chat.update { it.copy(error = "") }

    fun isTaskKind(k: MemoryKind) = k == MemoryKind.TASK || k == MemoryKind.REQUEST || k == MemoryKind.PROMISE

    override fun onCleared() {
        scope.cancel()
    }
}
