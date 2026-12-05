package info.dspin.app.backup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import info.dspin.app.App
import info.dspin.app.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Триггеры автоматической синхронизации:
 *  - сработал будильник (расписание);
 *  - появилась сеть / подключились к Wi-Fi;
 *  - приложение запустилось.
 *
 * Сама синхронизация выполняется в фоне: собираем архив и отправляем на Диск.
 */
class SyncReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != ACTION_SYNC_ALARM && action != ACTION_NETWORK) return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runSync(context, app)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun runSync(context: Context, app: Context) {
        val settings = Settings(context)
        if (settings.yandexToken.isBlank()) return
        val decision = SyncScheduler.check(context, settings)
        if (!decision.allowed) {
            if (decision.retryInMinutes > 0) SyncScheduler.scheduleWake(context, decision.retryInMinutes)
            return
        }
        val code = settings.recoveryCode.ifBlank { BackupManager.newCode().also { settings.recoveryCode = it } }
        val file = runCatching {
            BackupManager.createArchive(context, code, settings.backupWithAudio)
        }.getOrNull() ?: return
        val ok = runCatching { YandexDisk(settings.yandexToken).upload(file) { } }.getOrDefault(false)
        file.delete()
        if (ok) settings.lastBackupAt = System.currentTimeMillis()
        // Планируем следующий запуск.
        SyncScheduler.reschedule(context)
    }

    companion object {
        const val ACTION_SYNC_ALARM = "info.dspin.app.SYNC_ALARM"
        const val ACTION_NETWORK = "info.dspin.app.SYNC_NETWORK"
    }
}

/** Реагирует на появление сети: если ждали Wi-Fi — сразу копируем. */
class NetworkWatcher : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) {
        // Ничего не делаем: сеть зарегистрирована в App при старте.
    }
}
