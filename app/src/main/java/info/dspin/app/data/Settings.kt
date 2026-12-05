package info.dspin.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** Все настройки приложения в одном месте (SharedPreferences). */
class Settings(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("dspin_settings", Context.MODE_PRIVATE)

    /** API-ключ DeepSeek. Хранится в приватном хранилище приложения. */
    var apiKey: String
        get() = SecureStore.decrypt(sp.getString("api_key", "") ?: "")
        set(v) = sp.edit { putString("api_key", SecureStore.encrypt(v.trim())) }

    /** Основной адрес API. Пользователь может заменить (например, если доступен другой шлюз). */
    var baseUrl: String
        get() = sp.getString("base_url", DEFAULT_BASE_URL)?.trim().orEmpty()
        set(v) = sp.edit { putString("base_url", v.trim()) }

    /** Скорость: 0 = экономично (нарезка крупными блоками), 1 = баланс, 2 = почти реальное время. */
    var profile: Int
        get() = sp.getInt("profile", 1)
        set(v) = sp.edit { putInt("profile", v) }

    var thresholdDb: Float
        get() = sp.getFloat("threshold_db", -48f)
        set(v) = sp.edit { putFloat("threshold_db", v) }

    var silenceHoldMs: Int
        get() = sp.getInt("silence_hold_ms", 1200)
        set(v) = sp.edit { putInt("silence_hold_ms", v) }

    var continueGapMs: Int
        get() = sp.getInt("continue_gap_ms", 90_000)
        set(v) = sp.edit { putInt("continue_gap_ms", v) }

    /**
     * Чем расшифровывать речь (главный тумблер):
     *  - [ASR_OFFLINE] — офлайн-модель на телефоне (бесплатно),
     *  - [ASR_DEEPSEEK] — DeepSeek через интернет (точнее, платно).
     */
    var asrEngine: String
        get() = sp.getString("asr_engine", ASR_OFFLINE) ?: ASR_OFFLINE
        set(v) = sp.edit { putString("asr_engine", v) }

    val useDeepSeekAsr: Boolean get() = asrEngine == ASR_DEEPSEEK

    /**
     * Откуда писать звук:
     *  - [MIC_PHONE] — только микрофон телефона (наушники не используются),
     *  - [MIC_BLUETOOTH] — если подключены Bluetooth-наушники, писать с их микрофона,
     *    иначе — с телефона.
     */
    var micSource: String
        get() = sp.getString("mic_source", MIC_PHONE) ?: MIC_PHONE
        set(v) = sp.edit { putString("mic_source", v) }

    val useBluetoothMic: Boolean get() = micSource == MIC_BLUETOOTH
    /**
     * Отсекать телевизор, радио, музыку и ровный шум: такие фрагменты не уходят
     * на расшифровку (не тратят ни токены, ни время). Считается на телефоне.
     */
    var filterBroadcast: Boolean
        get() = sp.getBoolean("filter_broadcast", true)
        set(v) = sp.edit { putBoolean("filter_broadcast", v) }
    /** Какая офлайн-модель выбрана (каталог [info.dspin.app.asr.ModelSpec]). */
    var asrModel: String
        get() = sp.getString("asr_model", info.dspin.app.asr.ModelSpec.GIGAAM_V3.dir) ?: info.dspin.app.asr.ModelSpec.GIGAAM_V3.dir
        set(v) = sp.edit { putString("asr_model", v) }

    /** Если true — расшифровка останавливается при работе от аккумулятора. */
    var wifiOnly: Boolean
        get() = sp.getBoolean("wifi_only", false)
        set(v) = sp.edit { putBoolean("wifi_only", v) }

    var autoStart: Boolean
        get() = sp.getBoolean("auto_start", true)
        set(v) = sp.edit { putBoolean("auto_start", v) }

    /** Срок хранения аудио в днях; 0 — хранить всегда. */
    var retentionDays: Int
        get() = sp.getInt("retention_days", 7)
        set(v) = sp.edit { putInt("retention_days", v) }

    var biometricLock: Boolean
        get() = sp.getBoolean("biometric_lock", false)
        set(v) = sp.edit { putBoolean("biometric_lock", v) }

    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit { putBoolean("onboarded", v) }

    /** Записывать микрофон "всегда", не отключая при простое. */
    /** Учитывать SMS в памяти, если разрешён доступ. */
    var smsMemory: Boolean
        get() = sp.getBoolean("sms_memory", false)
        set(v) = sp.edit { putBoolean("sms_memory", v) }

    /** Записывать голоса собеседников (диаризация). */
    var diarize: Boolean
        get() = sp.getBoolean("diarize", true)
        set(v) = sp.edit { putBoolean("diarize", v) }

    var keepAwake: Boolean
        get() = sp.getBoolean("keep_awake", true)
        set(v) = sp.edit { putBoolean("keep_awake", v) }

    // ---------------------------------------------------------------- расписание

    /** Расписание включено: запись идёт только в выбранные дни и часы. */
    var scheduleEnabled: Boolean
        get() = sp.getBoolean("sched_enabled", false)
        set(v) = sp.edit { putBoolean("sched_enabled", v) }

    /** Будни (пн–пт): начало и конец в минутах от полуночи. 480–780 = 08:00–13:00. */
    var weekdayStartMin: Int
        get() = sp.getInt("sched_wd_start", 8 * 60)
        set(v) = sp.edit { putInt("sched_wd_start", v.coerceIn(0, 24 * 60)) }

    var weekdayEndMin: Int
        get() = sp.getInt("sched_wd_end", 13 * 60)
        set(v) = sp.edit { putInt("sched_wd_end", v.coerceIn(0, 24 * 60)) }

    var weekdayOn: Boolean
        get() = sp.getBoolean("sched_wd_on", true)
        set(v) = sp.edit { putBoolean("sched_wd_on", v) }

    /** Выходные (сб–вс): по умолчанию выключены — «настроить свой» режим. */
    var weekendOn: Boolean
        get() = sp.getBoolean("sched_we_on", false)
        set(v) = sp.edit { putBoolean("sched_we_on", v) }

    var weekendStartMin: Int
        get() = sp.getInt("sched_we_start", 10 * 60)
        set(v) = sp.edit { putInt("sched_we_start", v.coerceIn(0, 24 * 60)) }

    var weekendEndMin: Int
        get() = sp.getInt("sched_we_end", 20 * 60)
        set(v) = sp.edit { putInt("sched_we_end", v.coerceIn(0, 24 * 60)) }

    /** Правила расписания (чистая логика, проверяется отдельным тестом). */
    fun rules(): ScheduleRules = ScheduleRules(
        enabled = scheduleEnabled,
        weekdayOn = weekdayOn,
        weekdayStart = weekdayStartMin,
        weekdayEnd = weekdayEndMin,
        weekendOn = weekendOn,
        weekendStart = weekendStartMin,
        weekendEnd = weekendEndMin,
    )

    /**
     * Разрешена ли запись сейчас: будни (пн–пт) и выходные (сб–вс) со своими интервалами.
     * Конец раньше начала (22:00–02:00) — запись через полночь.
     */
    fun scheduleAllows(now: Long = System.currentTimeMillis()): Boolean = rules().allows(now)

    /** Ближайшее время включения (для подсказки на главной). */
    fun nextStart(now: Long = System.currentTimeMillis()): Pair<String, Long>? {
        if (!scheduleEnabled) return null
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = now
        for (d in 0..7) {
            val c = java.util.Calendar.getInstance().apply {
                timeInMillis = now
                add(java.util.Calendar.DAY_OF_YEAR, d)
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            val dow = c.get(java.util.Calendar.DAY_OF_WEEK)
            val weekend = dow == java.util.Calendar.SATURDAY || dow == java.util.Calendar.SUNDAY
            val on = if (weekend) weekendOn else weekdayOn
            if (!on) continue
            val startMin = if (weekend) weekendStartMin else weekdayStartMin
            val endMin = if (weekend) weekendEndMin else weekdayEndMin
            if (startMin == endMin) continue
            c.add(java.util.Calendar.MINUTE, startMin)
            if (c.timeInMillis > now) {
                val label = if (d == 0) "сегодня" else if (d == 1) "завтра" else if (weekend) "в выходной" else "в будни"
                return label to c.timeInMillis
            }
        }
        return null
    }

    /** Хвост тишины, который остаётся в аудиофайле до/после речи. */
    val preRollMs: Int get() = 450
    val tailMs: Int get() = 350

    /** Как долго событие (ещё в процессе) считается "встречей". */
    val meetingTimeoutMs: Long get() = 12 * 60_000L

    val sampleRate: Int get() = 16_000
    val frameMs: Int get() = 20

    /** Бюджет нарезки нарезки звука в одном запросе к ASR (секунды). */
    val maxChunkSec: Int
        get() = when (profile) {
            0 -> 110
            1 -> 60
            else -> 35
        }

    // ---- Резервное копирование ----

    /** Токен Яндекс.Диска. Хранится только на телефоне, как и ключ DeepSeek. */
    var yandexToken: String
        get() = SecureStore.decrypt(sp.getString("yandex_token", "") ?: "")
        set(v) = sp.edit { putString("yandex_token", SecureStore.encrypt(v)) }

    /** Логин владельца Диска — показываем «подключено как …». */
    var yandexLogin: String
        get() = sp.getString("yandex_login", "") ?: ""
        set(v) = sp.edit { putString("yandex_login", v) }

    /** Код восстановления: без него копию не открыть. */
    var recoveryCode: String
        get() = SecureStore.decrypt(sp.getString("recovery_code", "") ?: "")
        set(v) = sp.edit { putString("recovery_code", SecureStore.encrypt(v)) }

    /** Копировать ли аудио (иначе копия только с текстом — быстрее и меньше). */
    var backupWithAudio: Boolean
        get() = sp.getBoolean("backup_with_audio", true)
        set(v) = sp.edit { putBoolean("backup_with_audio", v) }

    /** Когда сделана последняя копия (0 — ещё не делали). */
    var lastBackupAt: Long
        get() = sp.getLong("last_backup_at", 0L)
        set(v) = sp.edit { putLong("last_backup_at", v) }

    // ---- Синхронизация с Яндекс.Диском ----

    /**
     * Когда копировать на Диск:
     *  [SYNC_MANUAL]   — только по кнопке;
     *  [SYNC_WIFI]     — только при подключении к Wi-Fi;
     *  [SYNC_SCHEDULE] — в заданные часы;
     *  [SYNC_ALWAYS]   — при любой сети, сразу после изменений.
     */
    @Suppress("UNUSED_VARIABLE")
    var syncMode: String
        get() = sp.getString("sync_mode", SYNC_MANUAL) ?: SYNC_MANUAL
        set(v) = sp.edit { putString("sync_mode", v) }

    /** Час начала окна синхронизации (0–23). */
    var syncStartHour: Int
        get() = sp.getInt("sync_start_hour", 23)
        set(v) = sp.edit { putInt("sync_start_hour", v) }

    /** Минута начала окна синхронизации (0–59). */
    var syncStartMinute: Int
        get() = sp.getInt("sync_start_min", 0)
        set(v) = sp.edit { putInt("sync_start_min", v) }

    /** Период повторения в часах (только для режима «по расписанию»). */
    var syncPeriodHours: Int
        get() = sp.getInt("sync_period_hours", 24)
        set(v) = sp.edit { putInt("sync_period_hours", v) }

    /** Копировать сразу при изменениях: срабатывает после каждого нового разговора. */
    var syncOnChange: Boolean
        get() = sp.getBoolean("sync_on_change", false)
        set(v) = sp.edit { putBoolean("sync_on_change", v) }

    /** Не гонять синхронизацию чаще этого (минуты) — защита от частых пробегов. */
    var syncMinIntervalMin: Int
        get() = sp.getInt("sync_min_interval_min", 30)
        set(v) = sp.edit { putInt("sync_min_interval_min", v) }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.deepseek.com"

        const val SYNC_MANUAL = "manual"
        const val SYNC_WIFI = "wifi"
        const val SYNC_SCHEDULE = "schedule"
        const val SYNC_ALWAYS = "always"
    }
}

const val ASR_OFFLINE = "offline"
const val ASR_DEEPSEEK = "deepseek"

const val MIC_PHONE = "phone"
const val MIC_BLUETOOTH = "bluetooth"
