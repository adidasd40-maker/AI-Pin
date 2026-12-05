package info.dspin.app.pipeline

import info.dspin.app.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Ошибка вызова API с понятным пользователю сообщением. */
class ApiException(val code: Int, val userMessage: String, val friendly: String) : Exception(userMessage)

/**
 * Клиент API DeepSeek:
 *  - /v1/tools/asr         — распознавание речи (WAV 16 бит PCM или Ogg Opus, до 120 с);
 *  - /chat/completions     — модель deepseek-flash в обычном и JSON-режиме.
 *
 * Ключ берётся из настроек приложения. Ничего не хранится вне телефона.
 */
class DeepSeek(private val settings: Settings) {

    companion object {
        /** Модель по умолчанию: DeepSeek-V4.1-Flash-1017 (id API deepseek-flash). */
        const val MODEL = "deepseek-flash"
        const val MODEL_LABEL = "DeepSeek V4.1-Flash"
    }

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .callTimeout(240, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * Адрес API.
     *
     * ВАЖНО: пользователь может указать свой адрес, и раньше ключ уходил на любой из них —
     * включая незащищённый http:// или чужой домен. Теперь:
     *  - разрешены только https-адреса;
     *  - по умолчанию — официальный адрес DeepSeek.
     * Ключ по-прежнему отправляется на выбранный адрес, но теперь пользователь
     * видит предупреждение в настройках, а незащищённые адреса запрещены.
     */
    private fun base(): String {
        val raw = settings.baseUrl.trimEnd('/').ifBlank { Settings.DEFAULT_BASE_URL }
        return if (raw.startsWith("https://", ignoreCase = true)) raw else Settings.DEFAULT_BASE_URL
    }

    private fun key(): String {
        val k = settings.apiKey.trim()
        if (k.isBlank()) throw ApiException(401, "Ключ DeepSeek не задан", "Добавьте ключ DeepSeek в Настройках")
        return k
    }

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val wavMedia = "audio/wav".toMediaType()

    data class AsrResult(val text: String, val durationMs: Long)

    /** Распознавание одного звукового файла. Бросает ApiException при понятных ошибках. */
    suspend fun asr(file: File): AsrResult = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", file.name, file.asRequestBody(wavMedia))
            .build()
        val req = Request.Builder()
            .url("${base()}/v1/tools/asr")
            .header("Authorization", "Bearer ${key()}")
            .post(body)
            .build()
        execute(req).use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw errorFor(resp.code, text)
            val jo = try {
                JSONObject(text)
            } catch (e: Exception) {
                throw ApiException(resp.code, "Некорректный ответ ASR: ${text.take(200)}", "Неожиданный ответ сервера")
            }
            AsrResult(
                text = jo.optString("text", "").trim(),
                durationMs = jo.optLong("duration_ms", 0),
            )
        }
    }

    /** Простой чат. Возвращает текст ответа модели. */
    suspend fun chat(
        system: String,
        user: String,
        json: Boolean = false,
        model: String = MODEL, // deepseek-flash (V4.1-Flash-1017) — основная модель
        maxTokens: Int = 8192,
        temperature: Double = 0.3,
        history: List<Pair<String, String>> = emptyList(),
    ): String = withContext(Dispatchers.IO) {
        val messages = JSONArray()
        if (system.isNotBlank()) {
            messages.put(JSONObject().put("role", "system").put("content", system))
        }
        history.forEach { (role, content) ->
            messages.put(JSONObject().put("role", role).put("content", content))
        }
        messages.put(JSONObject().put("role", "user").put("content", user))

        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("max_tokens", maxTokens)
            .put("temperature", temperature)
            .put("stream", false)
            // Без режима рассуждений: быстрее и ответ сразу в content (важно для проверки ключа).
            .put("thinking", JSONObject().put("type", "disabled"))
        if (json) payload.put("response_format", JSONObject().put("type", "json_object"))

        val req = Request.Builder()
            .url("${base()}/chat/completions")
            .header("Authorization", "Bearer ${key()}")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        execute(req).use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw errorFor(resp.code, text)
            val jo = JSONObject(text)
            val choice = jo.optJSONArray("choices")?.optJSONObject(0)
                ?: throw ApiException(resp.code, "Пустой ответ модели", "Модель не ответила")
            val msg = choice.optJSONObject("message")
            val content = msg?.optString("content").orEmpty().trim()
            // В режиме рассуждений ответ может лежать в reasoning_content при пустом content — берём его.
            if (content.isNotBlank()) content else msg?.optString("reasoning_content").orEmpty().trim()
        }
    }

    /**
     * Проверка ключа: короткий запрос к модели.
     * Возвращает текст ответа (может быть пустым, если модель ответила «в уме» —
     * 200 от сервера уже доказывает, что ключ рабочий).
     */
    suspend fun ping(): String = chat(
        system = "",
        user = "Ответь одним словом: работает",
        maxTokens = 300,
        temperature = 0.0,
    )

    private fun execute(req: Request, attempts: Int = 3): okhttp3.Response {
        var last: Exception? = null
        for (i in 0 until attempts) {
            try {
                val resp = http.newCall(req).execute()
                if (resp.code == 429 || resp.code == 503) {
                    val wait = (resp.header("retry-after")?.toLongOrNull() ?: (2L shl i)) * 1000
                    resp.close()
                    Thread.sleep(wait.coerceAtMost(30_000))
                    last = ApiException(resp.code, "Сервис занят (${resp.code})", "Сервис перегружен")
                    continue
                }
                return resp
            } catch (e: java.io.IOException) {
                last = e
                Thread.sleep((1000L shl i).coerceAtMost(8000))
            }
        }
        throw last as? ApiException ?: ApiException(0, "Сеть: ${last?.message}", "Нет связи с DeepSeek (${last?.message})")
    }

    private fun errorFor(code: Int, body: String): ApiException {
        val detail = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (_: Exception) {
            body.take(200)
        }
        val friendly = when (code) {
            401 -> "Неверный ключ DeepSeek"
            402 -> "Недостаточно средств на счёте DeepSeek"
            403 -> "Доступ к API запрещён"
            413 -> "Файл слишком большой"
            429 -> "Слишком много запросов, подождите"
            503, 504 -> "Сервис распознавания перегружен"
            else -> "Ошибка API ($code): $detail"
        }
        return ApiException(code, "$code: $detail", friendly)
    }
}
