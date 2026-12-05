package info.dspin.app.backup

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Яндекс.Диск через REST API.
 *
 * Как подключиться (три способа, как в инструкции Яндекса):
 *  1. «Войти через Яндекс» — открывается страница oauth.yandex.ru в браузере, после входа
 *     Яндекс возвращает токен по ссылке aipin://oauth. Её ловит AndroidManifest.
 *  2. «По коду» — пользователь вводит код с oauth.yandex.ru/verification_code,
 *     приложение меняет его на токен.
 *  3. «Токен» — пользователь уже получил токен сам.
 *
 * Все действия — на своей папке приложения в Диске: app:/AI Пин/
 */
class YandexDisk(private val token: String) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .callTimeout(300, TimeUnit.SECONDS)
        .build()

    private val api = "https://cloud-api.yandex.net/v1/disk"

    /** Папка приложения на Диске. */
    val folder = "app:/AI Пин"

    /** Причина последней неудачи — показывается на экране «Резерв». */
    @Volatile
    var lastError: String = ""
        private set

    fun hasToken() = token.isNotBlank()

    private fun auth(request: Request.Builder): Request.Builder =
        request.header("Authorization", "OAuth $token")

    /** Логин владельца диска — показываем «подключено как …». */
    suspend fun userLogin(): String = withContext(Dispatchers.IO) {
        val req = auth(Request.Builder().url("https://login.yandex.ru/info?format=json")).build()
        client.newCall(req).execute().use { r ->
            val body = r.body?.string() ?: ""
            if (!r.isSuccessful) return@withContext ""
            runCatching { JSONObject(body).optString("login") }.getOrDefault("")
        }
    }

    /** Свободное и занятое место — предупреждаем, если места не хватает. */
    suspend fun space(): Pair<Long, Long>? = withContext(Dispatchers.IO) {
        runCatching {
            val req = auth(Request.Builder().url("$api?fields=total_space,used_space")).build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                val j = JSONObject(r.body?.string() ?: "{}")
                val total = j.optLong("total_space", 0L)
                val used = j.optLong("used_space", 0L)
                total to used
            }
        }.getOrNull()
    }

    private fun ensureFolder() {
        // ВАЖНО: создание папки — PUT без тела запроса. Если отправить JSON,
        // Яндекс отвечает 415 Unsupported Media Type, и загрузка не начинается.
        val empty = "".toRequestBody(null)
        val req = auth(
            Request.Builder()
                .url("$api/resources?path=" + enc(folder))
                .put(empty),
        ).build()
        client.newCall(req).execute().use { r ->
            // 201 — создана, 409 — уже существует. Оба варианта нормальны.
            if (!r.isSuccessful && r.code != 409) {
                throw IllegalStateException("Не удалось создать папку на Диске: HTTP ${r.code}")
            }
        }
    }

    /**
     * Загрузить файл. Яндекс просит двухшаговый протокол: получить ссылку на загрузку,
     * затем PUT по ней.
     */
    suspend fun upload(file: File, onProgress: (Float) -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        try {
            ensureFolder()
            val remote = "$folder/${file.name}"
            val linkReq = auth(
                Request.Builder().url("$api/resources/upload?overwrite=true&path=" + enc(remote)),
            ).build()
            val href = client.newCall(linkReq).execute().use { r ->
                val text = r.body?.string() ?: ""
                if (!r.isSuccessful) {
                    lastError = "ссылка на загрузку: HTTP ${r.code} ${text.take(160)}"
                    return@withContext false
                }
                JSONObject(text).optString("href")
            }
            if (href.isBlank()) return@withContext false

            val put = Request.Builder()
                .url(href)
                .put(ProgressBody(file, onProgress))
                .build()
            // На саму загрузку OAuth-заголовок не нужен: ссылка уже подписана.
            client.newCall(put).execute().use { r ->
                if (!r.isSuccessful) lastError = "загрузка файла: HTTP ${r.code}"
                r.isSuccessful
            }
        } catch (t: Exception) {
            lastError = t.message ?: t.javaClass.simpleName
            false
        }
    }

    /** Список копий в папке приложения на Диске. */
    suspend fun list(): List<CloudBackup> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$api/resources?path=" + enc(folder) + "&limit=100&sort=-modified&embedded=items"
            val req = auth(Request.Builder().url(url)).build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@runCatching emptyList<CloudBackup>()
                val j = JSONObject(r.body?.string() ?: "{}")
                val items = j.optJSONArray("items") ?: return@runCatching emptyList<CloudBackup>()
                val out = ArrayList<CloudBackup>()
                for (i in 0 until items.length()) {
                    val o = items.getJSONObject(i)
                    val name = o.optString("name")
                    if (!name.endsWith(".aipinbak")) continue
                    out.add(
                        CloudBackup(
                            name = name,
                            modified = parseDate(o.optString("modified")),
                            size = o.optLong("size", 0L),
                        ),
                    )
                }
                out
            }
        }.getOrDefault(emptyList())
    }

    /** Скачать копию себе во временную папку. */
    suspend fun download(remoteName: String): File? = withContext(Dispatchers.IO) {
        try {
            val path = "$folder/$remoteName"
            val req = auth(Request.Builder().url("$api/resources/download?path=" + enc(path))).build()
            val href = client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                JSONObject(r.body?.string() ?: "{}").optString("href")
            }
            if (href.isBlank()) return@withContext null
            val out = File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp", remoteName)
            val dl = Request.Builder().url(href).get().build()
            client.newCall(dl).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                r.body?.byteStream()?.use { input -> out.outputStream().use { input.copyTo(it) } }
            }
            out
        } catch (_: Exception) {
            null
        }
    }

    /** Удалить копию с Диска. */
    suspend fun delete(remoteName: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val path = "$folder/$remoteName"
            val req = auth(Request.Builder().url("$api/resources?path=" + enc(path)).delete()).build()
            client.newCall(req).execute().use { r -> r.isSuccessful }
        }.getOrDefault(false)
    }

    private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    private fun parseDate(s: String): Long = runCatching {
        java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli()
    }.getOrDefault(0L)
}

/** Тело запроса с прогрессом загрузки — чтобы показывать полосу на экране. */
private class ProgressBody(
    private val file: File,
    private val onProgress: (Float) -> Unit,
) : okhttp3.RequestBody() {

    override fun contentType() = "application/octet-stream".toMediaType()

    override fun contentLength(): Long = file.length()

    override fun writeTo(sink: okio.BufferedSink) {
        val total = file.length().coerceAtLeast(1L)
        var written = 0L
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                sink.write(buf, 0, n)
                written += n
                onProgress((written.toFloat() / total).coerceIn(0f, 1f))
            }
        }
        sink.flush()
    }
}
