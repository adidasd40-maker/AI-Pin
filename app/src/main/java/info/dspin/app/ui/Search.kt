package info.dspin.app.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.dspin.app.AppState
import info.dspin.app.data.DayUtil
import info.dspin.app.data.SegmentEntity
import java.io.File

private val EXAMPLES = listOf(
    "3 декабря с 13:43 до 14:00",
    "вчера",
    "картошка",
    "3 дня назад",
    "14:30",
    "такси",
)

/**
 * Поиск по записям: по словам («картошка») и по дате/времени
 * («3 декабря с 13:43 до 14:00» — покажем именно этот кусок разговора).
 */
@Composable
fun SearchScreen(vm: AppState, onBack: () -> Unit, onOpenMeeting: (Long) -> Unit, onOpenChat: () -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val result by vm.search.collectAsStateWithLifecycle()

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        BackRow("Поиск по записям", onBack)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            DarkField(
                value = query,
                onValueChange = {
                    query = it
                    vm.searchUi(it)
                },
                label = "Слова, дата или время",
                placeholder = "3 декабря с 13:43 до 14:00",
                modifier = Modifier.weight(1f),
                trailing = {
                    IconButton(onClick = { vm.searchUi(query) }) {
                        Icon(Icons.Filled.Search, "Найти", tint = textDim)
                    }
                },
            )
        }
        LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(EXAMPLES) { e ->
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(surface)
                        .clickable {
                            query = e
                            vm.searchUi(e)
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) { Text(e, style = MaterialTheme.typography.bodySmall, color = textMain) }
            }
        }
        val r = result
        if (r == null) {
            Column(Modifier.padding(16.dp)) {
                Hint("Ищите по словам («картошка», «такси») или по дате и времени: «3 декабря с 13:43 до 14:00», «вчера 14:30», «2 дня назад».")
                Spacer(Modifier.height(8.dp))
                SmallTonalButton(text = "Спросить у Пина", onClick = onOpenChat)
            }
            return@Column
        }
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                if (r.rangeLabel.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Pill("интервал: ${r.rangeLabel}", accentSoft, Color(0x224C8DFF))
                        Spacer(Modifier.width(8.dp))
                        if (r.segments.isNotEmpty()) {
                            SmallTonalButton("Слушать все", icon = { Icon(Icons.Filled.PlayArrow, null, Modifier.width(16.dp)) }) {
                                playSegments(context, r.segments)
                            }
                        }
                    }
                    val fromMs = r.fromMs
                    val toMs = r.toMs
                    if (fromMs != null && toMs != null) {
                        // Быстрая правка интервала: не попали на минуту — сдвинули на 5; надо шире — ±30.
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                            RangeChip("−5 мин") { vm.setSearchRange(fromMs - 5 * 60_000L, toMs) }
                            RangeChip("−5 конец") { vm.setSearchRange(fromMs, (toMs - 5 * 60_000L).coerceAtLeast(fromMs + 60_000L)) }
                            RangeChip("+5 конец") { vm.setSearchRange(fromMs, toMs + 5 * 60_000L) }
                            RangeChip("±30 мин") { vm.setSearchRange(fromMs - 30 * 60_000L, toMs + 30 * 60_000L) }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Hint(
                    when {
                        r.memory.isEmpty() && r.meetings.isEmpty() && r.segments.isEmpty() ->
                            if (r.hasRange) "В этом интервале ничего не записано" else "Ничего не найдено"
                        r.segments.isNotEmpty() -> "Найдено фраз: ${r.segments.size}"
                        else -> "Найдено: память — ${r.memory.size}, разговоры — ${r.meetings.size}"
                    },
                )
            }
            if (r.memory.isNotEmpty()) {
                item { Text("В памяти", style = MaterialTheme.typography.titleSmall, color = textMain) }
                items(r.memory, key = { "m${it.id}" }) { m ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(surface).padding(12.dp)) {
                        Dot(warn, 7)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(m.content, style = MaterialTheme.typography.bodyMedium, color = textMain)
                            Text(
                                "${DayUtil.dayLabel(m.day)}, ${DayUtil.time(m.refStart)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = textDim,
                            )
                        }
                    }
                }
            }
            if (r.meetings.isNotEmpty()) {
                item { Text("Разговоры", style = MaterialTheme.typography.titleSmall, color = textMain) }
                items(r.meetings, key = { "mt${it.id}" }) { m ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(surface)
                            .clickable { onOpenMeeting(m.id) }
                            .padding(12.dp),
                    ) {
                        Text(m.title.ifBlank { "Разговор" }, style = MaterialTheme.typography.titleSmall, color = textMain)
                        Text(
                            "${DayUtil.dayLabel(m.day)} · ${DayUtil.time(m.startsAt)}–${DayUtil.time(m.endsAt)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = textDim,
                        )
                        if (m.summary.isNotBlank()) {
                            Text(m.summary, style = MaterialTheme.typography.bodySmall, color = textDim, maxLines = 3)
                        }
                    }
                }
            }
            if (r.segments.isNotEmpty()) {
                item { Text("Фразы", style = MaterialTheme.typography.titleSmall, color = textMain) }
                items(r.segments, key = { "s${it.id}" }) { s ->
                    SegmentHit(
                        segment = s,
                        highlightWords = r.words,
                        onPlay = { playSegments(context, listOf(s)) },
                    )
                }
            }
        }
    }
}

/** Одна найденная фраза: время, текст, кнопка «слушать». */
@Composable
private fun SegmentHit(segment: SegmentEntity, highlightWords: List<String>, onPlay: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(surface)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${DayUtil.dayLabel(segment.startMs)}, ${DayUtil.time(segment.startMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = accentSoft,
                modifier = Modifier.weight(1f),
            )
            if (segment.filePath.isNotBlank() && File(segment.filePath).exists()) {
                IconButton(onClick = onPlay, modifier = Modifier.width(36.dp)) {
                    Icon(Icons.Filled.PlayArrow, "Слушать", tint = textMain)
                }
            }
        }
        val text = segment.transcript
        if (highlightWords.isEmpty()) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = textMain, maxLines = 8)
        } else {
            val spoken = androidx.compose.ui.text.buildAnnotatedString {
                val low = text.lowercase()
                var pos = 0
                val marks = mutableListOf<Pair<Int, Int>>()
                for (w in highlightWords) {
                    var i = low.indexOf(w, pos)
                    while (i >= 0) {
                        marks.add(i to i + w.length)
                        i = low.indexOf(w, i + w.length)
                    }
                }
                for ((a, b) in marks.sortedBy { it.first }) {
                    if (a < pos) continue
                    append(text.substring(pos, a))
                    withStyle(androidx.compose.ui.text.SpanStyle(color = warn, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)) {
                        append(text.substring(a, b))
                    }
                    pos = b
                }
                append(text.substring(pos))
            }
            Text(spoken, style = MaterialTheme.typography.bodyMedium, color = textMain, maxLines = 8)
        }
    }
}

/** Проиграть найденные фразы по порядку: открываем первый файл через системный плеер. */
private fun playSegments(context: android.content.Context, segments: List<SegmentEntity>) {
    val first = segments.firstOrNull { s -> s.filePath.isNotBlank() && File(s.filePath).exists() } ?: return
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse("file://${first.filePath}"), "audio/wav")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
}
/** Маленькая кнопка сдвига интервала. */
@Composable
private fun RangeChip(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = textMain)
    }
}