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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import android.app.TimePickerDialog
import java.util.Calendar
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.dspin.app.AppState
import info.dspin.app.data.DayUtil

/**
 * Расписание записи: будни (пн–пт) и выходные (сб–вс) настраиваются отдельно.
 * Например, будни 08:00–13:00, выходные — выключено (или свой интервал).
 */
@Composable
fun ScheduleScreen(vm: AppState, onBack: () -> Unit) {
    val s = vm.settings
    val record by vm.recordState.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(s.scheduleEnabled) }
    var weekdayOn by remember { mutableStateOf(s.weekdayOn) }
    var weekdayStart by remember { mutableIntStateOf(s.weekdayStartMin) }
    var weekdayEnd by remember { mutableIntStateOf(s.weekdayEndMin) }
    var weekendOn by remember { mutableStateOf(s.weekendOn) }
    var weekendStart by remember { mutableIntStateOf(s.weekendStartMin) }
    var weekendEnd by remember { mutableIntStateOf(s.weekendEndMin) }

    fun save() {
        s.scheduleEnabled = enabled
        s.weekdayOn = weekdayOn
        s.weekdayStartMin = weekdayStart
        s.weekdayEndMin = weekdayEnd
        s.weekendOn = weekendOn
        s.weekendStartMin = weekendStart
        s.weekendEndMin = weekendEnd
        vm.onScheduleChanged()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp),
    ) {
        item { BackRow("Расписание записи", onBack) }

        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                SectionCard(title = "Когда записывать") {
                    SwitchRow(
                        "Включать запись по расписанию",
                        enabled,
                        subtitle = "Вне выбранных часов микрофон выключается сам — экономит батарею",
                    ) {
                        enabled = it
                        save()
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val nowAllowed = s.scheduleAllows()
                        Dot(if (!record.running && enabled && !nowAllowed) warn else ok, 8)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                !enabled -> "Расписание выключено — запись идёт как раньше, всё время"
                                nowAllowed && record.running -> "Сейчас по расписанию: запись включена"
                                nowAllowed -> "Сейчас по расписанию: должно записываться — нажмите «Включить запись» на главной"
                                else -> "Сейчас вне расписания: телефон молчит и ждёт следующего часа"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = textDim,
                        )
                    }
                    if (enabled) {
                        val next = s.nextStart()
                        if (next != null && !s.scheduleAllows()) {
                            Hint("Следующее включение: ${next.first}, ${DayUtil.time(next.second)}")
                        }
                    }
                }
            }
        }

        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                DayRulesCard(
                    title = "Будни — понедельник–пятница",
                    on = weekdayOn,
                    start = weekdayStart,
                    end = weekdayEnd,
                    color = accent,
                    onToggle = {
                        weekdayOn = it
                        save()
                    },
                    onChange = { a, b ->
                        weekdayStart = a
                        weekdayEnd = b
                    },
                    onCommit = { save() },
                )
            }
        }

        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                DayRulesCard(
                    title = "Выходные — суббота–воскресенье",
                    on = weekendOn,
                    start = weekendStart,
                    end = weekendEnd,
                    color = warn,
                    onToggle = {
                        weekendOn = it
                        save()
                    },
                    onChange = { a, b ->
                        weekendStart = a
                        weekendEnd = b
                    },
                    onCommit = { save() },
                )
            }
        }

        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                SectionCard(title = "Как это работает") {
                    Hint("• Будний день — с понедельника по пятницу; выходные — суббота и воскресенье.")
                    Hint("• Если выходные выключены, в субботу и воскресенье микрофон не пишет.")
                    Hint("• Конец раньше начала (например, 22:00–02:00) — запись идёт через полночь.")
                    Hint("• Вне расписания телефон не слушает, но сам просыпается в нужный час.")
                    SmallTonalButton("Применить сейчас") {
                        save()
                        vm.onScheduleChanged()
                    }
                }
            }
        }
    }
}

@Composable
private fun DayRulesCard(
    title: String,
    on: Boolean,
    start: Int,
    end: Int,
    color: Color,
    onToggle: (Boolean) -> Unit,
    onChange: (Int, Int) -> Unit,
    onCommit: () -> Unit,
) {
    val context = LocalContext.current

    /** Открывает системные часы: выбрать любое время, вплоть до минут. */
    fun pickTime(current: Int, apply: (Int) -> Unit) {
        TimePickerDialog(
            context,
            { _, h, m ->
                apply(h * 60 + m)
                onCommit()
            },
            current / 60 % 24,
            current % 60,
            true,
        ).apply {
            setTitle("Выберите время")
        }.show()
    }

    SectionCard(title = title) {
        SwitchRow(
            when {
                !on -> "Отключено — не записывать"
                start == end -> "Ошибка: начало и конец совпадают"
                else -> "Записывать ${fmt(start)}–${fmt(end)}"
            },
            on,
            onChange = onToggle,
        )
        if (on) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Нажатие открывает часы — никаких порогов, любая минута.
                BigTimeButton("Начало", fmt(start), color, Modifier.weight(1f)) { pickTime(start) { onChange(it, end) } }
                Text("—", color = textDim)
                BigTimeButton("Конец", fmt(end), color, Modifier.weight(1f)) { pickTime(end) { onChange(start, it) } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallTonalButton("−30 мин") { onChange(step(start, -30), end); onCommit() }
                SmallTonalButton("+30 мин") { onChange(start, step(end, 30)); onCommit() }
            }
            Hint("Нажмите на любое из времён — откроются часы. Минуты любые: 07:10, 07:25, 17:20.")
        }
    }
}

/** Крупная кнопка времени: «Начало 07:10» → открываются часы. */
@Composable
private fun BigTimeButton(label: String, value: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(surface2)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Schedule, null, Modifier.size(16.dp), tint = color)
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = textDim)
        }
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.headlineSmall, color = textMain)
    }
}

@Composable
private fun TimeChip(label: String, value: String, color: Color, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Schedule, null, Modifier.size(16.dp), tint = color)
        Spacer(Modifier.width(6.dp))
        Text("$label $value", style = MaterialTheme.typography.titleSmall, color = textMain)
    }
}

private fun step(value: Int, delta: Int): Int = ((value + delta) % (24 * 60) + 24 * 60) % (24 * 60)

fun fmt(min: Int): String = "%02d:%02d".format(min / 60 % 24, min % 60)

/** Короткое описание расписания для главного экрана. */
fun scheduleSummary(s: info.dspin.app.data.Settings): String {
    if (!s.scheduleEnabled) return "Расписание выключено"
    val wd = if (s.weekdayOn) "будни ${fmt(s.weekdayStartMin)}–${fmt(s.weekdayEndMin)}" else "будни выкл."
    val we = if (s.weekendOn) "выходные ${fmt(s.weekendStartMin)}–${fmt(s.weekendEndMin)}" else "выходные выкл."
    return "$wd · $we"
}
