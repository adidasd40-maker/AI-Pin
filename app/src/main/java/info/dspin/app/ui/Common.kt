package info.dspin.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Карточка-раздел. Все дочерние надписи получают светлый цвет из [androidx.compose.material3.LocalContentColor],
 * поэтому текст внутри карточки не может оказаться чёрным на тёмном фоне.
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(surface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Внутри карточки цвет текста по умолчанию светлый — «чёрное на чёрном» невозможно.
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides LocalPalette.current.textMain,
        ) {
            if (title != null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = textMain)
                    Spacer(Modifier.weight(1f))
                    action?.invoke()
                }
            }
            content()
        }
    }
}

/** Заголовок-текст внутри карточки (гарантированно светлый). */
@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = textMain)
}

@Composable
fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = textDim)
}

@Composable
fun BodyText(text: String, muted: Boolean = false) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = if (muted) textDim else textMain)
}

@Composable
fun Pill(text: String, color: Color = accentSoft, bgColor: Color = Color(0x1FFFFFFF)) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun Dot(color: Color, size: Int = 8) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(color))
}

/** Пульсирующая кнопка записи. */
@Composable
fun RecordDot(level: Float, active: Boolean, manual: Boolean, size: Int = 28) {
    // Никакой анимации: точка всегда одного размера и не пульсирует.
    // Иначе она «дышит» и толкает соседний текст — он начинает скакать.
    val c = when {
        manual -> warn
        active -> rec
        else -> textDim
    }
    Box(contentAlignment = Alignment.Center) {
        if (active || manual) {
            // Статичное кольцо вокруг точки вместо пульсации.
            Box(
                Modifier
                    .size((size * 1.55f).dp)
                    .clip(CircleShape)
                    .background(c.copy(alpha = 0.18f)),
            )
        }
        Box(Modifier.size(size.dp).clip(CircleShape).background(c))
    }
}

@Composable
fun BackRow(title: String, onBack: () -> Unit, action: (@Composable () -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = textMain)
        }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = textMain,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (action != null) action()
        Spacer(Modifier.width(8.dp))
    }
}

@Composable
fun ProgressLine(progress: Float, color: Color = accent) {
    LinearProgressIndicator(
        progress = { progress.coerceIn(0f, 1f) },
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(50)),
        color = color,
        trackColor = surface2,
    )
}

@Composable
fun EmptyHint(icon: @Composable () -> Unit, title: String, text: String) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        icon()
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = textMain)
        Spacer(Modifier.height(6.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = textDim, textAlign = TextAlign.Center)
    }
}

/** Кнопка, которая не растягивается и не тонет в тёмном фоне. */
@Composable
fun SmallTonalButton(
    text: String,
    enabled: Boolean = true,
    icon: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = surface3,
            contentColor = textMain,
            disabledContainerColor = surface2,
            disabledContentColor = textDim,
        ),
    ) {
        if (icon != null) {
            icon()
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
        )
    }
}

/** Поле ввода с принудительными контрастными цветами. */
@Composable
fun DarkField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    placeholder: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label, color = textDim) },
        placeholder = if (placeholder != null) ({ Text(placeholder, color = textDim) }) else null,
        singleLine = singleLine,
        visualTransformation = visualTransformation,
        trailingIcon = trailing,
        textStyle = textStyle.copy(color = textMain),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = textMain,
            unfocusedTextColor = textMain,
            focusedContainerColor = surface2,
            unfocusedContainerColor = surface2,
            focusedBorderColor = accent,
            unfocusedBorderColor = line,
            cursorColor = accentSoft,
            focusedLabelColor = accentSoft,
            unfocusedLabelColor = textDim,
        ),
    )
}

fun openSystem(context: Context, action: String, data: Uri? = null) {
    runCatching {
        val i = Intent(action).apply { if (data != null) this.data = data }
        context.startActivity(i)
    }
}

fun openBatterySettings(context: Context) {
    openSystem(context, Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
}

fun openAppSettings(context: Context) {
    openSystem(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
}

/** Живая "волна" уровня звука. */
@Composable
fun LevelBars(
    level: Float,
    active: Boolean,
    bars: Int = 14,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
) {
    // Высота полос ограничена: на громкой речи строка не раздувается и карточка не «скачет».
    val lvl = ((level + 60f) / 60f).coerceIn(0f, 0.7f)
    // Полосы распределены по всей доступной ширине и выровнены по центру «окошка».
    Row(
        modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(bars) { i ->
            val k = 0.35f + 0.65f * ket(i, bars)
            // Максимум ~18 dp: даже на громкой речи полоса не выходит за «окошко» 34 dp.
            val h = if (active) (3 + lvl * 14 * k) else 3 + 2 * k
            Box(
                Modifier
                    .width(3.dp)
                    .height(h.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (active) color else line),
            )
        }
    }
}

private fun ket(i: Int, n: Int): Float {
    val x = (i - n / 2f) / (n / 2f)
    return (1f - x * x).coerceIn(0.1f, 1f)
}

/** Строка-переключатель. */
@Composable
fun SwitchRow(title: String, checked: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = textMain)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = textDim)
        }
        androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = androidx.compose.material3.SwitchDefaults.colors(
                checkedThumbColor = accent,
                checkedTrackColor = surface3,
                checkedBorderColor = accent,
                checkedIconColor = Color.White,
                uncheckedThumbColor = textDim,
                uncheckedTrackColor = surface3,
                uncheckedBorderColor = line,
            ),
        )
    }
}
