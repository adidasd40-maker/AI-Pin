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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.dspin.app.AppState
import info.dspin.app.audio.Fingerprint
import info.dspin.app.data.ClusterWithStart
import info.dspin.app.data.DayUtil
import info.dspin.app.data.Fmt
import info.dspin.app.data.MeetingWithStats
import info.dspin.app.data.SegmentRow
import info.dspin.app.data.SegmentStatus
import info.dspin.app.data.SpeakerEntity
import info.dspin.app.pipeline.Transcript

@Composable
fun MeetingsScreen(vm: AppState, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val all by vm.meetings().collectAsStateWithLifecycle(initialValue = emptyList())
    var days by remember { mutableStateOf(14) }
    val since = DayUtil.shiftDay(DayUtil.startOfDay(System.currentTimeMillis()), -(days - 1))
    val list = all.filter { it.startsAt >= since }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        BackRow("Разговоры", onBack)
        LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(listOf(1, 7, 14, 30, 3650)) { d ->
                val label = when (d) {
                    1 -> "Сегодня"
                    7 -> "7 дней"
                    14 -> "2 недели"
                    30 -> "Месяц"
                    else -> "Всё"
                }
                FilterChip(
                    selected = days == d,
                    onClick = { days = d },
                    label = { Text(label, color = if (days == d) Color.White else textMain) },
                    colors = FilterChipDefaults.filterChipColors(
                        labelColor = textMain,
                        containerColor = surface,
                        selectedContainerColor = accent,
                        selectedLabelColor = Color.White,
                    ),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (list.isEmpty()) {
                item {
                    EmptyHint({
                        Icon(Icons.Filled.AutoAwesome, null, tint = textDim, modifier = Modifier.size(40.dp))
                    }, "Разговоров пока нет", "Пин сам находит начало и конец разговора и собирает для него карточку.")
                }
            }
            val grouped = list.groupBy { DayUtil.startOfDay(it.startsAt) }
            grouped.forEach { (day, ms) ->
                item(key = "d$day") {
                    Text(
                        DayUtil.dayLabel(day),
                        style = MaterialTheme.typography.titleSmall,
                        color = textDim,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                items(ms, key = { it.id }) { m -> MeetingCard(m) { onOpen(m.id) } }
            }
        }
    }
}

@Composable
private fun MeetingCard(m: MeetingWithStats, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(surface)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                m.title.ifBlank { "Разговор" },
                style = MaterialTheme.typography.titleMedium,
                color = textMain,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text("${DayUtil.time(m.startsAt)}–${DayUtil.time(m.endsAt)}", style = MaterialTheme.typography.bodySmall, color = textDim)
        }
        if (m.summary.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(m.summary, style = MaterialTheme.typography.bodyMedium, color = textDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill("${m.segCount} фрагм.", textDim)
            Spacer(Modifier.width(8.dp))
            Pill(Fmt.duration(m.endsAt - m.startsAt), textDim)
            Spacer(Modifier.weight(1f))
            if (m.dirty) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = accentSoft)
                Spacer(Modifier.width(6.dp))
                Text("разбираю", style = MaterialTheme.typography.bodySmall, color = accentSoft)
            }
        }
    }
}


@Composable
fun MeetingScreen(vm: AppState, id: Long, onBack: () -> Unit) {
    val meeting by vm.meeting(id).collectAsStateWithLifecycle(initialValue = null)
    val m = meeting
    val from = m?.startsAt ?: 0L
    val to = m?.endsAt ?: 0L
    val segs by remember(from, to) { vm.segmentsInMeeting(from, to) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val clustersFlow: kotlinx.coroutines.flow.Flow<List<ClusterWithStart>> = remember { vm.clustersAll() }
    val allClusters by clustersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val voicesFlow: kotlinx.coroutines.flow.Flow<List<SpeakerEntity>> = remember { vm.speakers() }
    val voices by voicesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var nameDialogIndex by remember { mutableStateOf<Int?>(null) }
    val meetingClusters = allClusters.filter { it.segStart in from..to }
    val speakerMap = voices.associateBy { it.id }
    val selfId = voices.firstOrNull { it.isSelf }?.id
    val autoIndices = meetingClusters.map { it.index }.distinct().sorted()
    var showMenu by remember { mutableStateOf(false) }
    val refinedCount = segs.count { it.local }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        BackRow(m?.title?.ifBlank { "Разговор" } ?: "Разговор", onBack, action = {
            IconButton(onClick = { showMenu = true }) {
                Icon(Icons.Filled.MoreVert, "Ещё", tint = textDim)
            }
        })
        if (m == null) return@Column

        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "${DayUtil.dayLabel(m.day)} · ${DayUtil.time(m.startsAt)}–${DayUtil.time(m.endsAt)} · ${segs.size} фрагментов",
                    style = MaterialTheme.typography.bodySmall,
                    color = textDim,
                )
            }
            if (autoIndices.isNotEmpty()) {
                item(key = "voices") {
                    SectionCard(
                        title = "Кто говорил",
                        action = {
                            TextButton(onClick = { vm.suggestNames(id) }) {
                                Text("Подсказать имена", color = accentSoft, style = MaterialTheme.typography.bodySmall)
                            }
                        },
                    ) {
                        Hint("Нажмите на голос, чтобы дать имя. Голос запомнится и узнается в следующих встречах.")
                        autoIndices.forEach { idx ->
                            val sample = meetingClusters.first { it.index == idx }
                            val sp = speakerMap[sample.speakerId]
                            val named = sp != null
                            val color = if (named) Color(sp.color) else Color(Fingerprint.colorFor(idx + 1))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { nameDialogIndex = idx }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(30.dp).clip(CircleShape).background(color.copy(alpha = 0.9f)), Alignment.Center) {
                                    Text("${idx + 1}", color = Color.Black, style = MaterialTheme.typography.titleSmall)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        when {
                                            named && sp != null && sp.isSelf -> "${sp.name} (вы)"
                                            named && sp != null -> sp.name
                                            else -> "Голос ${idx + 1}"
                                        },
                                        color = textMain,
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    val genderLabel = if (named && sp != null) info.dspin.app.audio.VoiceGender.label(sp.gender) else ""
                                    Text(
                                        when {
                                            named && genderLabel.isNotEmpty() -> "голос узнаётся · $genderLabel"
                                            named -> "голос узнаётся в новых записях"
                                            genderLabel.isNotEmpty() -> "нажмите, чтобы назвать · $genderLabel"
                                            else -> "нажмите, чтобы назвать голос"
                                        },
                                        color = textDim,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                if (named) Icon(Icons.Filled.Check, null, tint = ok, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            // Плеер: слушаем весь разговор по порядку прямо в приложении.
            item {
                val playState by info.dspin.app.audio.AudioPlayback.state.collectAsStateWithLifecycle()
                SectionCard(title = "Слушать разговор") {
                    Hint("Расшифровка может ошибаться — здесь можно проверить по оригиналу.")
                    Spacer(Modifier.height(8.dp))
                    val playable = segs
                    if (playable.isEmpty()) {
                        Hint("Записи звука за этот разговор уже удалены (срок хранения).")
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (playState.playing) {
                                        info.dspin.app.audio.AudioPlayback.stop()
                                    } else {
                                        vm.playConversationByIds(playable.map { it.id })
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                            ) {
                                Icon(
                                    if (playState.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    null,
                                    Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (playState.playing) "Пауза" else "Слушать всё")
                            }
                            if (playState.playing) {
                                SmallTonalButton("Стоп") { info.dspin.app.audio.AudioPlayback.stop() }
                            }
                        }
                        if (playState.title.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(playState.title, style = MaterialTheme.typography.bodySmall, color = textDim)
                            Spacer(Modifier.height(4.dp))
                            ProgressLine(
                                if (playState.durationMs > 0) playState.positionMs.toFloat() / playState.durationMs else 0f,
                                ok,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                info.dspin.app.audio.AudioPlayback.formatTime(playState.positionMs) + " / " +
                                    info.dspin.app.audio.AudioPlayback.formatTime(playState.durationMs),
                                style = MaterialTheme.typography.bodySmall,
                                color = textDim,
                            )
                        }
                    }
                }
            }

            item {
                SectionCard(
                    title = "О чём говорили",
                    action = {
                        IconButton(onClick = { vm.analyzeMeeting(id) }) {
                            Icon(Icons.Filled.Refresh, "Разобрать ещё раз", tint = textDim)
                        }
                    },
                ) {
                    if (m.summary.isBlank()) {
                        Text(
                            if (m.dirty) "Разбираю разговор… первые итоги появятся через пару минут."
                            else "Итог пока не готов — нажмите обновление.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = textDim,
                        )
                    } else {
                        if (m.dirty) Text("Итог обновляется…", style = MaterialTheme.typography.bodySmall, color = accentSoft)
                        Text(m.summary, style = MaterialTheme.typography.bodyLarge, color = textMain)
                        if (m.topics.isNotBlank()) Text("Темы: ${m.topics}", style = MaterialTheme.typography.bodySmall, color = textDim)
                    }
                }
            }
            listOf(
                "Решения" to m.decisions,
                "Задачи" to m.tasks,
                "Открытые вопросы" to m.questions,
                "Цитаты" to m.quotes,
            ).filter { it.second.isNotBlank() }.forEach { (title, body) ->
                item(key = title) {
                    SectionCard(title = title) { Text(body, style = MaterialTheme.typography.bodyMedium, color = textMain) }
                }
            }
            item { Text("Расшифровка", style = MaterialTheme.typography.titleMedium, color = textMain, modifier = Modifier.padding(top = 8.dp)) }
            if (segs.isEmpty()) {
                item { Text("Расшифровки ещё нет.", style = MaterialTheme.typography.bodyMedium, color = textDim) }
            }
            items(segs, key = { it.id }) { s ->
                val segClusters = meetingClusters.filter { it.segmentId == s.id }.sortedBy { it.index }
                SegmentLine(s, vm, segClusters, speakerMap, selfId)
            }
        }
    }

    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
        DropdownMenuItem(
            text = { Text("Переразобрать разговор (DeepSeek)") },
            onClick = {
                showMenu = false
                vm.analyzeMeeting(id)
            },
        )
        DropdownMenuItem(
            text = { Text("Подсказать имена говорящих") },
            onClick = {
                showMenu = false
                vm.suggestNames(id)
            },
        )
        DropdownMenuItem(
            text = { Text("Уточнить текст в DeepSeek (платно)") },
            onClick = {
                showMenu = false
                vm.refineMeeting(id)
            },
        )
        if (vm.localModelReady()) {
            DropdownMenuItem(
                text = { Text("Расшифровать заново на телефоне (бесплатно)") },
                onClick = {
                    showMenu = false
                    segs.filter { !it.local }.forEach { vm.retrySegment(it.id) }
                },
            )
        }
    }
    // Диалог: дать имя голосу
    val idxForName = nameDialogIndex
    if (idxForName != null && m != null) {
        val sample = allClusters.firstOrNull { it.index == idxForName && it.segStart in from..to }
        // Существующий человек — только если он был ошибочно взят из другого кластера: judge по speakerId
        val existing = sample?.let { speakerMap[it.speakerId] }?.takeIf { it.id != 0L }
        var name by remember(idxForName) { mutableStateOf(existing?.name ?: "") }
        AlertDialog(
            onDismissRequest = { nameDialogIndex = null },
            containerColor = surface,
            titleContentColor = textMain,
            textContentColor = textDim,
            title = { Text(if (existing != null) "Голос ${idxForName + 1}: ${existing.name}" else "Кто это был?") },
            text = {
                Column {
                    Hint("Например, «Виктор Петрович». Голос сохранится, и в следующих встречах подпись появится сама.")
                    Spacer(Modifier.height(8.dp))
                    DarkField(value = name, onValueChange = { name = it }, label = "Имя")
                    // Если этот голос — тот же человек, что уже сохранён (например вы сами),
                    // даём привязать его, а не создавать второго человека.
                    val others = voices.filter { !it.isSelf && it.name.isNotBlank() }
                    val selfVoice = voices.firstOrNull { it.isSelf }
                    if (selfVoice != null || others.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Hint("Этот голос — уже известный человек?")
                        if (selfVoice != null) {
                            Spacer(Modifier.height(4.dp))
                            TextButton(onClick = {
                                vm.linkVoiceToSpeaker(idxForName, selfVoice.id, from, to)
                                nameDialogIndex = null
                            }) { Text("Это тоже я («${selfVoice.name}»)", color = accentSoft) }
                        }
                        for (o in others) {
                            TextButton(onClick = {
                                vm.linkVoiceToSpeaker(idxForName, o.id, from, to)
                                nameDialogIndex = null
                            }) { Text("Это ${o.name}", color = accentSoft) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = name.trim()
                    if (n.isNotEmpty()) {
                        if (existing != null) {
                            vm.renameVoice(existing.id, n)
                        } else {
                            vm.nameVoice(idxForName, n, from, to)
                        }
                    }
                    nameDialogIndex = null
                }) { Text("Сохранить", color = accentSoft) }
            },
            dismissButton = { TextButton(onClick = { nameDialogIndex = null }) { Text("Отмена", color = textDim) } },
        )
    }
}

@Composable
fun SegmentLine(
    s: SegmentRow,
    vm: AppState,
    clusters: List<ClusterWithStart>,
    speakers: Map<Long, SpeakerEntity>,
    selfId: Long?,
) {
    val status = SegmentStatus.fromDb(s.status)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(surface)
            .padding(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            // Время + кнопка «послушать»: ошибку расшифровки видно только на слух.
            Column(Modifier.width(60.dp)) {
                Text(DayUtil.timeSec(s.startMs), style = MaterialTheme.typography.bodySmall, color = accentSoft)
                val playState by info.dspin.app.audio.AudioPlayback.state.collectAsStateWithLifecycle()
                val isThis = playState.currentSegmentId == s.id && playState.playing
                IconButton(
                    onClick = { vm.playSegmentRow(s.id) },
                    modifier = Modifier.size(26.dp),
                ) {
                    Icon(
                        if (isThis) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = "Слушать",
                        tint = if (isThis) ok else accentSoft,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                if (s.manual) Pill("отчётливо", warn)
                when (status) {
                    SegmentStatus.DONE -> {
                        if (clusters.size <= 1) {
                            val c = clusters.firstOrNull()
                            val label = if (c != null) Transcript.nameOf(c, speakers, selfId) else null
                            if (label != null) {
                                VoiceBadge(label, if (c!!.speakerId > 0) Color(speakers[c.speakerId]!!.color) else Color(Fingerprint.colorFor(c.index + 1)))
                                Spacer(Modifier.height(4.dp))
                            }
                            Text(s.transcript, style = MaterialTheme.typography.bodyMedium, color = textMain)
                        } else {
                            val seg = info.dspin.app.data.SegmentEntity(
                                id = s.id, startMs = s.startMs, endMs = s.endMs, displayStart = s.displayStart,
                                displayEnd = s.displayEnd, filePath = "", bytes = 0, transcript = s.transcript, status = 0,
                                manual = s.manual,
                            )
                            val runs = Transcript.runsOf(seg, clusters, speakers, selfId)
                            runs.forEach { r ->
                                val color = if (r.speakerId > 0) Color(speakers[r.speakerId]!!.color) else Color(Fingerprint.colorFor(r.autoIndex + 1))
                                VoiceBadge(r.name, color)
                                Spacer(Modifier.height(2.dp))
                                Text(r.text, style = MaterialTheme.typography.bodyMedium, color = textMain)
                                Spacer(Modifier.height(6.dp))
                            }
                        }
                    }
                    SegmentStatus.PENDING -> Text("В очереди на расшифровку…", style = MaterialTheme.typography.bodyMedium, color = textDim)
                    SegmentStatus.TRANSCRIBING -> Text("Расшифровываю…", style = MaterialTheme.typography.bodyMedium, color = textDim)
                    SegmentStatus.SKIPPED -> Text("Речь не распознана", style = MaterialTheme.typography.bodyMedium, color = textDim)
                    SegmentStatus.ERROR -> {
                        Text("Не удалось расшифровать", style = MaterialTheme.typography.bodyMedium, color = textDim)
                        TextButton(onClick = { vm.retrySegment(s.id) }) { Text("Повторить", color = accentSoft) }
                    }
                }
            }
        }
    }
}