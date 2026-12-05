package info.dspin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.dspin.app.AppState
import info.dspin.app.data.DayUtil
import info.dspin.app.data.MemoryEntity
import info.dspin.app.data.MemoryKind

@Composable
fun MemoryScreen(vm: AppState, onBack: () -> Unit) {
    val memoryFlow: kotlinx.coroutines.flow.Flow<List<MemoryEntity>> = vm.memory()
    val all by memoryFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var filter by remember { mutableStateOf<String?>(null) }
    val list = all.filter { filter == null || it.kind == filter }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        BackRow("Память", onBack, action = {
            IconButton(onClick = { vm.flushMemory() }) {
                Icon(Icons.Outlined.Refresh, "Прогнать память сейчас", tint = textDim)
            }
        })
        LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
            item {
                // Фильтры в одну строку: уменьшенные отступы, без переносов внутри кнопки.
                // Если не влезают на узком экране — прокручиваются по горизонтали, но текст не рвётся.
                androidx.compose.foundation.lazy.LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    // «Все» — просто снимает фильтр, отдельная широкая кнопка не нужна.
                    items(4) { idx ->
                        val (k, t) = listOf(
                            MemoryKind.REQUEST.db to "Просьбы",
                            MemoryKind.PROMISE.db to "Обещания",
                            MemoryKind.TASK.db to "Задачи",
                            MemoryKind.FACT.db to "Факты",
                        )[idx]
                        FilterChip(
                            selected = filter == k,
                            onClick = { filter = if (filter == k) null else k },
                            // Минимальные внутренние отступы: все фильтры должны видеть сразу.
                            label = {
                                Text(
                                    t,
                                    maxLines = 1,
                                    softWrap = false,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(horizontal = 0.dp),
                                )
                            },
                            modifier = Modifier.height(30.dp),
                            shape = RoundedCornerShape(18.dp),
                            // Минимальные боковые отступы, чтобы все фильтры поместились в одну строку.
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                labelColor = textMain,
                                selectedContainerColor = accent,
                                selectedLabelColor = androidx.compose.ui.graphics.Color.White,
                                containerColor = surface,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            if (list.isEmpty()) {
                item {
                    EmptyHint({
                        Icon(Icons.Outlined.Psychology, null, tint = textDim, modifier = Modifier.size(40.dp))
                    }, "Память пока пуста", "Просьбы, обещания и факты появляются здесь после того, как Пин расшифрует разговоры.")
                }
            }
            val grouped = list.groupBy { it.day }
            grouped.forEach { (day, items) ->
                item(key = "d$day") {
                    Text(
                        DayUtil.dayLabel(day).replaceFirstChar { it.uppercase() },
                        style = MaterialTheme.typography.titleSmall,
                        color = textDim,
                        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
                    )
                }
                items(items, key = { it.id }) { m -> MemoryCard(m, onToggle = { vm.toggleMemory(m.id, !m.done) }, onDelete = { vm.deleteMemory(m.id) }) }
            }
        }
    }
}

@Composable
private fun ChipAll(selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.height(32.dp),
        shape = RoundedCornerShape(18.dp),
        label = { Text("Всё", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge) },
        colors = FilterChipDefaults.filterChipColors(
            labelColor = textMain,
            selectedContainerColor = accent,
            selectedLabelColor = androidx.compose.ui.graphics.Color.White,
            containerColor = surface,
        ),
    )
}

@Composable
private fun MemoryCard(m: MemoryEntity, onToggle: () -> Unit, onDelete: () -> Unit) {
    val (label, color) = when (MemoryKind.fromDb(m.kind)) {
        MemoryKind.REQUEST -> "просьба" to warn
        MemoryKind.PROMISE -> "обещание" to accentSoft
        MemoryKind.TASK -> "задача" to ok
        MemoryKind.IDEA -> "идея" to Color(0xFFC69CFF)
        MemoryKind.FACT -> "факт" to textDim
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(surface)
            .clickable(onClick = onToggle)
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        IconButton(onClick = onToggle, modifier = Modifier.size(28.dp)) {
            Icon(
                if (m.done) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                if (m.done) "Отметить невыполненным" else "Отметить выполненным",
                tint = if (m.done) ok else textDim,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                m.content,
                style = MaterialTheme.typography.bodyLarge,
                textDecoration = if (m.done) TextDecoration.LineThrough else null,
                color = if (m.done) textDim else textMain,
            )
            if (m.context.isNotBlank()) {
                Text(m.context, style = MaterialTheme.typography.bodySmall, color = textDim)
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(label, color)
                Spacer(Modifier.width(8.dp))
                Text(
                    DayUtil.time(m.refStart) + if (m.person.isNotBlank()) " · ${m.person}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = textDim,
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDelete) {
                    Text("Удалить", style = MaterialTheme.typography.bodySmall, color = accentSoft)
                }
            }
        }
    }
}
