package info.dspin.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Защита секретов (ключ DeepSeek, токен Яндекс.Диска) через Android Keystore.
 *
 * Проблема обычного SharedPreferences: содержимое лежит открытым текстом в файле
 * приложения. Приложения изолированы, но при получении доступа к данным
 * (root, резервная копия, отладка) секреты можно прочитать.
 *
 * Решение: ключ шифрования создаётся в Android Keystore — он не покидает
 * защищённое хранилище устройства, прочитать его нельзя даже с root.
 * В SharedPreferences пишется только зашифрованная строка (AES/GCM).
 */
object SecureStore {

    private const val KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "aipin_secrets_v1"
    private const val PREFIX = "enc:"

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        // Ключа ещё нет — создаём. AES-256, режим GCM (аутентифицированное шифрование).
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    /** Зашифровать. Возвращает строку вида `enc:<base64(iv+data)>`. */
    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val iv = cipher.iv
            val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val packed = ByteArray(iv.size + data.size)
            System.arraycopy(iv, 0, packed, 0, iv.size)
            System.arraycopy(data, 0, packed, iv.size, data.size)
            PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP)
        }.getOrElse {
            // Если Keystore недоступен, НЕ пишем открытым текстом — лучше пусто,
            // чем секрет в открытом виде.
            ""
        }
    }

    /** Расшифровать. Если строка не зашифрована (старый формат) — вернуть как есть. */
    fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        if (!stored.startsWith(PREFIX)) return stored // старые данные до шифрования
        return runCatching {
            val packed = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            if (packed.size <= 12) return ""
            val iv = packed.copyOfRange(0, 12)
            val data = packed.copyOfRange(12, packed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        }.getOrElse { "" }
    }
}
