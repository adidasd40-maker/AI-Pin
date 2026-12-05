package info.dspin.app.backup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import info.dspin.app.R
import info.dspin.app.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Фоновая служба синхронизации с Яндекс.Диском.
 *
 * Зачем отдельная служба, а не goAsync() в получателе:
 * создание архива (упаковка базы и аудио + шифрование) занимает секунды и десятки
 * мегабайт памяти. Получатель широковещательных сообщений не защищён от завершения —
 * система могла убить процесс посреди работы, и копия не создавалась.
 * Foreground-служба живёт до конца операции и показывает уведомление.
 */
class SyncService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, notification("Готовлю копию…"))
        if (work?.isActive == true) return START_NOT_STICKY
        work = scope.launch {
            try {
                runSync()
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runSync() {
        val settings = Settings(applicationContext)
        if (settings.yandexToken.isBlank()) return

        val decision = SyncScheduler.check(applicationContext, settings)
        if (!decision.allowed) {
            if (decision.retryInMinutes > 0) {
                SyncScheduler.scheduleWake(applicationContext, decision.retryInMinutes)
            }
            return
        }

        updateNotification("Собираю архив…")
        val code = settings.recoveryCode.ifBlank {
            BackupManager.newCode().also { settings.recoveryCode = it }
        }
        val file = runCatching {
            BackupManager.createArchive(applicationContext, code, settings.backupWithAudio)
        }.getOrNull() ?: return

        updateNotification("Отправляю на Яндекс.Диск…")
        val ok = runCatching {
            YandexDisk(settings.yandexToken).upload(file) { }
        }.getOrDefault(false)

        // Файл удаляем ТОЛЬКО после успешной отправки: иначе копия потеряна и там, и здесь.
        if (ok) {
            file.delete()
            settings.lastBackupAt = System.currentTimeMillis()
            updateNotification("Копия сохранена на Яндекс.Диск")
        } else {
            android.util.Log.w("DSpin", "синхронизация не удалась, файл оставлен: ${file.name}")
            updateNotification("Не удалось отправить копию — попробую позже")
        }
        // Планируем следующий запуск.
        SyncScheduler.reschedule(applicationContext)
    }

    private fun channel(): String {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Синхронизация", NotificationManager.IMPORTANCE_LOW)
                        .apply { setShowBadge(false) },
                )
            }
        }
        return CHANNEL
    }

    private fun notification(text: String) =
        NotificationCompat.Builder(this, channel())
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle("AI Пин")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .build()

    private fun updateNotification(text: String) {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIF_ID, notification(text))
        }
    }

    companion object {
        private const val CHANNEL = "sync"
        private const val NOTIF_ID = 1002

        /** Запустить синхронизацию как службу (из приложения или получателя). */
        fun start(context: Context) {
            runCatching {
                androidx.core.content.ContextCompat.startForegroundService(
                    context,
                    Intent(context, SyncService::class.java),
                )
            }
        }
    }
}
