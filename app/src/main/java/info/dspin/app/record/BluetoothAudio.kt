package info.dspin.app.record

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Работа с микрофоном Bluetooth-наушников.
 *
 * Почему не «просто взять микрофон в наушниках»: Android отдаёт звук микрофона
 * Bluetooth только через канал SCO (профиль гарнитуры), и открывается он при записи
 * с источником VOICE_COMMUNICATION. Источник MIC этот канал не включает.
 */
object BluetoothAudio {

    data class Headset(val name: String, val address: String?)

    /** Подключены ли Bluetooth-наушники с микрофоном. */
    fun connectedHeadset(context: Context): Headset? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val bt = am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { isBluetooth(it) }
                ?: return@runCatching null
            val name = bt.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth-наушники"
            Headset(name, if (Build.VERSION.SDK_INT >= 28) bt.address else null)
        }.getOrNull()
    }

    private fun isBluetooth(d: AudioDeviceInfo): Boolean =
        d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || d.type == AudioDeviceInfo.TYPE_BLE_HEADSET

    /** Есть ли вообще подключённое Bluetooth-устройство ввода. */
    fun hasAnyBluetoothInput(context: Context): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.getDevices(AudioManager.GET_DEVICES_INPUTS).any { isBluetooth(it) }
        }.getOrDefault(false)
    }

    /** Пытаемся перевести звук в гарнитуру (для разговоров это делает система сама). */
    fun preferHeadset(context: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val headset = am.availableCommunicationDevices.firstOrNull { isBluetooth(it) } ?: return
            am.setCommunicationDevice(headset)
        }
    }

    fun clearPreferHeadset(context: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.clearCommunicationDevice()
        }
    }

    /** Короткое описание для интерфейса. */
    fun describe(context: Context, useBluetooth: Boolean): String {
        val headset = connectedHeadset(context)
        return when {
            !useBluetooth -> "Источник: микрофон телефона"
            headset != null -> "Источник: ${headset.name} (наушники подключены)"
            else -> "Наушники не подключены — пишем с телефона"
        }
    }
}
