package info.dspin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.dspin.app.AppState
import info.dspin.app.data.SpeakerEntity

/**
 * Отрывок «У Лукоморья дуб зелёный» — ровно столько, чтобы спокойно прочитать за 30 секунд.
 * Показываем по две строки раз в 5 секунд, а не по строке в секунду.
 */
val LUKOMORYE = listOf(
    "У лукоморья дуб зелёный;",
    "Златая цепь на дубе том:",
    "И днём и ночью кот учёный",
    "Всё ходит по цепи кругом;",
    "Идёт направо — песнь заводит,",
    "Налево — сказку говорит.",
    "Там чудеса: там леший бродит,",
    "Русалка на ветвях сидит;",
    "Там на неведомых дорожках",
    "Следы невиданных зверей;",
    "Избушка там на курьих ножках",
    "Стоит без окон, без дверей.",
)

/** Пары строк: одна «страница» = 2 строки, всего 6 страниц на 30 секунд (по 5 секунд). */
val LUKOMORYE_PAGES: List<List<String>> = LUKOMORYE.chunked(2)

/** Текущая страница текста по оставшимся секундам. Меняется плавно, 1 раз в 5 секунд. */
fun lukomoryePage(secondsLeft: Int, total: Int = 30): List<String> {
    val passed = (total - secondsLeft).coerceIn(0, total)
    val pageMs = (total * 1000L / LUKOMORYE_PAGES.size).coerceAtLeast(1L)
    val idx = ((passed * 1000L) / pageMs).toInt().coerceIn(0, LUKOMORYE_PAGES.size - 1)
    return LUKOMORYE_PAGES[idx]
}

@Composable
fun VoicesDialog(vm: AppState, onDismiss: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surface,
        titleContentColor = textMain,
        textContentColor = textDim,
        title = { Text("Голоса") },
        text = {
            Column(Modifier.height(460.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SegmentChip("Мой голос", tab == 0) { tab = 0 }
                    SegmentChip("Люди", tab == 1) { tab = 1 }
                    SegmentChip("Записать", tab == 2) { tab = 2 }
                }
                Spacer(Modifier.height(12.dp))
                when (tab) {
                    0 -> MyVoiceTab(vm)
                    1 -> PeopleTab(vm)
                    else -> RecordTab(vm)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово", color = accentSoft) } },
    )
}


/** Крупная кнопка записи голоса: занимает всю ширину и всегда нажимается. */
@Composable
private fun VoiceRecordButton(
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
    ) {
        Icon(Icons.Filled.Mic, null, Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}


/** Кнопка удаления: красная, на всю ширину — её видно и легко нажать. */
@Composable
private fun SmallButtonDanger(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = rec),
    ) {
        Icon(Icons.Filled.Delete, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun MyVoiceTab(vm: AppState) {
    val voicesFlow: kotlinx.coroutines.flow.Flow<List<SpeakerEntity>> = vm.speakers()
    val voices by voicesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val self = voices.firstOrNull { it.isSelf }
    // Без этого экран не знал, что запись уже идёт, и кнопка казалась «мёртвой».
    val rec by vm.voiceSetup.state.collectAsStateWithLifecycle()
    Column {
        Hint(
            "Запишите свой голос на 30 секунд — дальше он будет узнаваться в каждой встрече и подписываться «Вы».",
        )
        Spacer(Modifier.height(12.dp))
        if (rec.recording) {
            // Идёт запись прямо с этой вкладки — здесь же таймер и текст.
            SectionCard(title = "Идёт запись голоса") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${rec.secondsLeft} с", style = MaterialTheme.typography.titleLarge, color = textMain)
                    Spacer(Modifier.width(16.dp))
                    LevelBars(rec.level, true, bars = 14, modifier = Modifier.weight(1f))
                }
                ProgressLine((30 - rec.secondsLeft).coerceIn(0, 30) / 30f, accentSoft)
                Spacer(Modifier.height(8.dp))
                for (line in lukomoryePage(rec.secondsLeft)) {
                    Text(
                        line,
                        style = MaterialTheme.typography.titleLarge,
                        color = textMain,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Hint("Читайте вслух спокойно — осталось ${rec.secondsLeft} с")
                SmallTonalButton("Остановить") { vm.voiceSetup.cancel() }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (rec.error.isNotBlank()) {
            Text(rec.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
        }
        if (rec.resultId > 0 && !rec.recording) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Check, null, tint = ok)
                Spacer(Modifier.width(6.dp))
                Text("Голос записан и запомнен", color = ok, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
        }
        SectionCard(title = if (self == null) "Мой голос не записан" else "Мой голос: ${self.name}") {
            if (self == null) {
                if (!rec.recording) {
                    VoiceRecordButton(label = "Записать голос на 30 с") {
                        vm.startVoiceSample("Я", isSelf = true)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(ok, 10)
                    Spacer(Modifier.width(8.dp))
                    Text("Голос сохранён и узнаётся", color = textMain)
                }
                Spacer(Modifier.height(8.dp))
                if (!rec.recording) {
                    // Кнопки в столбик: в одну строку текст сжимался и ломался по слогам.
                    VoiceRecordButton(label = "Записать заново") {
                        vm.startVoiceSample("Я", isSelf = true)
                    }
                    Spacer(Modifier.height(8.dp))
                    SmallButtonDanger("Удалить голос") {
                        // Удаляем все свои записи голоса — их могло накопиться несколько.
                        voices.filter { it.isSelf }.forEach { vm.deleteVoice(it.id) }
                        // Сбрасываем и «последний результат»: иначе экран продолжал показывать
                        // «Голос записан» и кнопку, будто удаление не сработало.
                        vm.voiceSetup.clearResult()
                    }
                }
            }
            Hint(
                "Нажмите кнопку — на экране появится текст. Читайте его вслух 30 секунд, " +
                    "и голос запомнится: дальше он будет узнаваться сам.",
            )
        }
    }
}

@Composable
private fun PeopleTab(vm: AppState) {
    val voicesFlow: kotlinx.coroutines.flow.Flow<List<SpeakerEntity>> = vm.speakers()
    val voices by voicesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val people = voices.filter { !it.isSelf }
    var editing by remember { mutableStateOf<SpeakerEntity?>(null) }
    var confirmDelete by remember { mutableStateOf<SpeakerEntity?>(null) }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (people.isEmpty()) {
            item {
                Hint(
                    "Голоса собеседников появляются здесь, когда вы дадите имя «Голосу 1», «Голосу 2» " +
                        "в карточке разговора. Или запишите голос собеседника сразу.",
                )
            }
        }
        items(people, key = { it.id }) { p ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(surface2)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(Color(p.color)), Alignment.Center) {
                    Text(
                        p.name.take(1).uppercase(),
                        color = Color.Black,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, color = textMain, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "голос сохранён · ${p.sampleCount} обр.",
                        color = textDim,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                IconButton(onClick = { vm.setSelfVoice(p.id) }) {
                    Icon(Icons.Filled.WorkspacePremium, "Это я", tint = textDim)
                }
                TextButton(onClick = { editing = p }) { Text("Имя", color = accentSoft) }
                TextButton(onClick = { confirmDelete = p }) { Text("×", color = rec) }
            }
        }
    }

    val edit = editing
    if (edit != null) {
        var name by remember(edit.id) { mutableStateOf(edit.name) }
        AlertDialog(
            onDismissRequest = { editing = null },
            containerColor = surface,
            titleContentColor = textMain,
            title = { Text("Имя голоса") },
            text = { DarkField(value = name, onValueChange = { name = it }, label = "Например, Виктор Петрович") },
            confirmButton = {
                TextButton(onClick = {
                    vm.renameVoice(edit.id, name.trim())
                    editing = null
                }) { Text("Сохранить", color = accentSoft) }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Отмена", color = textDim) } },
        )
    }
    val del = confirmDelete
    if (del != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = surface,
            titleContentColor = textMain,
            title = { Text("Удалить голос ${del.name}?") },
            text = { Text("Сохранённый голос больше не будет узнаваться в новых записях.", color = textDim) },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteVoice(del.id)
                    confirmDelete = null
                }) { Text("Удалить", color = rec) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Отмена", color = textDim) } },
        )
    }
}

@Composable
private fun RecordTab(vm: AppState) {
    val state by vm.voiceSetup.state.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    val progress = if (state.recording) (30 - state.secondsLeft).coerceIn(0, 30) else 0

    Column {
        DarkField(value = name, onValueChange = { name = it }, label = "Чьё имя сохраняем", placeholder = "Виктор Петрович")
        Spacer(Modifier.height(12.dp))
        if (state.recording) {
            SectionCard(title = "Идёт запись голоса") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${state.secondsLeft} с", style = MaterialTheme.typography.titleLarge, color = textMain)
                    Spacer(Modifier.width(16.dp))
                    LevelBars(state.level, true, bars = 18, modifier = Modifier.width(160.dp))
                }
                ProgressLine(progress / 30f, accentSoft)
                Spacer(Modifier.height(8.dp))
                // Текст читается спокойно: крупно, по две строки, смена раз в 5 секунд.
                Column(Modifier.fillMaxWidth()) {
                    for (line in lukomoryePage(state.secondsLeft)) {
                        Text(
                            line,
                            style = MaterialTheme.typography.titleLarge,
                            color = textMain,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Hint("Читайте вслух спокойно — осталось ${state.secondsLeft} с")
                SmallTonalButton("Остановить") { vm.voiceSetup.cancel() }
            }
        } else {
            SectionCard(title = "Запись образца") {
                Hint("Нажмите кнопку и читайте вслух 30 секунд — текст появится на экране.")
                VoiceRecordButton(label = "Записать 30 с") {
                    // Пустое имя = записываем свой голос (как «Мой голос»), а не безымянного человека.
                    vm.startVoiceSample(name, isSelf = name.isBlank())
                }
                if (name.isBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Hint("Имя не указано — образец запишется как ваш голос («Вы»).")
                }
            }
        }
        if (state.error.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(state.error, color = rec, style = MaterialTheme.typography.bodySmall)
        }
        if (state.resultId > 0) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Check, null, tint = ok)
                Spacer(Modifier.width(6.dp))
                Text("Голос «${state.savedName}» сохранён (${state.resultId})", color = ok, style = MaterialTheme.typography.bodySmall)
            }
            if (state.resultId > 0) {
                SmallTonalButton("Дать этому человеку имя") { vm.voiceSetup.clearResult() }
            }
        }
        Spacer(Modifier.height(8.dp))
        Hint("Образец для собеседника можно записать тем же устройством: попросите его говорить 30 секунд.")
    }
}

/** Имена, которые ещё не привязаны к голосу, и кнопка прослушивания. */
@Composable
fun VoiceBadge(name: String, color: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.18f))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        Text(name, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun UnknownVoiceRibbon(onStart: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(surface2)
            .clickable(onClick = onStart)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Stop, null, tint = warn, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text("Голос не задан — нажмите и говорите, чтобы записать", color = textDim, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun VoiceLoading() {
    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = accentSoft)
}
