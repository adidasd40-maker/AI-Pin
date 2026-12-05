package info.dspin.app.record

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import info.dspin.app.App
import info.dspin.app.R
import info.dspin.app.data.AppDb
import info.dspin.app.data.DayUtil
import info.dspin.app.data.Repo
import info.dspin.app.data.SegmentEntity
import info.dspin.app.data.Settings
import info.dspin.app.pipeline.Pipeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Сервис записи дня. Работает в foreground с типом "microphone" —
 * при включённой записи микрофон доступен даже при заблокированном экране.
 *
 * Поиск речи, нарезка, запись файлов, накопление сегментов и запуск конвейера.
 */
class RecordingService : Service(), VadSegmenter.Listener {

    data class State(
        val running: Boolean = false,
        val micOn: Boolean = false,
        val levelDb: Float = -90f,
        val speaking: Boolean = false,
        val manual: Boolean = false,
        val since: Long = 0,
        val micRestarts: Int = 0,
        val lastError: String = "",
        val todayBytes: Long = 0,
        /** Запись приостановлена расписанием (сейчас не те часы/день). */
        val scheduledOff: Boolean = false,
        val todaySegments: Int = 0,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var settings: Settings
    private lateinit var db: AppDb
    private lateinit var repo: Repo
    private var segmenter: VadSegmenter? = null

    @Volatile private var recording = false
    private var worker: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var notification: Notification? = null
    private var ticker: Job? = null
    private var lastLevelPush = 0L
    private var lastStateLog = 0L

    /** Диагностика: состояние сервиса и микрофона в logcat, чтобы найти причину остановок записи. */
    private fun logState(where: String) {
        val now = System.currentTimeMillis()
        if (now - lastStateLog < 1000) return // не чаще раза в секунду
        lastStateLog = now
        android.util.Log.i(
            "DSpin",
            "$where running=$recording mic=${_state.value.micOn} worker=${worker != null} err=${_state.value.lastError}",
        )
    }

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        db = AppDb.get(this)
        repo = Repo(db)
        createChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRecording()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RECORD_MANUAL -> {
                ensureRunning()
                segmenter?.startManual()
                pushNotification(force = true)
            }
            ACTION_STOP_MANUAL -> segmenter?.stopManual()
            ACTION_CLOSE -> {
                segmenter?.stopManual()
                // Сначала закрываем текущий сегмент, чтобы он попал в базу.
                segmenter?.flush()
                stopRecording()
                // Завершили сессию — дальше снова действует расписание.
                forcedOnce = false
                // Не гасим сразу: дожидаемся расшифровки уже записанного, иначе последний
                // разговор остаётся в очереди и не появляется в списке. Сервис закроется сам,
                // когда очередь опустеет (или через 3 минуты — на случай, если сети нет).
                waitForQueueThenStop()
            }
            ACTION_PAUSE_MIC -> {
                // Отдаём микрофон другому экрану (запись образца голоса), запись дня не закрываем.
                logState("pause mic for voice sample")
                pauseMic()
            }
            ACTION_RESUME_MIC -> {
                logState("resume mic after voice sample")
                if (recording) resumeMic()
            }
            ACTION_START_NOW -> {
                // Разовый запуск «по обстоятельствам»: пишем сразу, не дожидаясь окна расписания.
                // Действует до остановки; в остальном режим обычный (расписание снова применится
                // после «Завершить день» или перезапуска).
                forcedOnce = true
                logState("start now (по кнопке, мимо расписания)")
                ensureRunning()
            }
            ACTION_PROCESS_NOW -> {
                ensureRunning()
                Pipeline.get(this).requestProcessing()
            }
            else -> ensureRunning()
        }
        return START_STICKY
    }

    /** Разовый запуск по кнопке: игнорируем расписание, пока идёт эта сессия записи. */
    @Volatile
    private var forcedOnce = false

    private fun ensureRunning() {
        if (!recording) startRecording()
    }

    private fun startRecording() {
        if (recording) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _state.update { it.copy(lastError = "Нет разрешения на микрофон") }
            // Сервис не может жить без микрофона: уходим из foreground, иначе Android убьёт приложение.
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return
        }
        if (!forcedOnce && !settings.scheduleAllows()) {
            // Вне расписания: микрофон не нужен, поэтому тип сервиса — «данные», а не микрофон.
            // Так система не требует фонового доступа к микрофону (Android 14+ иначе выбрасывает
            // SecurityException, и приложение падает при старте из фона).
            _state.update { it.copy(running = false, scheduledOff = true, since = System.currentTimeMillis()) }
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                buildNotification(),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
            logState("schedule wait")
            pushNotification(force = true)
            startWaitTicker()
            return
        }

        logState("startRecording")
        ServiceCompat.startForeground(
            this,
            NOTIF_ID,
            buildNotification(),
            if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
        )
        logState("startForeground")

        acquireWakeLock()
        recording = true
        _state.update { it.copy(running = true, since = System.currentTimeMillis()) }

        Pipeline.get(this).ensureStarted()
        scope.launch { Pipeline.get(this@RecordingService).checkDayFold() }

        val seg = VadSegmenter(settings, this)
        segmenter = seg
        startWorker(seg)

        // Простой таймер активной записи: следит за окном расписания и обновляет статистику.
        ticker?.cancel()
        ticker = scope.launch {
            while (recording) {
                checkSchedule()
                if (!recording) break
                kotlinx.coroutines.delay(15_000)
            }
        }
    }

    /** Ждём следующего окна расписания: каждые 15 секунд проверяем, не пора ли писать. */
    private fun startWaitTicker() {
        ticker?.cancel()
        val self = this
        ticker = scope.launch {
            while (true) {
                if (settings.scheduleAllows()) {
                    _state.update { it.copy(scheduledOff = false, lastError = "") }
                    // стартуем в разрешённое время — уже без ожидания
                    self.startRecording()
                    return@launch
                }
                _state.update { it.copy(scheduledOff = !recording) }
                pushNotification(force = true)
                kotlinx.coroutines.delay(15_000)
            }
        }
    }

    private fun startWorker(seg: VadSegmenter) {
        stopWorker()
        recording = true
        worker = Thread {
            runMic(seg)
        }.also { it.name = "ds-pin-mic"; it.start() }
    }

    private fun stopWorker() {
        worker = null
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
    }

    /** Время последней проверки подключения наушников (переоткрываем микрофон не чаще раза в 3 с). */
    @Volatile
    private var lastDeviceCheck = 0L

    private fun runMic(seg: VadSegmenter) {
        val me = Thread.currentThread()
        var restarts = 0
        while (worker === me && recording) {
            val minBuf = AudioRecord.getMinBufferSize(
                settings.sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(4096)
            val bufSize = minBuf * 2
            var ar: AudioRecord? = null
            try {
                ar = createAudioRecord(bufSize)
                if (ar == null || ar.state != AudioRecord.STATE_INITIALIZED) {
                    fail("Микрофон недоступен (микрофон занят другим приложением или без разрешения)")
                    Thread.sleep(3_000)
                    continue
                }
                audioRecord = ar
                ar.startRecording()
                _state.update { it.copy(micOn = true) }
                pushNotification(force = true)

                val buf = ByteArray(bufSize)
                val dayDir = File(segDir(), dayFolderName())
                dayDir.mkdirs()
                seg.dir = dayDir
                seg.reset()
                var baseMs = System.currentTimeMillis()
                val openedWithBt = settings.useBluetoothMic && BluetoothAudio.connectedHeadset(this) != null

                while (worker === me && recording) {
                    val n = ar.read(buf, 0, buf.size)
                    if (n > 0) {
                        seg.feed(buf, baseMs, n)
                        baseMs += n * 1000L / (settings.sampleRate * 2L)
                        restarts = 0
                    } else if (n < 0) {
                        fail("Ошибка чтения микрофона: $n")
                        break
                    }
                    // Подключили/отключили Bluetooth-наушники во время записи — переоткрываем
                    // микрофон, чтобы звук пошёл из нужного места (раз в 3 секунды, не чаще).
                    val now = System.currentTimeMillis()
                    if (now - lastDeviceCheck > 3_000L) {
                        lastDeviceCheck = now
                        val shouldUseBt = settings.useBluetoothMic && BluetoothAudio.connectedHeadset(this) != null
                        if (shouldUseBt != openedWithBt) {
                            logState("audio device changed -> reopen (bt=$shouldUseBt)")
                            break
                        }
                    }
                }
            } catch (t: Throwable) {
                fail("Микрофон: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                _state.update { it.copy(micOn = false) }
                try {
                    ar?.stop()
                } catch (_: Exception) {
                }
                ar?.release()
                audioRecord = null
            }

            if (worker === me && recording) {
                restarts++
                _state.update { it.copy(micRestarts = _state.value.micRestarts + 1) }
                val delayMs = (1_000L shl (restarts.coerceAtMost(5) - 1)).coerceAtMost(30_000L)
                pushNotification(force = true)
                if (restarts % 8 == 0 && !isScreenOn()) {
                    // экран выключен, а Android всё равно забирает микрофон — поднимаем активность
                    acquireWakeLock(force = true)
                }
                try {
                    Thread.sleep(delayMs)
                } catch (_: InterruptedException) {
                }
            }
        }
    }

    private fun createAudioRecord(bufSize: Int): AudioRecord? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        // Настройка «пишем с Bluetooth-наушников»: включается, только если наушники реально подключены.
        // Если наушники отключили — сами возвращаемся к микрофону телефона.
        val wantBt = settings.useBluetoothMic && BluetoothAudio.connectedHeadset(this) != null
        if (settings.useBluetoothMic && !wantBt) {
            _state.update { it.copy(lastError = "") }
        }
        val candidates = if (wantBt) {
            // Микрофон Bluetooth доступен только через канал SCO; его открывает VOICE_COMMUNICATION.
            BluetoothAudio.preferHeadset(this)
            listOf(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC,
            )
        } else {
            BluetoothAudio.clearPreferHeadset(this)
            listOf(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC,
            )
        }
        for (src in candidates) {
            try {
                val ar = AudioRecord(
                    src,
                    settings.sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize,
                )
                if (ar.state != AudioRecord.STATE_INITIALIZED) {
                    ar.release()
                    continue
                }
                // Для записи встреч отключаем эхо-подавление и АРУ: они "съедают" голоса вокруг.
                try {
                    if (NoiseSuppressor.isAvailable() && src == MediaRecorder.AudioSource.MIC) {
                        NoiseSuppressor.create(ar.audioSessionId)?.enabled = true
                    }
                    if (AcousticEchoCanceler.isAvailable()) {
                        AcousticEchoCanceler.create(ar.audioSessionId)?.enabled = false
                    }
                    if (AutomaticGainControl.isAvailable()) {
                        AutomaticGainControl.create(ar.audioSessionId)?.enabled = false
                    }
                } catch (_: Exception) {
                }
                return ar
            } catch (e: Exception) {
                fail("Не удалось открыть микрофон: ${e.message}")
            }
        }
        return null
    }

    private fun fail(message: String) {
        _state.update { it.copy(lastError = message) }
    }

    /**
     * Досрочная расшифровка перед остановкой: запускает обработку и ждёт пустую очередь.
     * Пока ждём, сервис остаётся foreground — Android его не прибьёт.
     */
    private fun waitForQueueThenStop() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
        scope.launch {
            val pipeline = Pipeline.get(this@RecordingService)
            runCatching { pipeline.requestProcessing() }
            val deadline = System.currentTimeMillis() + 3 * 60_000L
            while (System.currentTimeMillis() < deadline) {
                val left = runCatching { repo.segments.pendingCount() }.getOrDefault(0)
                if (left <= 0) break
                delay(1500)
            }
            logState("queue drained, stopping service")
            stopSelf()
        }
    }

    private fun stopRecording() {
        logState("stopRecording request")
        if (!recording) return
        recording = false
        _state.update { it.copy(running = false, micOn = false, speaking = false, manual = false) }
        segmenter?.stopManual()
        stopWorker()
        worker?.interrupt()
        worker = null
        ticker?.cancel()
        ticker = null
        segmenter = null
        releaseWakeLock()
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
    }

    // --- VadSegmenter.Listener -------------------------------------------------

    override fun onSegmentReady(file: File, startOfSpeechMs: Long, endOfSpeechMs: Long, displayStart: Long, displayEnd: Long, manual: Boolean) {
        scope.launch {
            val e = SegmentEntity(
                startMs = startOfSpeechMs,
                endMs = endOfSpeechMs,
                displayStart = displayStart,
                displayEnd = displayEnd,
                filePath = file.absolutePath,
                bytes = file.length(),
                transcript = "",
                status = info.dspin.app.data.SegmentStatus.PENDING.db,
                manual = manual,
            )
            repo.segments.insert(e)
            _state.update { it.copy(todaySegments = it.todaySegments + 1, todayBytes = it.todayBytes + e.bytes) }
            Pipeline.get(this@RecordingService).requestProcessing()
            if (manual) {
                pushNotification(force = true)
            }
        }
    }

    override fun onLevel(db: Float, speaking: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val manual = segmenter?.isManualActive == true
        if (now - lastLevelPush < 150 && speaking == _state.value.speaking && manual == _state.value.manual) return
        lastLevelPush = now
        _state.update { it.copy(levelDb = db, speaking = speaking || manual, manual = manual) }
        if (now % 1000 < 200) pushNotification(force = false)
    }

    override fun onError(message: String) {
        fail(message)
    }

    // --- Статистика и уведомление -------------------------------------------------

    /** Вызывается таймером при активной записи: окно закрылось — микрофон выключаем, ждём следующего. */
    private fun checkSchedule() {
        if (!forcedOnce && !settings.scheduleAllows() && recording) {
            _state.update { it.copy(scheduledOff = true) }
            pauseMic()
            startWaitTicker()
        } else if (recording) {
            refreshTodayStats()
        }
    }

    /** Мягко остановить запись (без снятия сервиса с foreground). */
    private fun pauseMic() {
        logState("schedule pause")
        ticker?.cancel()
        ticker = null
        recording = false
        segmenter?.stopManual()
        stopWorker()
        worker?.interrupt()
        worker = null
        segmenter = null
        releaseWakeLock()
        _state.update { it.copy(running = false, micOn = false, speaking = false, manual = false) }
        pushNotification(force = true)
    }

    /** Вернуть микрофон в работу после записи образца голоса. */
    private fun resumeMic() {
        if (recording) return
        logState("resume mic")
        startRecording()
        pushNotification(force = true)
    }
    private fun refreshTodayStats() {
        scope.launch {
            try {
                val day = DayUtil.startOfDay(System.currentTimeMillis())
                val list = repo.range(day, DayUtil.dayEnd(day))
                val bytes = list.sumOf { if (it.filePath.isNotBlank()) it.bytes else 0L }
                _state.update { it.copy(todayBytes = bytes, todaySegments = list.size) }
            } catch (_: Exception) {
            }
        }
    }

    private fun acquireWakeLock(force: Boolean = false) {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock?.isHeld == true && !force) return
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AI Пин:запись дня").also {
            it.setReferenceCounted(false)
            it.acquire()
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun isScreenOn(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return if (Build.VERSION.SDK_INT >= 20) pm.isInteractive else @Suppress("DEPRECATION") pm.isScreenOn
    }

    private fun createChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val rec = NotificationChannel(CHANNEL_REC, getString(R.string.notif_channel_recording), NotificationManager.IMPORTANCE_MIN).apply {
            description = "Постоянная запись дня и статус обработки"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        val alt = NotificationChannel(CHANNEL_ALERT, getString(R.string.notif_channel_alerts), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Ошибки, напоминания, итоги дня"
        }
        nm.createNotificationChannel(rec)
        nm.createNotificationChannel(alt)
    }

    private fun contentIntent(action: String? = null): PendingIntent {
        val i = Intent(this, info.dspin.app.ui.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            if (action != null) putExtra("action", action)
        }
        return PendingIntent.getActivity(this, 1, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun serviceIntent(action: String): PendingIntent =
        PendingIntent.getService(this, action.hashCode(), Intent(this, RecordingService::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun buildNotification(): Notification {
        val s = _state.value
        val now = System.currentTimeMillis()
        val p = Pipeline.get(this)
        val ps = p.state.value
        val sinceMin = if (s.since > 0) (now - s.since) / 60_000 else 0
        val title = when {
            s.scheduledOff -> "● Жду расписания"
            s.manual -> "● Идёт запись · отчётливо"
            s.speaking -> "● Слышу речь"
            s.micOn -> "● Запись дня"
            else -> "● Запись дня (микрофон перезапускается)"
        }
        val parts = mutableListOf<String>()
        if (s.scheduledOff) {
            val next = settings.nextStart()
            parts += if (next != null) "следующее включение ${next.first} в ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(next.second))}" else "вне расписания"
        } else {
            parts += "с ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(s.since))} · $sinceMin мин"
        }
        parts += "${s.todaySegments} фрагм. · ${info.dspin.app.data.Fmt.size(s.todayBytes)}"
        parts += when {
            !settings.apiKey.isNullOrBlank() && ps.errors > 0 && ps.pending == 0 && ps.transcribing == 0 -> "ошибок: ${ps.errors}"
            ps.transcribing > 0 -> "распознаю: ${ps.transcribing}"
            ps.pending > 0 -> "в очереди: ${ps.pending}"
            else -> "всё расшифровано"
        }
        p.state.value.lastError.takeIf { it.isNotBlank() }?.let { parts += it.take(80) }

        val b = NotificationCompat.Builder(this, CHANNEL_REC)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(parts.joinToString(" · "))
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setOngoing(s.running)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentIntent())
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)

        b.addAction(0, if (s.manual) "Стоп" else "Отче́тливо", serviceIntent(if (s.manual) ACTION_STOP_MANUAL else ACTION_RECORD_MANUAL))
        b.addAction(0, "Обработать", serviceIntent(ACTION_PROCESS_NOW))
        b.addAction(0, "Завершить день", serviceIntent(ACTION_CLOSE))
        return b.build()
    }

    private fun pushNotification(force: Boolean) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val n = buildNotification()
            nm.notify(NOTIF_ID, n)
        } catch (_: Exception) {
        }
    }

    private val dayFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private fun dayFolderName(): String = dayFormatter.format(Date())

    private fun segDir(): File = File(filesDir, "audio")

    override fun onDestroy() {
        logState("onDestroy")
        recording = false
        stopWorker()
        segmenter?.reset()
        releaseWakeLock()
        scope.cancel()
        _state.update { it.copy(running = false, micOn = false) }
        Pipeline.get(this).stopAll()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_REC = "recording"
        const val CHANNEL_ALERT = "alerts"
        const val NOTIF_ID = 1001

        const val ACTION_START = "info.dspin.app.START"
        const val ACTION_STOP = "info.dspin.app.STOP"
        const val ACTION_RECORD_MANUAL = "info.dspin.app.MANUAL"
        const val ACTION_STOP_MANUAL = "info.dspin.app.MANUAL_STOP"
        const val ACTION_CLOSE = "info.dspin.app.CLOSE"
        const val ACTION_PROCESS_NOW = "info.dspin.app.PROCESS"
        const val ACTION_START_NOW = "info.dspin.app.START_NOW"
        const val ACTION_PAUSE_MIC = "info.dspin.app.PAUSE_MIC"
        const val ACTION_RESUME_MIC = "info.dspin.app.RESUME_MIC"

        private val _state = MutableStateFlow(State())
        val state: StateFlow<State> = _state.asStateFlow()

        /**
         * Запуск записи.
         *
         * Важно: сервис обязан вызвать startForeground() в первые ~5 секунд, иначе Android
         * убивает приложение с ForegroundServiceDidNotStartInTimeException. Поэтому сначала
         * создаём сервис обычным startService (он не переходит в foreground и не торопит),
         * а затем шлём startForegroundService — этот вызов доходит до уже живого сервиса.
         */
        /** Записать сейчас — вопреки расписанию, разово (кнопка на главной). */
        fun startNow(context: Context) {
            val i = Intent(context, RecordingService::class.java).setAction(ACTION_START_NOW)
            runCatching { context.startService(i) }
            ContextCompat.startForegroundService(context, i)
        }

        fun requestStart(context: Context) {
            val i = Intent(context, RecordingService::class.java).setAction(ACTION_START)
            runCatching { context.startService(i) }
            ContextCompat.startForegroundService(context, i)
        }

        fun manual(context: Context, on: Boolean) {
            val i = Intent(context, RecordingService::class.java).setAction(if (on) ACTION_RECORD_MANUAL else ACTION_STOP_MANUAL)
            runCatching { context.startService(i) }
            ContextCompat.startForegroundService(context, i)
        }

        fun closeDay(context: Context) {
            val i = Intent(context, RecordingService::class.java).setAction(ACTION_CLOSE)
            runCatching { context.startService(i) }
            ContextCompat.startForegroundService(context, i)
        }

        fun processNow(context: Context) {
            val i = Intent(context, RecordingService::class.java).setAction(ACTION_PROCESS_NOW)
            runCatching { context.startService(i) }
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RecordingService::class.java).setAction(ACTION_STOP))
        }

        fun isRecording(): Boolean = _state.value.running
    }
}
