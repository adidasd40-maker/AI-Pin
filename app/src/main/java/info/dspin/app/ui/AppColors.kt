package info.dspin.app.ui

import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Единый набор цветов для текста и кнопок.
 *
 * Проблема, которую это решает: если у Text перед селектором стоит префикс @Composable
 * или `.let {}`, цвет перестаёт браться из контейнера (Button/Dialog) и наследуется чёрный —
 * получается «чёрное на чёрном». Здесь цвета задаются явно и одинаково на всех экранах.
 */
object AppColors {
    /** Синяя заливка, белый текст (главное действие). */
    @Composable
    fun primaryButton(): ButtonColors =
        ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White)

    /** Тёмная заливка, светлый текст (второстепенное действие). */
    @Composable
    fun tonalButton(): ButtonColors = ButtonDefaults.buttonColors(
        containerColor = surface3,
        contentColor = textMain,
        disabledContainerColor = surface2,
        disabledContentColor = textDim,
    )

    /** Заливка для «опасного» действия. */
    @Composable
    fun dangerButton(): ButtonColors =
        ButtonDefaults.buttonColors(containerColor = rec, contentColor = Color.White)

    /** Текстовые кнопки внутри карточек: всегда светлый текст. */
    @Composable
    fun link(): Color = accentSoft
}
