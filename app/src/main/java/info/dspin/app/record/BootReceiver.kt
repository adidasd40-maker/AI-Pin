package info.dspin.app.record

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import info.dspin.app.data.Settings

/**
 * Автостарт записи после перезагрузки (если пользователь включил «Автозапуск»)
 * и сразу после обновления приложения.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val settings = Settings(context)
        if (!settings.autoStart) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        runCatching { RecordingService.requestStart(context) }
    }
}
