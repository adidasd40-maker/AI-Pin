package info.dspin.app.backup

import android.content.Context
import info.dspin.app.data.AppDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.File
import java.security.SecureRandom

/**
 * Резервная копия: что именно сохраняем и как.
 *
 * В архив входит то, без чего телефон не восстановить:
 *  - база данных (разговоры, расшифровки, память, голоса, напоминания);
 *  - записанные аудиофрагменты.
 *
 * Офлайн-модель (сотни мегабайт) НЕ входит: её проще скачать заново,
 * а копия должна оставаться компактной для облака.
 *
 * Архив шифруется паролем (AES-256). Пароль — «код восстановления»,
 * который пользователь хранит отдельно: без него копию не открыть.
 */
object BackupManager {

    private const val CODE_PREFIX = "AIPIN"

    data class Contents(
        val segments: Int,
        val meetings: Int,
        val speakers: Int,
        val memories: Int,
        val reminders: Int,
        val audioFiles: Int,
        val audioBytes: Long,
    ) {
        /** Короткая сводка для экрана и имени файла. */
        fun summary(): String =
            "разговоров: $meetings · реплик: $segments · голосов: $speakers · памяти: $memories"
    }

    /** Что сейчас есть в приложении — показывается на экране «Резерв». */
    suspend fun contents(context: Context): Contents = withContext(Dispatchers.IO) {
        val db = AppDb.get(context)
        val audio = File(context.filesDir, "audio").listFiles()?.filter { it.isFile } ?: emptyList()
        Contents(
            segments = queryInt(db, "SELECT COUNT(*) FROM segments"),
            meetings = queryInt(db, "SELECT COUNT(*) FROM meetings"),
            speakers = queryInt(db, "SELECT COUNT(*) FROM speakers"),
            memories = queryInt(db, "SELECT COUNT(*) FROM memory_items"),
            reminders = queryInt(db, "SELECT COUNT(*) FROM reminders"),
            audioFiles = audio.size,
            audioBytes = audio.sumOf { it.length() },
        )
    }

    private fun queryInt(db: AppDb, sql: String): Int = runCatching {
        db.query(sql, null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
    }.getOrDefault(0)

    /**
     * Код восстановления вида AIPIN-XXXX-XXXX-XXXX-XXXX.
     * Алфавит без похожих символов (0/O, 1/I), чтобы не перепутать при вводе с бумаги.
     */
    fun newCode(): String {
        val alphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
        val rnd = SecureRandom()
        val groups = (0 until 4).map { (0 until 4).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("") }
        return "$CODE_PREFIX-" + groups.joinToString("-")
    }

    fun normalizeCode(raw: String): String = raw.trim().uppercase().replace(" ", "")

    fun looksLikeCode(raw: String): Boolean {
        val c = normalizeCode(raw)
        return c.startsWith("$CODE_PREFIX-") && c.length >= 20
    }

    private fun zipParams(entry: String? = null): ZipParameters = ZipParameters().apply {
        compressionLevel = CompressionLevel.NORMAL
        isEncryptFiles = true
        encryptionMethod = EncryptionMethod.AES
        aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
        if (entry != null) fileNameInZip = entry
    }

    /**
     * Собрать архив и вернуть файл во временной папке.
     * [withAudio] выключено — копия только текста (быстро и мало весит).
     */
    suspend fun createArchive(context: Context, password: String, withAudio: Boolean = true): File =
        withContext(Dispatchers.IO) {
            val work = File(context.cacheDir, "backup_work").apply { mkdirs() }
            work.listFiles()?.forEach { it.deleteRecursively() }

            // 1. Снимок базы. Копируем через механизм SQLite, чтобы не получить битый файл
            //    при активной записи.
            val db = AppDb.get(context)
            val dbFile = context.getDatabasePath("dspin.db")
            if (dbFile.exists()) {
                // Пауза записи: копия должна быть целостной.
                runCatching { db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").close() }
                dbFile.copyTo(File(work, "dspin.db"), overwrite = true)
            }

            // 2. Метаданные — по ним узнаём версию и время копии.
            File(work, "info.txt").writeText(
                "app=AI Пин\nversion=${info.dspin.app.BuildConfig.VERSION_LABEL}\n" +
                    "created=${System.currentTimeMillis()}\naudio=$withAudio\n",
                Charsets.UTF_8,
            )

            // Имя с секундами: две копии в одну минуту не должны перезаписывать друг друга.
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.US).format(java.util.Date())
            val out = File(context.cacheDir, "aipin-backup-$stamp.aipinbak")
            if (out.exists()) out.delete()

            ZipFile(out, password.toCharArray()).use { zip ->
                work.listFiles()?.filter { it.isFile }?.forEach { zip.addFile(it, zipParams()) }
                if (withAudio) {
                    File(context.filesDir, "audio").listFiles()?.filter { it.isFile }?.forEach { f ->
                        runCatching { zip.addFile(f, zipParams("audio/${f.name}")) }
                    }
                }
            }
            work.deleteRecursively()
            out
        }

    /**
     * Восстановить данные из архива — ПОЛНАЯ ЗАМЕНА текущих данных.
     *
     * Параметр [merge] оставлен для совместимости, но фактического слияния нет:
     * раньше комментарий обещал объединение, а код всё равно не сливал базу —
     * это вводило в заблуждение. Теперь поведение одно и понятное: данные
     * заменяются содержимым архива, старые аудиофайлы удаляются.
     *
     * Возвращает число разговоров в базе после восстановления.
     */
    @Suppress("UNUSED_PARAMETER")
    suspend fun restore(context: Context, archive: File, password: String, merge: Boolean): Int =
        withContext(Dispatchers.IO) {
            val work = File(context.cacheDir, "restore_work").apply { mkdirs() }
            work.listFiles()?.forEach { it.deleteRecursively() }

            val zip = ZipFile(archive, password.toCharArray())
            try {
                // Неверный код zip4j отдаёт как исключение при распаковке.
                zip.extractAll(work.absolutePath)
            } catch (t: Throwable) {
                runCatching { zip.close() }
                throw IllegalArgumentException("Код восстановления не подходит к этой копии")
            }
            zip.close()

            val dbSrc = File(work, "dspin.db")
            if (!dbSrc.exists()) throw IllegalStateException("В архиве нет базы данных")

            val dbFile = context.getDatabasePath("dspin.db")
            // Закрываем текущую базу, иначе подмена файла на Android невозможна.
            runCatching { AppDb.get(context).close() }
            AppDb.forget()

            // Всегда полная замена: закрыли базу, убрали журналы, подставили файл.
            dbFile.parentFile?.mkdirs()
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
            dbSrc.copyTo(dbFile, overwrite = true)

            File(work, "audio").takeIf { it.exists() }?.let { audioSrc ->
                val audioDst = File(context.filesDir, "audio").apply { mkdirs() }
                // В архиве — ровно те файлы, что нужны восстановленной базе.
                // Старые удаляем, иначе база и папка аудио расходятся:
                // в базе нет записи, а файл занимает место и путает поиск.
                val keep = audioSrc.listFiles()?.map { it.name }?.toSet() ?: emptySet()
                audioDst.listFiles()?.forEach { old ->
                    if (old.isFile && old.name !in keep) runCatching { old.delete() }
                }
                audioSrc.listFiles()?.forEach { f ->
                    runCatching { f.copyTo(File(audioDst, f.name), overwrite = true) }
                }
            }
            work.deleteRecursively()

            runCatching {
                val db = AppDb.get(context)
                db.query("SELECT COUNT(*) FROM meetings", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            }.getOrDefault(0)
        }
}

/** Список копий, лежащих на Диске. */
data class CloudBackup(
    val name: String,
    val modified: Long,
    val size: Long,
) {
    fun label(): String {
        val d = java.text.SimpleDateFormat("d MMMM, HH:mm", java.util.Locale.forLanguageTag("ru"))
        return d.format(java.util.Date(modified))
    }

    fun sizeLabel(): String = when {
        size >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f МБ", size / 1024.0 / 1024.0)
        else -> "${size / 1024} КБ"
    }
}
