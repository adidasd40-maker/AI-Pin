package info.dspin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * Нижняя навигация главного экрана.
 *
 * Раньше все разделы были рядом серых иконок без подписей — непонятно, что где.
 * Теперь:
 *  - три главных раздела внизу с подписями: Память, Поиск, Напоминания;
 *  - редкие (расписание, голоса, настройки) — в меню «ещё»;
 *  - Чаты остались отдельной большой кнопкой в самом теле экрана.
 */
@Composable
fun HomeBottomBar(
    remindersCount: Int,
    scheduleEnabled: Boolean,
    selfVoiceSet: Boolean,
    onMemory: () -> Unit,
    onSearch: () -> Unit,
    onReminders: () -> Unit,
    onSchedule: () -> Unit,
    onVoices: () -> Unit,
    onSettings: () -> Unit,
    onClear: () -> Unit,
    onBackup: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(surface)
            .navigationBarsPadding()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BottomTab(Icons.Filled.Psychology, "Память", false, Modifier.weight(1f), onMemory)
        BottomTab(Icons.Filled.Search, "Поиск", false, Modifier.weight(1f), onSearch)
        BottomTab(Icons.Filled.Notifications, "Напомнить", remindersCount > 0, Modifier.weight(1f), onReminders, badge = remindersCount)
        Box(Modifier.weight(1f)) {
            BottomTab(Icons.Filled.MoreVert, "Ещё", false, Modifier.fillMaxWidth(), { menu = true })
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Расписание записи" + if (scheduleEnabled) " · включено" else "") },
                    leadingIcon = { Icon(Icons.Filled.CalendarMonth, null, tint = if (scheduleEnabled) accentSoft else textDim) },
                    onClick = { menu = false; onSchedule() },
                )
                DropdownMenuItem(
                    text = { Text("Голоса людей" + if (!selfVoiceSet) " · добавьте свой" else "") },
                    leadingIcon = { Icon(Icons.Filled.RecordVoiceOver, null, tint = if (selfVoiceSet) textDim else warn) },
                    onClick = { menu = false; onVoices() },
                )
                DropdownMenuItem(
                    text = { Text("Резервная копия") },
                    leadingIcon = { Icon(Icons.Filled.Cloud, null, tint = accentSoft) },
                    onClick = { menu = false; onBackup() },
                )
                DropdownMenuItem(
                    text = { Text("Очистить все записи") },
                    leadingIcon = { Icon(Icons.Filled.DeleteSweep, null, tint = rec) },
                    onClick = { menu = false; onClear() },
                )
                DropdownMenuItem(
                    text = { Text("Настройки") },
                    leadingIcon = { Icon(Icons.Filled.Settings, null, tint = textDim) },
                    onClick = { menu = false; onSettings() },
                )
            }
        }
    }
}

@Composable
private fun BottomTab(
    icon: ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    badge: Int = 0,
) {
    val color = if (active) accentSoft else textDim
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Icon(icon, label, tint = color, modifier = Modifier.size(24.dp))
            if (badge > 0) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(start = 16.dp)
                        .clip(RoundedCornerShape(50))
                        .background(rec)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        if (badge > 99) "99+" else badge.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = androidx.compose.ui.graphics.Color.White,
                    )
                }
            }
        }
        Spacer(Modifier.size(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
    }
}
