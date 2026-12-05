package info.dspin.app.pipeline


import android.content.Context
import info.dspin.app.data.AppDb
import info.dspin.app.data.ChatEntity
import info.dspin.app.data.DayUtil
import info.dspin.app.data.MeetingEntity
import info.dspin.app.data.MemoryEntity
import info.dspin.app.data.MemoryKind
import info.dspin.app.data.Repo
import info.dspin.app.data.SegmentEntity
import info.dspin.app.data.SegmentStatus
import info.dspin.app.data.Settings
import info.dspin.app.record.Wav
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * Конвейер обработки:
 *   1) ASR — каждый сегмент отправляется в DeepSeek, текст сохраняется в базу;
 *   2) встречи — связанные реплики собираются в одну встречу и периодически переразбираются моделью;
 *   3) память — из новых реплик вынимаются просьбы, обещания, задачи и факты;
 *   4) закрытие дня (02:00) — ждём, пока всё расшифруется, и доделываем конспекты;
 *   5) очистка старых аудиофайлов по сроку хранения.
 */
class Pipeline private constructor(context: Context) {

    data class State(
        val running: Boolean = false,
        val pending: Int = 0,
        val transcribing: Int = 0,
        val errors: Int = 0,
        val totalToday: Int = 0,
        val analyzing: String = "",
        val lastError: String = "",
        /** Причина ожидания очереди (нет сети, режим «только Wi-Fi») — не ошибка. */
        val waiting: String = "",
        /** Проблема с ключом/оплатой DeepSeek (401/402). Показывается отдельно от очереди. */
        val authError: String = "",
        val pendingTitles: String = "",
        val noKey: Boolean = false,
    )

    private val app = context.applicationContext
    private val db = AppDb.get(app)
    val speakerEngine = info.dspin.app.speakers.SpeakerEngine(app)
    private val repo = Repo(db)
    private val settings = Settings(app)
    private val client = DeepSeek(settings)
    /** Офлайн-распознавание на телефоне; модель выбирается в настройках (Settings.asrModel). */
    private val localEngine: info.dspin.app.asr.LocalAsr by lazy { info.dspin.app.asr.LocalAsr(app) }

    /** Выбранная модель (только русские варианты из каталога). */
    private fun chosenSpec(): info.dspin.app.asr.ModelSpec =
        info.dspin.app.asr.ModelSpec.byDir(settings.asrModel) ?: info.dspin.app.asr.ModelSpec.GIGAAM_V3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val asrLock = Mutex()
    private val meetingLock = Mutex()
    private var started = false

    // буфер для извлечения памяти
    private val memBuf = ArrayList<String>()
    private val memStart = ArrayList<Long>()
    private var memSince = 0L

    private val errorTimes = mutableMapOf<String, Long>()

    // ---------------------------------------------------------------- запуск

    fun ensureStarted() {
        if (started) return
        started = true
        _state.update { it.copy(running = true) }
        scope.launch { watchQueues() }
        scope.launch { worker() }
        scope.launch { ticker() }
        // Доделываем разбор прошлых разговоров при запуске: иначе «разбираю» остаётся навсегда,
        // если новых фрагментов речи после этого не было.
        scope.launch {
            runCatching {
                delay(3_000)
                // Сначала дописываем в память то, что осталось с прошлого раза.
                if (memBuf.isNotEmpty()) flushMemory()
                analyzeDueMeetings()
            }
        }
    }

    fun stopAll() {
        started = false
        // Накопленную очередь НЕ стираем: она ещё не разобрана в память.
        // При следующем запуске (ensureStarted) она будет обработана.
        trimMemoryBuffer()
        _state.update { it.copy(running = false) }
    }

    fun requestProcessing() {
        scope.launch {
            runCatching { wake.send(Unit) }
        }
    }

    /** Ключ проверен или заменён — снимаем прежнюю ошибку и повторяем очередь. */
    fun clearAuthError() {
        _state.update { it.copy(authError = "", lastError = "", noKey = false) }
        requestProcessing()
    }

    private fun reportError(source: String, message: String, throttleMs: Long = 5 * 60_000L) {
        val now = System.currentTimeMillis()
        if (now - (errorTimes[source] ?: 0) < throttleMs) return
        errorTimes[source] = now
        _state.update { it.copy(lastError = message) }
    }

    private fun retrySegment(id: Long) = scope.launch {
        repo.resetForRetry(id)
        _state.update { it.copy(lastError = "") }
        requestProcessing()
    }

    // ---------------------------------------------------------------- наблюдение

    private fun watchQueues() {
        scope.launch {
            db.segments().observePending().collect { n ->
                _state.update { it.copy(pending = n, noKey = settings.apiKey.isBlank()) }
                if (n > 0) requestProcessing()
            }
        }
        scope.launch {
            db.segments().observeTranscribing().collect { n -> _state.update { it.copy(transcribing = n) } }
        }
        scope.launch {
            db.segments().observeErrors().collect { n -> _state.update { it.copy(errors = n) } }
        }
        scope.launch {
            db.segments().observeAll().collect { list ->
                val today = DayUtil.startOfDay(System.currentTimeMillis())
                val live = list.filter { it.startMs >= today && it.status != SegmentStatus.SKIPPED.db }
                _state.update { it.copy(totalToday = live.size + _state.value.transcribing) }
            }
        }
    }

    private suspend fun ticker() {
        var tick = 0
        while (started) {
            try {
                checkDayFold()
                if (tick % 5 == 0) cleanupAudio()
                val day = DayUtil.startOfDay(System.currentTimeMillis())
                val total = db.segments().range(day, DayUtil.dayEnd(day)).count { it.status != SegmentStatus.SKIPPED.db }
                if (total != _state.value.totalToday) _state.update { it.copy(totalToday = total) }
                if (_state.value.pending > 0 || _state.value.transcribing > 0) requestProcessing()
            } catch (_: Exception) {
            }
            tick++
            delay(60_000)
        }
    }

    // ---------------------------------------------------------------- цикл ASR

    private suspend fun worker() {
        while (started) {
            val item = runCatching { db.segments().nextToProcess(System.currentTimeMillis()) }.getOrNull()
            if (item == null) {
                withTimeoutOrNull(60_000) { wake.receive() }
                continue
            }
            val gate = gate()
            if (gate != null) {
                // Причина ожидания видна на главном плашкой, а не как ошибка расшифровки.
                _state.update { it.copy(noKey = settings.apiKey.isBlank(), waiting = gate) }
                delay(20_000)
                db.segments().update(item.copy(nextAttemptAt = System.currentTimeMillis() + 20_000))
                continue
            }
            try {
                process(item)
                // одна удачная расшифровка = ключ рабочий: снимаем прежнюю ошибку
                _state.update { it.copy(lastError = "", noKey = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.code == 401 || e.code == 402) {
                    _state.update { it.copy(authError = e.friendly) }
                    // Ключ верный, но деньги закончились — отдельное уведомление со ссылкой на пополнение.
                    if (e.code == 402) BalanceAlert.show(app, "Пополнение: ${BalanceAlert.URL}")
                    db.segments().update(item.copy(status = SegmentStatus.PENDING.db, nextAttemptAt = System.currentTimeMillis() + 120_000))
                    delay(20_000)
                } else {
                    handleFailure(item, e.friendly)
                }
            } catch (e: Exception) {
                handleFailure(item, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** null — можно отправлять, иначе причина ожидания. */
    private fun gate(): String? {
        // Пользователь сам выбрал, чем расшифровывать (тумблер в настройках).
        if (!settings.useDeepSeekAsr) {
            // Офлайн-модель: ключ DeepSeek не нужен вообще.
            return if (localEngine.isInstalled(chosenSpec())) {
                null
            } else {
                "Скачайте модель во вкладке «Распознавание» или переключите на DeepSeek"
            }
        }
        if (settings.apiKey.isBlank()) return "Добавьте ключ DeepSeek или скачайте офлайн-модель"
        if (settings.wifiOnly) {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val net = cm.activeNetwork ?: return "Нет сети"
            val caps = cm.getNetworkCapabilities(net) ?: return "Нет сети"
            val wifi = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
            if (!wifi) {
                return "Ждём Wi-Fi: включён режим «только по Wi-Fi»"
            }
        }
        return null
    }

    /** Уточнить текст реплики через DeepSeek (платно), заменив локальную расшифровку. */
    fun refineSegment(id: Long) = scope.launch {
        val e = db.segments().byId(id) ?: return@launch
        val file = File(e.filePath)
        if (!file.exists()) {
            reportError("refine", "Аудио этого фрагмента уже удалено", throttleMs = 0)
            return@launch
        }
        // берём ту же очередь, что и расшифровка, чтобы не отъедать канал
        val text = asrLock.withLock { client.asr(file).text }
        if (text.isBlank()) {
            reportError("refine", "DeepSeek не разобрал речь в этом фрагменте", throttleMs = 0)
            return@launch
        }
        repo.saveTranscript(e.id, cleanTranscript(text))
        db.segments().byId(e.id)?.let { db.segments().update(it.copy(local = false)) }
        _state.update { it.copy(lastError = "") }
    }

    /** Уточнить все реплики встречи (платно): каждую фразу переотправляем в DeepSeek. */
    fun refineMeeting(meetingId: Long) = scope.launch {
        val m = db.meetings().byId(meetingId) ?: return@launch
        val segs = db.segments().range(m.startsAt, m.endsAt).filter { it.local && it.filePath.isNotBlank() }
        for (s in segs) {
            refineSegment(s.id)
            kotlinx.coroutines.delay(1_000)
        }
    }

    private suspend fun handleFailure(item: SegmentEntity, message: String) {
        val attempts = item.attempts + 1
        val wait = when (attempts) {
            1 -> 15_000L
            2 -> 60_000L
            3 -> 5 * 60_000L
            else -> 30 * 60_000L
        }
        if (attempts >= 6) {
            db.segments().update(item.copy(status = SegmentStatus.ERROR.db, attempts = attempts, lastError = message.take(300)))
            reportError("asr", message)
        } else {
            db.segments().update(item.copy(attempts = attempts, nextAttemptAt = System.currentTimeMillis() + wait, lastError = message.take(300)))
        }
    }

    private suspend fun process(e: SegmentEntity) {
        db.segments().update(e.copy(status = SegmentStatus.TRANSCRIBING.db))
        val file = File(e.filePath)
        Wav.validate(file)?.let {
            repo.markError(e.id, it)
            return
        }
        // Отсев телевизора/радио/музыки — ДО расшифровки: на такие фрагменты не тратятся
        // ни токены DeepSeek, ни время офлайн-модели. Считается на телефоне, бесплатно.
        if (settings.filterBroadcast) {
            val stats = withContext(Dispatchers.Default) {
                info.dspin.app.audio.SoundFilter.analyze(file, settings.thresholdDb - 3f)
            }
            if (stats != null) {
                val kind = info.dspin.app.audio.SoundFilter.classify(stats)
                if (kind == info.dspin.app.audio.SoundKind.BROADCAST || kind == info.dspin.app.audio.SoundKind.NOISE) {
                    val why = info.dspin.app.audio.SoundFilter.describe(kind, stats)
                    _state.update { it.copy(analyzing = "") }
                    db.segments().update(e.copy(status = SegmentStatus.SKIPPED.db, lastError = "Пропущено: $why"))
                    file.delete()
                    _state.update { it.copy(lastError = "") }
                    return
                }
            }
        }
        // Расшифровка идёт тем способом, который выбран в настройках:
        // офлайн-модель (бесплатно, на телефоне) или DeepSeek (точнее, платно).
        var usedLocal = false
        val text = asrLock.withLock {
            try {
                val local = localEngine
                if (!settings.useDeepSeekAsr) {
                    // Пользователь выбрал локальное распознавание.
                    // Раньше при отсутствии модели аудио молча уходило в DeepSeek —
                    // это тратило деньги и нарушало приватность. Теперь только ожидание.
                    if (!local.isInstalled(chosenSpec())) {
                        throw IllegalStateException(
                            "Модель «${chosenSpec().title}» не скачана — выберите другую или скачайте в настройках",
                        )
                    }
                    usedLocal = true
                    local.transcribe(file, chosenSpec())
                } else {
                    client.asr(file).text
                }
            } finally {
                _state.update { it.copy(transcribing = (_state.value.transcribing - 1).coerceAtLeast(0)) }
            }
        }
        if (text.isBlank()) {
            repo.markSkipped(e.id, "Речь не распознана")
            return
        }
        val clean = cleanTranscript(text)
        repo.saveTranscript(e.id, clean)
        if (usedLocal) {
            db.segments().byId(e.id)?.let { db.segments().update(it.copy(local = true)) }
        }

        // Голоса собеседников: реплику разбиваем на 1-й, 2-й, 3-й голос (на телефоне, без сети).
        if (settings.diarize) {
            runCatching { speakerEngine.process(e) }
        }

        assignToMeeting(e)
        // Голосовая команда «Пин, напомни …» — ставим напоминание сразу, без участия DeepSeek.
        if (info.dspin.app.reminders.ReminderParser.looksLikeCommand(clean)) {
            runCatching { info.dspin.app.reminders.Reminders.handleUtterance(app, clean, e.startMs) }
        }
        bufferForMemory(e, clean)
    }

    // ---------------------------------------------------------------- встречи

    private suspend fun assignToMeeting(e: SegmentEntity) {
        val gap = settings.continueGapMs.toLong()
        val existing = db.meetings().overlapping(e.startMs, e.endMs).firstOrNull()
        if (existing != null) {
            db.meetings().update(
                existing.copy(
                    startsAt = minOf(existing.startsAt, e.displayStart),
                    endsAt = maxOf(existing.endsAt, e.displayEnd),
                    dirty = true,
                ),
            )
        } else if (!e.manual) {
            val prev = db.meetings().lastEndingBefore(e.startMs, e.startMs - gap)
            if (prev != null) {
                db.meetings().update(prev.copy(endsAt = maxOf(prev.endsAt, e.displayEnd), dirty = true))
            } else {
                createMeeting(e)
            }
        } else {
            createMeeting(e)
        }
        // закрываем завершённые встречи: разбор делаем в отдельной корутине, не задерживая ASR
        scope.launch {
            runCatching { analyzeDueMeetings() }
        }
        if (_state.value.totalToday >= 0) {
            scope.launch { runCatching { checkDayFold() } }
        }
    }

    private suspend fun createMeeting(e: SegmentEntity) {
        db.meetings().insert(
            MeetingEntity(
                day = DayUtil.startOfDay(e.startMs),
                startsAt = e.displayStart,
                endsAt = e.displayEnd,
                dirty = true,
            ),
        )
    }

    /** Встречи, которые уже не меняются (нет новых реплик), разбираем. */
    suspend fun analyzeDueMeetings(forceId: Long? = null) {
        if (settings.apiKey.isBlank()) return
        meetingLock.withLock {
            val ids = ArrayList<Long>()
            if (forceId != null) {
                ids.add(forceId)
            } else {
                val now = System.currentTimeMillis()
                val current = db.meetings().containing(now)
                db.meetings().dirtyBefore(now - 2 * 60_000L)
                    .filter { it.id != current?.id }
                    .take(3)
                    .forEach { ids.add(it.id) }
            }
            for (id in ids) {
                val m = db.meetings().byId(id) ?: continue
                try {
                    analyzeMeeting(m)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reportError("meeting", "Разбор разговора: ${e.message}")
                    // Не оставляем «разбираю» навсегда: помечаем как обработанный,
                    // иначе карточка крутится часами, а повтор не наступит.
                    runCatching {
                        db.meetings().update(
                            m.copy(dirty = false, analyzedAt = System.currentTimeMillis()),
                        )
                    }
                }
            }
            // встречи текущего дня без названия получают рабочее название сразу
            val day = DayUtil.startOfDay(System.currentTimeMillis())
            db.meetings().overlapping(day, DayUtil.dayEnd(day)).forEach {
                if (it.title.isBlank()) db.meetings().update(it.copy(title = "Разговор в ${DayUtil.time(it.startsAt)}"))
            }
        }
    }

    private suspend fun analyzeMeeting(m: MeetingEntity, updateLive: Boolean = false) {
        val segs = db.segments().range(m.startsAt, m.endsAt).filter { it.transcript.isNotBlank() }
        // Нечего разбирать (речь не распознана или ещё не готова) — снимаем флаг «разбираю»,
        // иначе карточка крутится вечно и разбор никогда не завершается.
        if (segs.isEmpty()) {
            db.meetings().update(m.copy(dirty = false, analyzedAt = System.currentTimeMillis()))
            return
        }
        _state.update { it.copy(analyzing = "Разбираю разговор") }
        try {
            val transcript = buildTranscript(segs)
            if (transcript.length < 30) {
                db.meetings().update(m.copy(dirty = false, analyzedAt = System.currentTimeMillis()))
                return
            }
            val parts = splitByBudget(transcript, 100_000)
            var cur = m
            var previous = ""
            for ((idx, part) in parts.withIndex()) {
                val out = withRetry {
                    client.chat(
                        system = Prompts.MEETING_SYSTEM + "\nСейчас: " + DayUtil.humanDateTime(m.startsAt) + ".",
                        user = Prompts.meetingUser(DayUtil.dayLabel(m.day), idx, parts.size, hasEarlier = idx > 0, transcript = part, previous = previous),
                        json = true,
                        maxTokens = 4096,
                        temperature = 0.2,
                    )
                }
                val o = parseJson(out)
                cur = cur.copy(
                    title = o.optString("title").trim().take(80).ifBlank { cur.title.ifBlank { "Разговор в ${DayUtil.time(m.startsAt)}" } },
                    summary = o.optString("summary").trim().ifBlank { cur.summary },
                    topics = o.optString("topics").trim().ifBlank { cur.topics },
                    decisions = bullets(o.optString("decisions")).ifBlank { cur.decisions },
                    tasks = bullets(o.optString("tasks")).ifBlank { cur.tasks },
                    questions = bullets(o.optString("questions")).ifBlank { cur.questions },
                    quotes = bullets(o.optString("quotes")).ifBlank { cur.quotes },
                    analyzedAt = System.currentTimeMillis(),
                    dirty = false,
                )
                previous = cur.summary
                db.meetings().update(cur)
            }
            if (updateLive) _state.update { it.copy(analyzing = "") }
        } finally {
            _state.update { it.copy(analyzing = "") }
        }
    }

    /** Расшифровка с подписями говорящих (если разбивка уже посчитана). */
    suspend fun buildTranscript(segs: List<SegmentEntity>): String {
        val from = segs.minOfOrNull { it.startMs } ?: return ""
        val to = segs.maxOfOrNull { it.startMs } ?: return ""
        val clusters = runCatching { db.speakers().clustersInRange(from, to) }.getOrDefault(emptyList())
        val speakers = runCatching { db.speakers().all() }.getOrDefault(emptyList())
        return Transcript.build(segs, clusters, speakers)
    }

    /** Разобрать разговор по запросу из интерфейса. */
    fun analyzeNow(meetingId: Long) {
        scope.launch {
            runCatching { analyzeDueMeetings(forceId = meetingId) }
        }
    }

    // ---------------------------------------------------------------- память

    /** Слова, после которых разбор памяти нужен сразу, не дожидаясь 20 фрагментов. */
    private val MEMORY_TRIGGER = Regex(
        "(запомни|запомните|сохрани|имей в виду|не забудь|напомни|напомни мне|запиши)",
        RegexOption.IGNORE_CASE,
    )

    private suspend fun bufferForMemory(e: SegmentEntity, text: String) {
        if (memBuf.isEmpty()) {
            memSince = e.startMs
        }
        memBuf.add(text)
        memStart.add(e.startMs)
        val span = e.endMs - memSince
        val chars = memBuf.sumOf { it.length }
        // «Запомни…», «напомни…», «сохрани…» — просьбы, которые нельзя откладывать:
        // разбираем сразу, иначе память и напоминание появятся через полчаса или не появятся вовсе.
        val urgent = MEMORY_TRIGGER.containsMatchIn(text)
        if (urgent || chars >= 5000 || memBuf.size >= 20 || span >= 20 * 60_000L) {
            flushMemory()
        }
    }

    fun flushMemoryNow() = scope.launch {
        runCatching { flushMemory() }
    }

    /**
     * Разобрать накопленные фразы в память.
     *
     * ВАЖНО: очередь очищается ТОЛЬКО после успешного сохранения.
     * Раньше memBuf очищался до запроса, и при ошибке сети (401, 402, таймаут)
     * накоплённые фразы исчезали навсегда — память по ним уже не извлекалась.
     */
    private suspend fun flushMemory() {
        if (memBuf.isEmpty()) return
        if (settings.apiKey.isBlank()) {
            // Ключа нет — очередь НЕ трогаем: разберём, когда ключ появится.
            // Ограничиваем размер, чтобы не росла бесконечно.
            trimMemoryBuffer()
            return
        }
        val texts = memBuf.toList()
        val starts = memStart.toList()
        try {
            val out = withRetry {
                client.chat(
                    system = Prompts.MEMORY_SYSTEM + "\nСейчас: " + DayUtil.humanDateTime(starts.first()) + ".",
                    user = Prompts.memoryUser(DayUtil.dayLabel(starts.first()), texts),
                    json = true,
                    maxTokens = 3000,
                    temperature = 0.0,
                )
            }
            saveMemory(out, starts)
            // Успех: убираем ровно те фразы, что обработали. Новые, добавленные
            // во время запроса, остаются в очереди.
            repeat(texts.size) {
                if (memBuf.isNotEmpty()) {
                    memBuf.removeAt(0)
                    if (memStart.isNotEmpty()) memStart.removeAt(0)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Ошибка: очередь остаётся, попробуем в следующий раз.
            reportError("memory", "Память: ${e.message}")
            trimMemoryBuffer()
        }
    }

    /** Не даём очереди расти бесконечно, если разбор долго не удаётся. */
    private fun trimMemoryBuffer(maxItems: Int = 200) {
        while (memBuf.size > maxItems) {
            memBuf.removeAt(0)
            if (memStart.isNotEmpty()) memStart.removeAt(0)
        }
    }

    private suspend fun saveMemory(json: String, starts: List<Long>) {
        val arr = parseJson(json).optJSONArray("items") ?: return
        val recent = db.memory().all().filter { it.day >= DayUtil.startOfDay(System.currentTimeMillis()) - 3 * 86_400_000L }
            .map { norm(it.content) }.toMutableSet()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val content = o.optString("content").trim().replaceFirstChar { it.uppercase() }
            if (content.length < 3) continue
            if (!recent.add(norm(content))) continue
            val ref = o.optInt("ref", -1)
            val start = if (ref in starts.indices) starts[ref] else (starts.firstOrNull() ?: System.currentTimeMillis())
            db.memory().insert(
                MemoryEntity(
                    kind = MemoryKind.fromDb(o.optString("kind")).db,
                    content = content.take(400),
                    person = o.optString("person").trim().take(100),
                    context = o.optString("context").trim().take(500),
                    day = DayUtil.startOfDay(start),
                    refStart = start,
                    refEnd = start,
                ),
            )
        }
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** Подсказать имена говорящим по содержанию разговора (запускается вручную в карточке). */
    fun suggestNames(meetingId: Long) = scope.launch {
        runCatching { suggestNamesSuspend(meetingId) }
    }

    private suspend fun suggestNamesSuspend(meetingId: Long) {
        if (settings.apiKey.isBlank()) return
        val m = db.meetings().byId(meetingId) ?: return
        val segs = db.segments().range(m.startsAt, m.endsAt).filter { it.transcript.isNotBlank() }
        if (segs.isEmpty()) return
        val text = buildTranscript(segs)
        val out = withRetry {
            client.chat(
                system = Prompts.ROLE_SYSTEM,
                user = Prompts.roleUser(text),
                json = true,
                maxTokens = 1024,
                temperature = 0.1,
            )
        }
        val arr = runCatching { parseJson(out).optJSONArray("speakers") }.getOrNull() ?: return
        val engine = speakerEngine
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            if (name.length < 2) continue
            val who = o.optString("speaker").trim()
            val idx = Regex("(\\d+)").find(who)?.groupValues?.get(1)?.toIntOrNull()?.minus(1) ?: -1
            if (idx >= 0) {
                engine.nameInMeeting(idx, m.startsAt, m.endsAt, name)
            } else {
                // подпись для владельца: если это «Вы», сразу узнаём собственный голос
                val self = db.speakers().self()
                if (self != null) engine.nameInMeeting(0, m.startsAt, m.endsAt, self.name)
            }
        }
    }
    // ---------------------------------------------------------------- закрытие дня и уборка

    private var lastFold = 0L
    private var lastCleanup = 0L
    private var foldedDays = mutableSetOf<Long>()

    suspend fun checkDayFold() {
        val now = System.currentTimeMillis()
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val h = c.get(Calendar.HOUR_OF_DAY)
        if (h < 2) return
        val foldDay = if (h < 5) DayUtil.shiftDay(DayUtil.startOfDay(now), -1) else return
        if (foldedDays.contains(foldDay)) return
        if (now - lastFold < 2 * 60_000L) return
        lastFold = now
        val left = db.segments().range(foldDay, DayUtil.dayEnd(foldDay))
            .count { it.status == SegmentStatus.PENDING.db || it.status == SegmentStatus.TRANSCRIBING.db }
        if (left > 0) return
        // всё расшифровано — доделываем конспекты и память
        runCatching { flushMemory() }
        val meetings = db.meetings().overlapping(foldDay, DayUtil.dayEnd(foldDay))
        for (m in meetings) {
            if (!m.dirty && m.summary.isNotBlank()) continue
            runCatching { meetingLock.withLock { analyzeMeeting(m) } }
        }
        foldedDays.add(foldDay)
    }

    private suspend fun cleanupAudio() {
        val days = settings.retentionDays
        if (days <= 0) return
        if (System.currentTimeMillis() - lastCleanup < 6 * 3_600_000L) return
        lastCleanup = System.currentTimeMillis()
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        val old = db.segments().olderWithFile(cutoff)
        if (old.isEmpty()) return
        val root = File(app.filesDir, "audio").absolutePath
        old.forEach { e -> if (e.filePath.startsWith(root)) File(e.filePath).delete() }
        db.segments().clearFilesBefore(cutoff)
    }

    // ---------------------------------------------------------------- чат

    suspend fun ask(question: String): String {
        if (settings.apiKey.isBlank()) throw ApiException(401, "Нет ключа", "Добавьте ключ DeepSeek в Настройках")
        val now = System.currentTimeMillis()
        val archive = buildArchive(question, now)
        val history = db.chat().last(8).reversed().map { it.role to it.content }
        val user = "Архив записей (сейчас ${DayUtil.humanDateTime(now)}):\n$archive\n\nВопрос: $question"
        val answer = withRetry {
            client.chat(
                system = Prompts.CHAT_SYSTEM,
                user = user,
                json = false,
                maxTokens = 4096,
                temperature = 0.3,
                history = history,
            )
        }
        db.chat().insert(ChatEntity(role = "user", content = question))
        db.chat().insert(ChatEntity(role = "assistant", content = answer.ifBlank { "Не удалось получить ответ, попробуйте ещё раз." }))
        return answer
    }

    /** Архив для вопроса: итоги нужных дней, память и дословные фрагменты по теме. */
    suspend fun buildArchive(question: String, now: Long = System.currentTimeMillis(), maxChars: Int = 45_000): String {
        val sb = StringBuilder()
        val days = pickDays(question, now)
        val meetings = days.flatMap { d -> db.meetings().overlapping(DayUtil.dayStart(d), DayUtil.dayEnd(d)) }
            .distinctBy { it.id }
            .sortedByDescending { it.startsAt }
        for (m in meetings) {
            if (sb.length > maxChars / 2) break
            if (m.summary.isBlank() && m.title.isBlank()) continue
            sb.appendLine("== ${DayUtil.dayLabel(m.day)}, ${DayUtil.time(m.startsAt)}–${DayUtil.time(m.endsAt)} · ${m.title.ifBlank { "разговор" }}")
            if (m.summary.isNotBlank()) sb.appendLine("Суть: ${m.summary}")
            if (m.decisions.isNotBlank()) sb.appendLine("Решения:\n${m.decisions}")
            if (m.tasks.isNotBlank()) sb.appendLine("Задачи:\n${m.tasks}")
            if (m.questions.isNotBlank()) sb.appendLine("Открытые вопросы:\n${m.questions}")
            sb.appendLine()
        }
        val mem = db.memory().all().filter { it.day >= DayUtil.startOfDay(now) - 45 * 86_400_000L }
        if (mem.isNotEmpty()) {
            sb.appendLine("== Память: просьбы, обещания, задачи, факты ==")
            mem.take(160).forEach {
                val label = when (MemoryKind.fromDb(it.kind)) {
                    MemoryKind.TASK, MemoryKind.REQUEST -> "дело"
                    MemoryKind.PROMISE -> "обещание"
                    MemoryKind.IDEA -> "идея"
                    MemoryKind.FACT -> "факт"
                }
                val person = if (it.person.isNotBlank()) " (${it.person})" else ""
                val done = if (it.done) " [выполнено]" else ""
                sb.appendLine("- [${DayUtil.dayLabel(it.day)}, ${DayUtil.time(it.refStart)}] ($label)$person ${it.content}$done")
            }
            sb.appendLine()
        }
        val raw = db.segments().range(DayUtil.startOfDay(now) - 14L * 86_400_000L, now).filter { it.transcript.isNotBlank() }
        val relevant = filterSegments(question, raw)
        if (relevant.isNotEmpty() && sb.length < maxChars) {
            sb.appendLine("== Дословные фрагменты ==")
            for (s in relevant) {
                val line = "${DayUtil.humanDateTime(s.startMs)}: ${s.transcript}"
                if (sb.length + line.length > maxChars) break
                sb.appendLine(line)
            }
        }
        return sb.toString()
    }

    private fun filterSegments(question: String, list: List<SegmentEntity>): List<SegmentEntity> {
        val words = question.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 4 && it !in STOP_WORDS }
        val now = System.currentTimeMillis()
        if (words.isEmpty()) return list.filter { it.startMs > now - 3 * 86_400_000L }.takeLast(150)
        val scored = list.mapNotNull { s ->
            val low = s.transcript.lowercase()
            val hits = words.count { low.contains(it) }
            if (hits > 0) (s to hits) else null
        }.sortedByDescending { it.second }
        val recent = list.filter { it.startMs > now - 2 * 86_400_000L }
        return (scored.map { it.first } + recent).distinctBy { it.id }.sortedBy { it.startMs }.takeLast(300)
    }

    private fun pickDays(question: String, now: Long): List<Long> {
        val q = question.lowercase()
        val today = DayUtil.startOfDay(now)
        val days = sortedSetOf(today)
        Regex("(\\d+)\\s*(день|дня|дней|сутки|суток)").findAll(q).forEach {
            val n = it.groupValues[1].toIntOrNull() ?: 0
            if (n in 0..60) days.add(today - n * 86_400_000L)
        }
        val nums = mapOf("один" to 1, "одну" to 1, "два" to 2, "две" to 2, "три" to 3, "четыре" to 4,
            "пять" to 5, "шесть" to 6, "семь" to 7, "восемь" to 8, "девять" to 9, "десять" to 10)
        nums.forEach { (w, n) -> if (Regex("\\b$w\\b").containsMatchIn(q)) days.add(today - n * 86_400_000L) }
        if (q.contains("позавчера")) days.add(today - 2 * 86_400_000L)
        if (Regex("\\bвчера\\b").containsMatchIn(q)) days.add(today - 86_400_000L)
        if (q.contains("прошл")) (1L..7L).forEach { days.add(today - it * 86_400_000L) }
        if (q.contains("недел")) (0L..7L).forEach { days.add(today - it * 86_400_000L) }
        if (q.contains("месяц")) (0L..15L).forEach { days.add(today - it * 86_400_000L) }
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val todayDow = cal.get(Calendar.DAY_OF_WEEK)
        val dows = mapOf("воскресенье" to Calendar.SUNDAY, "понедельник" to Calendar.MONDAY,
            "вторник" to Calendar.TUESDAY, "среду" to Calendar.WEDNESDAY, "среда" to Calendar.WEDNESDAY,
            "четверг" to Calendar.THURSDAY, "пятницу" to Calendar.FRIDAY, "пятница" to Calendar.FRIDAY,
            "субботу" to Calendar.SATURDAY, "суббота" to Calendar.SATURDAY)
        dows.forEach { (w, d) ->
            if (Regex("\\b$w\\b").containsMatchIn(q)) {
                var diff = todayDow - d
                if (diff <= 0) diff += 7
                days.add(today - diff * 86_400_000L)
            }
        }
        (0L..2L).forEach { days.add(today - it * 86_400_000L) }
        return days.sortedDescending().take(12)
    }

    // ---------------------------------------------------------------- утилиты

    private suspend fun <T> withRetry(times: Int = 2, block: suspend () -> T): T {
        var lastText: String? = null
        var lastError: ApiException? = null
        repeat(times) { i ->
            try {
                val r = block()
                if (r.toString().isNotBlank()) return r
                lastText = r.toString()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                lastError = e
                // Баланс исчерпан — сразу предупреждаем, где пополнить.
                if (e.code == 402) BalanceAlert.show(app, "Пополнение: ${BalanceAlert.URL}")
                if (e.code == 401 || e.code == 402) throw e
            } catch (e: Exception) {
                lastError = ApiException(0, e.message ?: "Ошибка", e.message ?: e.javaClass.simpleName)
            }
            delay(1500L * (i + 1))
        }
        throw lastError ?: ApiException(0, "Пустой ответ ${lastText ?: ""}", "Модель вернула пустой ответ")
    }

    private fun bullets(s: String): String =
        s.lines().map { it.trim() }.filter { it.isNotBlank() && it != "-" }
            .joinToString("\n") { if (it.startsWith("-") || it.startsWith("•")) it else "- ${it.trimStart('-', '•', ' ')}" }

    private fun parseJson(raw: String): JSONObject {
        var s = raw.trim()
        if (s.startsWith("```")) {
            s = s.removePrefix("```json").removePrefix("```").trim().removeSuffix("```").trim()
        }
        val f = s.indexOf('{')
        val l = s.lastIndexOf('}')
        if (f >= 0 && l > f) s = s.substring(f, l + 1)
        return JSONObject(s)
    }

    private fun cleanTranscript(text: String): String =
        text.trim().replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n")

    private fun splitByBudget(text: String, budget: Int): List<String> {
        if (text.length <= budget) return listOf(text)
        val out = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            var end = minOf(i + budget, text.length)
            if (end < text.length) {
                val nl = text.lastIndexOf('\n', end)
                if (nl > i + budget / 2) end = nl
            }
            out.add(text.substring(i, end))
            i = end
        }
        return out
    }

    companion object {
        @Volatile private var inst: Pipeline? = null

        fun get(context: Context): Pipeline = inst ?: synchronized(this) {
            inst ?: Pipeline(context.applicationContext).also { inst = it }
        }

        private val STOP_WORDS = setOf(
            "меня", "мне", "это", "было", "был", "была", "были", "какой", "какая", "какие", "кого", "кому", "что",
            "когда", "просили", "просил", "сказали", "сказал", "если", "чтобы", "потом", "чего", "вроде",
            "надо", "нужно", "можно", "есть", "быть", "разговор", "встреча", "встрече", "встречу",
            "помню", "говорили", "говорил", "тогда", "там", "где", "также", "ещё", "еще", "просто", "кстати",
            "может", "давай", "время", "сегодня", "вчера", "завтра",
        )
    }
}
