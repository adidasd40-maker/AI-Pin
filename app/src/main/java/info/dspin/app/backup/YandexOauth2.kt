package info.dspin.app.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Авторизация Яндекс ID по официальной инструкции
 * (https://yandex.ru/dev/id/doc/ru/codes/code-url).
 *
 * Схема:
 *  1. Открываем страницу oauth.yandex.ru/authorize с response_type=code и PKCE.
 *  2. Пользователь разрешает доступ, Яндекс возвращает код на redirect_uri вида aipin://oauth.
 *  3. Приложение ловит этот адрес (см. OAuthActivity), забирает из URL параметр `code`.
 *  4. Меняет код на токен запросом POST oauth.yandex.ru/token с code_verifier.
 *
 * PKCE (S256) защищает: без code_verifier код бесполезен для посторонних.
 */
object YandexOauth2 {

    const val AUTHORIZE = "https://oauth.yandex.ru/authorize"
    const val TOKEN = "https://oauth.yandex.ru/token"

    /** Адрес возврата. Должен совпадать с Redirect URI в настройках приложения на oauth.yandex.ru. */
    const val REDIRECT = "aipin://oauth"

    /** Права: запись и чтение Диска. */
    const val SCOPE = "cloud_api:disk.write cloud_api:disk.read cloud_api:disk.info"

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Случайная строка для PKCE. */
    fun newVerifier(): String {
        val bytes = ByteArray(48)
        SecureRandom().nextBytes(bytes)
        return android.util.Base64.encodeToString(
            bytes,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP,
        )
    }

    /** Преобразование verifier → challenge методом S256. */
    fun challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return android.util.Base64.encodeToString(
            digest,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP,
        )
    }

    /** Стабильный идентификатор устройства: Яндекс привязывает к нему токен. */
    fun deviceId(context: Context): String {
        val prefs = context.getSharedPreferences("yandex_device", Context.MODE_PRIVATE)
        val saved = prefs.getString("device_id", null)
        if (saved != null) return saved
        val id = UUID.randomUUID().toString().replace("-", "").take(32)
        prefs.edit().putString("device_id", id).apply()
        return id
    }

    /** Ссылка, которую открываем в браузере. */
    fun authorizeUrl(clientId: String, verifier: String, context: Context): String {
        val sb = StringBuilder(AUTHORIZE)
        sb.append("?response_type=code")
        sb.append("&client_id=").append(enc(clientId))
        sb.append("&redirect_uri=").append(enc(REDIRECT))
        sb.append("&scope=").append(enc(SCOPE))
        sb.append("&device_id=").append(enc(deviceId(context)))
        sb.append("&device_name=").append(enc(android.os.Build.MODEL ?: "Android"))
        sb.append("&code_challenge=").append(enc(challenge(verifier)))
        sb.append("&code_challenge_method=S256")
        return sb.toString()
    }

    fun openAuthorize(context: Context, clientId: String, verifier: String) {
        val url = authorizeUrl(clientId, verifier, context)
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /**
     * Обмен кода на токен.
     * Возвращает (access_token, login) или null при неудаче; текст ошибки — во втором поле пары.
     */
    suspend fun exchangeCode(
        clientId: String,
        code: String,
        verifier: String,
        context: Context,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val body = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("client_id", clientId)
                .add("code_verifier", verifier)
                .add("device_id", deviceId(context))
                .add("device_name", android.os.Build.MODEL ?: "Android")
                .build()
            val req = Request.Builder().url(TOKEN).post(body).build()
            client.newCall(req).execute().use { r ->
                val text = r.body?.string() ?: ""
                if (!r.isSuccessful) {
                    val err = runCatching {
                        val j = JSONObject(text)
                        j.optString("error") + ": " + j.optString("error_description")
                    }.getOrDefault("HTTP ${r.code}")
                    return@withContext Result.failure(IllegalStateException(err))
                }
                val token = JSONObject(text).optString("access_token")
                if (token.isBlank()) return@withContext Result.failure(IllegalStateException("Пустой токен"))
                Result.success(token)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
}
