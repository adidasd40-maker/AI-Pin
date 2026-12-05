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

        // goAsync() не превращает получатель в службу: система может убить процесс
        // посреди создания архива (оно занимает секунды и десятки мегабайт).
        // Поэтому запускаем обычную foreground-службу — её Android не прибьёт,
        // пока она сама не завершится.
        val app = context.applicationContext
        runCatching {
            androidx.core.content.ContextCompat.startForegroundService(
                app,
                Intent(app, SyncService::class.java).setAction(action),
            )
        }.onFailure {
            android.util.Log.w("DSpin", "не удалось запустить службу синхронизации: " + it.message)
        }
    }


    companion object {
        const val ACTION_SYNC_ALARM = "info.dspin.app.SYNC_ALARM"
        const val ACTION_NETWORK = "info.dspin.app.SYNC_NETWORK"
    }
}

