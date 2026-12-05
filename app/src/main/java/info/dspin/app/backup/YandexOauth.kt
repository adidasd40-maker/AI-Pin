package info.dspin.app.backup

/**
 * Параметры OAuth приложения для Яндекс.Диска.
 *
 * CLIENT_ID — идентификатор приложения, зарегистрированного на oauth.yandex.ru.
 * Приложение AI Пин не публикуется в сторах, поэтому используем публичный клиент
 * с правами только на Диск (cloud_api:disk.write, cloud_api:disk.read).
 *
 * ВАЖНО: если владелец приложения сменит CLIENT_ID, авторизация потребует нового входа.
 * Второй способ (вставка токена вручную) работает всегда и не зависит от этого параметра.
 */
object YandexOauth {

    /** Идентификатор клиента для OAuth Яндекса. */
    const val CLIENT_ID = "2782830f460e4299906401f1410b3ee7"

    /** Куда Яндекс возвращает токен. */
    const val REDIRECT = "aipin://oauth"

    /** Страница, где вручную получают токен. */
    const val TOKEN_PAGE = "https://oauth.yandex.ru/"

    /** Заглушка не считается настоящим client_id: вход через Яндекс не заработает. */
    fun isConfigured(): Boolean = CLIENT_ID.length >= 20 && !CLIENT_ID.startsWith("a1b2c3d4")
}
