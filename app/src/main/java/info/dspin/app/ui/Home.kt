package info.dspin.app.ui

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.dspin.app.AppState
import info.dspin.app.data.DayUtil
import info.dspin.app.data.Fmt
import info.dspin.app.data.MeetingWithStats
import info.dspin.app.data.SegmentRow
import info.dspin.app.data.SegmentStatus
import info.dspin.app.record.RecordingService
import kotlinx.coroutines.launch

private val MEMORY_TASK_KINDS: Set<String> = setOf(
    info.dspin.app.data.MemoryKind.TASK.db,
    info.dspin.app.data.MemoryKind.REQUEST.db,
    info.dspin.app.data.MemoryKind.PROMISE.db,
)

@Composable
fun HomeScreen(
    vm: AppState,
    record: RecordingService.State,
    onOpenChat: () -> Unit,
    onOpenMeetings: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenSettings: () -> Unit,
    onStart: () -> Unit,
    onStartNow: () -> Unit,
    onManual: (Boolean) -> Unit,
    onCloseDay: () -> Unit,
    onProcessNow: () -> Unit,
    onOpenMeeting: (Long) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenReminders: () -> Unit,
    onClearAll: () -> Unit,
    onOpenBackup: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val today by vm.today.collectAsStateWithLifecycle()
    val segments by vm.segmentsOf(today).collectAsStateWithLifecycle(initialValue = emptyList())
    val heard by vm.heardMs(today).collectAsStateWithLifecycle(initialValue = 0L)
    val meetings by vm.meetingsOverlapping(today, DayUtil.dayEnd(today)).collectAsStateWithLifecycle(initialValue = emptyList())
    val memoryFlow: kotlinx.coroutines.flow.Flow<List<info.dspin.app.data.MemoryEntity>> = vm.memory()
    val memory by memoryFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val pipe by vm.pipelineState.collectAsStateWithLifecycle()
    val bytes by vm.totalBytes().collectAsStateWithLifecycle(initialValue = 0L)
    val hasKey by vm.hasKey.collectAsStateWithLifecycle()
    val authError = pipe.authError

    val memList: List<info.dspin.app.data.MemoryEntity> = memory
    val tasks = memList.filter { it.day == today && MEMORY_TASK_KINDS.contains(it.kind) }
    val voicesFlow: kotlinx.coroutines.flow.Flow<List<info.dspin.app.data.SpeakerEntity>> = vm.speakers()
    val voices by voicesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val selfVoice = voices.firstOrNull { it.isSelf }
    var showVoiceDialog by remember { mutableStateOf(false) }

    if (showVoiceDialog) {
        VoicesDialog(vm) { showVoiceDialog = false }
    }

    // Нижняя навигация + список: список занимает всё место над ней.
    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().statusBarsPadding()) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .weight(1f),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp),
    ) {
        item {
            // Шапка: название и статус. Разделы — в нижней навигации.
            Row(
                // Отступ снизу — чтобы название и статус не прилипали к карточке записи.
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(info.dspin.app.R.drawable.ic_logo),
                    contentDescription = null,
                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)),
                )
                Column(Modifier.padding(start = 10.dp)) {
                    Text(
                        stringResourceSafe(info.dspin.app.R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        color = textMain,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        if (record.running) "Запись дня включена" else "Запись выключена",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (record.running) ok else textDim,
                        maxLines = 1,
                    )
                }
            }
        }

        item {
            BigRecordCard(
                record = record,
                onStart = onStart,
                onStartNow = onStartNow,
                onManual = onManual,
                onCloseDay = onCloseDay,
                level = record.levelDb,
            )
        }

        item { Spacer(Modifier.height(12.dp)) }

        item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard(
                    Modifier.weight(1f),
                    value = Fmt.shortDuration(heard),
                    label = "речи сегодня",
                )
                StatCard(
                    Modifier.weight(1f),
                    value = "${segments.size}",
                    label = "фрагментов",
                )
                StatCard(
                    Modifier.weight(1f),
                    value = "${meetings.size}",
                    label = "разговоров",
                )
            }
        }

        item { Spacer(Modifier.height(12.dp)) }

        if (!hasKey) {
            item {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    SectionCard(title = "DeepSeek пока не подключён") {
                        Text(
                            "Записи идут, и речь уже расшифровывается офлайн-моделью на телефоне — бесплатно и без сети. " +
                                "DeepSeek нужен для главного: он читает расшифровки и превращает их в память — " +
                                "конспекты разговоров, кто что просил и обещал, и ответы на вопросы вроде " +
                                "«что мне сказали три дня назад».",
                            style = MaterialTheme.typography.bodyMedium,
                            color = textDim,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Без ключа текст сохранится, но разбор разговоров и поиск по смыслу работать не будут. " +
                                "Ключ вставляется один раз, запросы идут напрямую с телефона в DeepSeek.",
                            style = MaterialTheme.typography.bodySmall,
                            color = textDim,
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(onClick = onOpenSettings, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White)) { Text("Подключить DeepSeek") }
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }

        item {
            ProcessingCard(
                pending = pipe.pending,
                transcribing = pipe.transcribing,
                errors = pipe.errors,
                analyzing = pipe.analyzing,
                lastError = pipe.lastError,
                waiting = pipe.waiting,
                authError = authError,
                hasKey = hasKey,
                onProcessNow = onProcessNow,
                onRetry = { vm.retryFailed() },
                onSettings = onOpenSettings,
            )
        }

        item {
            SectionCard(title = "Разговоры сегодня", action = {
                TextButton(onClick = onOpenMeetings) { Text("Все") }
            }, modifier = Modifier.padding(horizontal = 16.dp)) {
                if (meetings.isEmpty()) {
                    Text(
                        if (record.running) "Пока тихо. Как только кто-то заговорит — появится первый разговор."
                        else "Запись выключена — нажмите «Включить запись».",
                        style = MaterialTheme.typography.bodyMedium,
                        color = textDim,
                    )
                } else {
                    meetings.takeLast(4).reversed().forEach { m ->
                        MeetingLine(m.id, m.title, "${DayUtil.time(m.startsAt)}–${DayUtil.time(m.endsAt)}", m.summary) { onOpenMeeting(m.id) }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }

        item {
            Box(Modifier.padding(horizontal = 16.dp)) {
                SectionCard(title = "Просили и обещали", action = {
                    TextButton(onClick = onOpenMemory) { Text("Вся память") }
                }) {
                    if (tasks.isEmpty()) {
                        Text("Здесь появятся просьбы, обещания и задачи из разговоров.", style = MaterialTheme.typography.bodyMedium, color = textDim)
                    } else {
                        tasks.takeLast(5).reversed().forEach { t ->
                            Row(verticalAlignment = Alignment.Top) {
                                Dot(if (t.done) ok else warn, 7)
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(
                                        t.content,
                                        style = MaterialTheme.typography.bodyMedium,
                                        textDecoration = if (t.done) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                                    )
                                    Text(
                                        "${DayUtil.time(t.refStart)}" + if (t.person.isNotBlank()) " · ${t.person}" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = textDim,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }

        item {
            Box(Modifier.padding(horizontal = 16.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(surface2)
                        .clickable { onOpenChat() }
                        .padding(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.AutoAwesome, null, tint = accentSoft)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Спросить по памяти", style = MaterialTheme.typography.titleSmall, color = textMain)
                            Text(
                                "«Что мне попросили сделать три дня назад?»",
                                style = MaterialTheme.typography.bodySmall,
                                color = textDim,
                            )
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(18.dp))
            Text(
                "Хранится на телефоне: ${Fmt.size(bytes)} аудио · ${segments.count { it.status == SegmentStatus.DONE.db }} стенограмм за сегодня",
                style = MaterialTheme.typography.bodySmall,
                color = textDim,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
    }

        // Разделы сгруппированы: три главных внизу, редкие — в «Ещё».
        val activeReminders by vm.reminders().collectAsStateWithLifecycle(initialValue = emptyList())
        HomeBottomBar(
            remindersCount = activeReminders.count { !it.done },
            scheduleEnabled = vm.settings.scheduleEnabled,
            selfVoiceSet = selfVoice != null,
            onMemory = onOpenMemory,
            onSearch = onOpenSearch,
            onReminders = onOpenReminders,
            onSchedule = onOpenSchedule,
            onVoices = { showVoiceDialog = true },
            onSettings = onOpenSettings,
            onClear = onClearAll,
            onBackup = onOpenBackup,
        )
    }
}

@Composable
private fun StatCard(modifier: Modifier, value: String, label: String) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(surface)
            .padding(12.dp),
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = textMain)
        Text(label, style = MaterialTheme.typography.bodySmall, color = textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BigRecordCard(
    record: RecordingService.State,
    onStart: () -> Unit,
    onStartNow: () -> Unit,
    onManual: (Boolean) -> Unit,
    onCloseDay: () -> Unit,
    level: Float,
) {
    val active = record.manual || record.speaking
    val bgColor by animateColorAsState(if (record.manual) warn.copy(alpha = 0.16f).compositeOver(surface) else surface, label = "bg")
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(if (record.running) bgColor else surface)
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RecordDot(level, active = record.running, manual = record.manual, size = 34)
            Spacer(Modifier.width(14.dp))
            // Ширина заголовка и подписи фиксирована: при переключении «тишина → речь»
            // строки не должны менять высоту, иначе карточка «скачет».
            Column(Modifier.weight(1f)) {
                // Явный цвет обязателен: без него Compose берёт цвет из контейнера.
                Text(
                    text = when {
                        !record.running -> "Запись дня"
                        record.manual -> "Слышу отчётливо"
                        record.speaking -> "Слышу речь"
                        else -> "Слушаю тишину"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = LocalPalette.current.textMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (record.running) {
                        "идёт ${((System.currentTimeMillis() - record.since) / 60_000).coerceAtLeast(0)} мин" +
                            " · ${record.todaySegments} фрагм. · ${Fmt.size(record.todayBytes)}"
                    } else {
                        if (!scheduleAllowsNow()) "Сейчас вне расписания — «Записать сейчас» включит запись разово" else "Микрофон включается только по кнопке"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = textDim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                // Статусные строки на месте всегда, текст скрыт, чтобы высота карточки не менялась.
                Text(
                    // Вне расписания показываем время следующего включения — понятно без сокращений.
                    if (!record.running && !scheduleAllowsNow()) nextWindowText(record) else " ",
                    style = MaterialTheme.typography.bodySmall,
                    color = warn,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (record.lastError.isNotBlank()) record.lastError else " ",
                    style = MaterialTheme.typography.bodySmall,
                    color = rec,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Индикатор уровня — отдельной полосой под текстом во всю ширину и в своём «окошке»
        // фиксированной высоты: когда он дышит, текст рядом не дёргается.
        if (record.running) {
            // Цвет «жизни»: слышим речь — зелёный, иначе обычный.
            // Зелёный — только когда действительно слышим речь.
            // «Отчётливо» (ручной режим) — отдельный жёлтый статус, но диаграмма не зеленеет сама по себе.
            val live = record.speaking
            Spacer(Modifier.height(10.dp))
            // Статус — между текстом и диаграммой, а не справа: справа он мешал и дёргался.
            Text(
                when {
                    record.manual -> "слышу отчётливо"
                    record.speaking -> "слышу речь"
                    record.micOn -> "тишина"
                    else -> "перезапуск"
                },
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                color = when {
                    record.manual -> warn
                    live -> ok
                    record.micOn -> textDim
                    else -> rec
                },
            )
            Spacer(Modifier.height(6.dp))
            // Индикатор уровня — отдельной полосой под текстом во всю ширину и в своём «окошке».
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(surface2.copy(alpha = 0.6f))
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                LevelBars(level, live, bars = 28, modifier = Modifier.fillMaxWidth(), color = if (live) ok else accentSoft)
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!record.running) {
                // Вне расписания запись всё равно не начнётся — не делаем вид, что кнопка что-то сделает.
                Button(
                    onClick = if (scheduleAllowsNow()) onStart else onStartNow,
                    enabled = true,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = rec, contentColor = Color.White),
                ) {
                    Icon(Icons.Filled.Mic, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (scheduleAllowsNow()) "Включить запись" else "Записать сейчас")
                }
            } else {
                SmallTonalButton(
                    text = if (record.manual) "Стоп" else "Отчётливо",
                    enabled = true,
                    // Без иконки: текст не обрезается даже на узком экране.
                    modifier = Modifier.weight(0.9f),
                    onClick = { onManual(!record.manual) },
                )
                SmallTonalButton(
                    text = "Завершить день",
                    modifier = Modifier.weight(1.25f),
                    onClick = { onCloseDay() },
                )
            }
        }
        // Пояснение занимает две строки всегда — без него карточка схлопывалась при старте записи.
        Text(
            if (record.running) {
                "«Отчётливо» — для диктовки напоказ: собеседники увидят, что идёт запись. " +
                    "«Завершить день» останавливает запись и дообрабатывает до утра."
            } else {
                "Запись идёт в фоне, во сне телефона и после перезагрузки — при выключенном экране тоже. " +
                    "Пока говорите, карточка показывает «Слышу речь»."
            },
            style = MaterialTheme.typography.bodySmall,
            color = textDim,
            maxLines = 3,
        )
    }
}

@Composable
private fun ProcessingCard(
    pending: Int,
    transcribing: Int,
    errors: Int,
    analyzing: String,
    lastError: String,
    waiting: String,
    authError: String,
    hasKey: Boolean,
    onProcessNow: () -> Unit,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
) {
    val busy = pending + transcribing
    val context = androidx.compose.ui.platform.LocalContext.current
    // Такие же поля по краям, как у остальных карточек — иначе плашка «Расшифровка»
    // растягивается на всю ширину экрана и выбивается из ряда.
    SectionCard(
        title = "Расшифровка",
        modifier = Modifier.padding(horizontal = 16.dp),
        action = {
            if (hasKey && pending > 0) TextButton(onClick = onProcessNow) { Text("Сейчас") }
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy > 0) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = accentSoft)
            } else {
                Dot(if (errors > 0) rec else ok, 8)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                when {
                    !hasKey -> "Ждёт ключ DeepSeek"
                    authError.isNotBlank() -> authError
                    waiting.isNotBlank() -> waiting
                    transcribing > 0 -> "Распознаю $transcribing фрагм."
                    pending > 0 -> "В очереди $pending фрагм."
                    errors > 0 -> "Не удалось расшифровать: $errors"
                    else -> "Всё расшифровано"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.weight(1f))
            if (errors > 0 && hasKey) TextButton(onClick = onRetry) { Text("Повторить") }
            if (!hasKey) TextButton(onClick = onSettings) { Text("Ключ") }
        }
        if (analyzing.isNotBlank()) Text(analyzing + "…", style = MaterialTheme.typography.bodySmall, color = accentSoft)
        if (lastError.isNotBlank()) Text(lastError, style = MaterialTheme.typography.bodySmall, color = rec)
        // Кончились деньги DeepSeek — даём дорогу к пополнению прямо здесь.
        if (authError.contains("средств", ignoreCase = true) || authError.contains("баланс", ignoreCase = true)) {
            Spacer(Modifier.height(6.dp))
            Text("Пополнить счёт DeepSeek:", style = MaterialTheme.typography.bodySmall, color = textDim)
            Text(
                info.dspin.app.pipeline.BalanceAlert.URL,
                style = MaterialTheme.typography.bodySmall,
                color = accentSoft,
                modifier = Modifier.clickable {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(info.dspin.app.pipeline.BalanceAlert.URL),
                            ),
                        )
                    }
                },
            )
        }
    }
    // обработка занимает место в колонке
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun MeetingLine(id: Long, title: String, time: String, summary: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title.ifBlank { "Разговор" },
                style = MaterialTheme.typography.titleSmall,
                color = textMain,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(time, style = MaterialTheme.typography.bodySmall, color = textDim)
        }
        if (summary.isNotBlank()) {
            Text(summary, style = MaterialTheme.typography.bodySmall, color = textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
/**
 * Текст под карточкой записи, когда сейчас вне окна расписания:
 * «Вне расписания · старт в будни в 08:00».
 */
@androidx.compose.runtime.Composable
private fun nextWindowText(record: info.dspin.app.record.RecordingService.State): String {
    val settings = info.dspin.app.App.instance.let { info.dspin.app.data.Settings(it) }
    val next = runCatching { settings.nextStart() }.getOrNull()
    val whenPart = if (next != null) {
        " · старт " + next.first + " в " + info.dspin.app.data.DayUtil.time(next.second)
    } else {
        ""
    }
    return "Вне расписания$whenPart"
}
/** Включена ли запись по расписанию прямо сейчас (для интерфейса). */
@androidx.compose.runtime.Composable
private fun scheduleAllowsNow(): Boolean {
    val settings = info.dspin.app.data.Settings(info.dspin.app.App.instance)
    return runCatching { settings.scheduleAllows() }.getOrDefault(true)
}
/** Название приложения из ресурсов (одно место правки). */
@androidx.compose.runtime.Composable
private fun stringResourceSafe(id: Int): String =
    androidx.compose.ui.res.stringResource(id)