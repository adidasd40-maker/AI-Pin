package info.dspin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.dspin.app.AppState
import info.dspin.app.data.DayUtil
import info.dspin.app.data.ReminderEntity

/**
 * Напоминания: что вы просили «Пина» напомнить.
 * Создаются голосом: «Пин, напомни в 18:29 купить молоко».
 */
@Composable
fun RemindersScreen(vm: AppState, onBack: () -> Unit) {
    val all by vm.reminders().collectAsStateWithLifecycle(initialValue = emptyList())
    val active = all.filter { !it.done }
    val done = all.filter { it.done }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { BackRow("Напоминания", onBack) }
        item {
            SectionCard(title = "Как сказать") {
                Hint("Скажите вслух: «Пин, напомни в 18:29 купить молоко». Уведомление придёт за полчаса.")
                Hint("Или на дату: «Пин, напомни 15 марта в 16:37 поздравить друга».")
                Hint("Заранее можно указать: «за полчаса», «за 2 часа», «за день».")
            }
        }
        if (active.isEmpty() && done.isEmpty()) {
            item {
                SectionCard { Text("Пока ничего не просили напомнить.", style = MaterialTheme.typography.bodyMedium, color = textDim) }
            }
        }
        if (active.isNotEmpty()) {
            item { SectionTitle("Скоро") }
            items(active, key = { "a${it.id}" }) { r -> ReminderRow(r) { vm.setReminderDone(r.id, true) } }
        }
        if (done.isNotEmpty()) {
            item { SectionTitle("Выполненные") }
            items(done, key = { "d${it.id}" }) { r -> ReminderRow(r) { vm.setReminderDone(r.id, false) } }
        }
    }
}

@Composable
private fun ReminderRow(r: ReminderEntity, onToggle: () -> Unit) {
    val due = "${DayUtil.dayLabel(DayUtil.startOfDay(r.dueAt))}, ${DayUtil.time(r.dueAt)}"
    val now = System.currentTimeMillis()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(surface)
            .clickable(onClick = onToggle)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onToggle, modifier = Modifier.size(28.dp)) {
            Icon(
                if (r.done) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                if (r.done) "Отметить невыполненным" else "Отметить выполненным",
                tint = if (r.done) ok else textDim,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                r.text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (r.done) textDim else textMain,
                textDecoration = if (r.done) TextDecoration.LineThrough else null,
            )
            Text(
                when {
                    r.done -> "было на $due"
                    r.dueAt < now -> "просрочено: $due"
                    else -> "$due" + if (r.leadMinutes > 0) " · напомню за ${r.leadMinutes} мин" else ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (!r.done && r.dueAt < now) warn else textDim,
            )
        }
    }
}
