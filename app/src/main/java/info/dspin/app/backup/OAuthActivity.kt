package info.dspin.app.backup

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import info.dspin.app.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Принимает возврат от Яндекс ID после входа.
 *
 * Яндекс перенаправляет на aipin://oauth?code=... — этот экран ловит адрес,
 * забирает код и меняет его на токен. Пользователь видит только короткое сообщение,
 * после чего экран закрывается.
 */
class OAuthActivity : android.app.Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data: Uri = intent?.data ?: run {
            finish()
            return
        }
        val code = data.getQueryParameter("code")
        val error = data.getQueryParameter("error")
        if (code.isNullOrBlank()) {
            val msg = error_description(data) ?: error ?: "Вход отменён"
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val verifier = data.getQueryParameter("code_verifier")
            ?: getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_VERIFIER, null)
        if (verifier.isNullOrBlank()) {
            Toast.makeText(this, "Не найден ключ проверки — начните вход заново", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        Toast.makeText(this, "Получаю токен Яндекс.Диска…", Toast.LENGTH_SHORT).show()
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            val clientId = YandexOauth.CLIENT_ID
            val result = YandexOauth2.exchangeCode(clientId, code, verifier, this@OAuthActivity)
            result.onSuccess { token ->
                // Сохраняем токен и логин владельца.
                val settings = info.dspin.app.data.Settings(applicationContext)
                settings.yandexToken = token
                val login = runCatching {
                    info.dspin.app.backup.YandexDisk(token).userLogin()
                }.getOrDefault("")
                settings.yandexLogin = login
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_VERIFIER).apply()
                Toast.makeText(
                    this@OAuthActivity,
                    if (login.isNotBlank()) "Яндекс.Диск подключён: $login" else "Яндекс.Диск подключён",
                    Toast.LENGTH_LONG,
                ).show()
            }.onFailure { e ->
                Toast.makeText(this@OAuthActivity, "Ошибка входа: ${e.message}", Toast.LENGTH_LONG).show()
            }
            // Возвращаемся в приложение.
            startActivity(
                Intent(this@OAuthActivity, Class.forName("info.dspin.app.ui.MainActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
            finish()
        }
    }

    private fun error_description(uri: Uri): String? = uri.getQueryParameter("error_description")

    companion object {
        const val PREFS = "yandex_oauth"
        const val KEY_VERIFIER = "code_verifier"

        /** Сохранить verifier перед открытием браузера. */
        fun rememberVerifier(context: android.content.Context, verifier: String) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putString(KEY_VERIFIER, verifier).apply()
        }
    }
}
