package info.dspin.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.dspin.app.AppState
import info.dspin.app.backup.CloudBackup

/**
 * Раздел «Резерв»: копия в память телефона или на Яндекс.Диск.
 *
 * Порядок, как в инструкции: подключить Диск → создать копию → сохранить код восстановления.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(vm: AppState, onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = vm.settings
    val state by vm.backupState.collectAsStateWithLifecycle()
    var codeDialog by remember { mutableStateOf(false) }
    var restoreTarget by remember { mutableStateOf<CloudBackup?>(null) }
    var restoreCode by remember { mutableStateOf("") }
    var showCode by remember { mutableStateOf(false) }

    // Данные о содержимом подтягиваем при открытии экрана: иначе счётчики остаются нулями.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        vm.refreshBackupInfo()
        vm.refreshCloud()
    }

    // Сохранение файла копии туда, куда выберет пользователь (Файлы, другой диск, почта).
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        if (uri != null) vm.saveBackupTo(uri)
    }

    // Открытие файла копии для восстановления.
    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) vm.openBackupFile(uri)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        BackRow("Резерв", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // --- Что внутри приложения ---
            item {
                SectionCard(title = "Что будет сохранено") {
                    val c = state.contents
                    Hint("разговоров: ${c.meetings} · реплик: ${c.segments}")
                    Hint("голосов: ${c.speakers} · памяти: ${c.memories} · напоминаний: ${c.reminders}")
                    Hint("аудио: ${c.audioFiles} файлов, ${info.dspin.app.data.Fmt.size(c.audioBytes)}")
                    Spacer(Modifier.height(8.dp))
                    // Свой переключатель: общий SwitchRow требует других параметров.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Сохранять аудио",
                            color = textMain,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        androidx.compose.material3.Switch(
                            checked = settings.backupWithAudio,
                            onCheckedChange = { on ->
                                settings.backupWithAudio = on
                                vm.refreshBackupInfo()
                            },
                        )
                    }
                    if (!settings.backupWithAudio) {
                        Hint("Без аудио копия весит меньше: восстановятся тексты, голоса и память, но не звук.")
                    }
                }
            }

            // --- Яндекс.Диск ---
            item {
                SectionCard(title = "Яндекс.Диск") {
                    val connected = settings.yandexToken.isNotBlank()
                    if (connected) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(ok, 10)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Подключён" + if (settings.yandexLogin.isNotBlank()) ": ${settings.yandexLogin}" else "",
                                color = textMain,
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { vm.createBackup(cloud = true) },
                                enabled = !state.busy,
                            ) { Text("Создать копию") }
                            TextButton(onClick = { vm.disconnectYandex() }) { Text("Отключить", color = rec) }
                        }
                    } else {
                        Hint(
                            "Копия на Диске нужна, чтобы восстановить приложение на новом телефоне " +
                                "или после переустановки. Записывается в папку «AI Пин».",
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { vm.connectYandex(context) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                        ) { Text("Подключить Яндекс.Диск") }
                        Spacer(Modifier.height(6.dp))
                        TextButton(onClick = { codeDialog = true }) { Text("У меня есть токен", color = accentSoft) }
                    }
                    if (state.busy) {
                        Spacer(Modifier.height(8.dp))
                        ProgressLine(state.progress, accentSoft)
                        Hint(state.status)
                    } else if (state.status.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            state.status,
                            color = if (state.error) rec else ok,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            // --- Автоматическая синхронизация ---
            if (settings.yandexToken.isNotBlank()) {
                item {
                    SectionCard(title = "Автоматическая синхронизация") {
                        Hint("Выберите, когда копия уходит на Диск сама.")
                        Spacer(Modifier.height(8.dp))
                        val modes = listOf(
                            info.dspin.app.data.Settings.SYNC_MANUAL to "Только вручную",
                            info.dspin.app.data.Settings.SYNC_WIFI to "Только при Wi-Fi",
                            info.dspin.app.data.Settings.SYNC_SCHEDULE to "По расписанию",
                            info.dspin.app.data.Settings.SYNC_ALWAYS to "При любой сети",
                        )
                        for ((mode, label) in modes) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        settings.syncMode = mode
                                        vm.onSyncModeChanged()
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                androidx.compose.material3.RadioButton(
                                    selected = settings.syncMode == mode,
                                    onClick = {
                                        settings.syncMode = mode
                                        vm.onSyncModeChanged()
                                    },
                                    colors = androidx.compose.material3.RadioButtonDefaults.colors(
                                        selectedColor = accent,
                                        unselectedColor = textDim,
                                    ),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(label, color = textMain, style = MaterialTheme.typography.bodyMedium)
                            }
                        }

                        // Настройки расписания — только когда выбран этот режим.
                        if (settings.syncMode == info.dspin.app.data.Settings.SYNC_SCHEDULE) {
                            Spacer(Modifier.height(6.dp))
                            var pickTime by remember { mutableStateOf(false) }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Начало", color = textDim, modifier = Modifier.weight(1f))
                                TextButton(onClick = { pickTime = true }) {
                                    Text(
                                        "%02d:%02d".format(settings.syncStartHour, settings.syncStartMinute),
                                        color = accentSoft,
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Повторять каждые", color = textDim, modifier = Modifier.weight(1f))
                                listOf(6, 12, 24).forEach { h ->
                                    TextButton(onClick = {
                                        settings.syncPeriodHours = h
                                        vm.onSyncModeChanged()
                                    }) {
                                        Text(
                                            "${h} ч",
                                            color = if (settings.syncPeriodHours == h) accentSoft else textDim,
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                    }
                                }
                            }
                            val next = info.dspin.app.backup.SyncScheduler.minutesUntilWindow(settings)
                            if (next > 0) {
                                Hint("Следующая синхронизация через ${next / 60} ч ${next % 60} мин")
                            }
                            if (pickTime) {
                                androidx.compose.material3.TimePickerDialog(
                                    onDismissRequest = { pickTime = false },
                                    confirmButton = {
                                        TextButton(onClick = { pickTime = false }) { Text("Готово", color = accentSoft) }
                                    },
                                    title = { Text("Время синхронизации") },
                                ) {
                                    val state = androidx.compose.material3.rememberTimePickerState(
                                        initialHour = settings.syncStartHour,
                                        initialMinute = settings.syncStartMinute,
                                        is24Hour = true,
                                    )
                                    androidx.compose.material3.TimePicker(state = state)
                                    // Сохраняем при каждом изменении — так проще и надёжнее.
                                    settings.syncStartHour = state.hour
                                    settings.syncStartMinute = state.minute
                                }
                            }
                        }

                        if (settings.syncMode != info.dspin.app.data.Settings.SYNC_MANUAL) {
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Копировать сразу после изменений",
                                    color = textMain,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                androidx.compose.material3.Switch(
                                    checked = settings.syncOnChange,
                                    onCheckedChange = {
                                        settings.syncOnChange = it
                                        vm.onSyncModeChanged()
                                    },
                                )
                            }
                            val now = info.dspin.app.backup.SyncScheduler.check(context, settings)
                            Hint(if (now.allowed) "Сейчас: можно синхронизировать" else "Сейчас: ${now.reason}")
                        }
                        if (settings.lastBackupAt > 0) {
                            val d = java.text.SimpleDateFormat("d MMMM, HH:mm", java.util.Locale.forLanguageTag("ru"))
                            Hint("Последняя копия: " + d.format(java.util.Date(settings.lastBackupAt)))
                        }
                    }
                }
            }

            // --- Локальная копия ---
            item {
                SectionCard(title = "Копия в память телефона") {
                    Hint("Сохраните файл .aipinbak в Файлы, на другой диск или отправьте себе в почту.")
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { saveLauncher.launch(vm.suggestBackupFileName()) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.busy,
                        colors = ButtonDefaults.buttonColors(containerColor = surface3, contentColor = textMain),
                    ) {
                        Icon(Icons.Filled.Save, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Сохранить копию в файлы")
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { openLauncher.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Filled.Restore, null, Modifier.size(16.dp), tint = accentSoft)
                        Spacer(Modifier.width(6.dp))
                        Text("Восстановить из файла", color = accentSoft)
                    }
                }
            }

            // --- Код восстановления ---
            item {
                SectionCard(title = "Код восстановления") {
                    val code = settings.recoveryCode
                    if (code.isBlank()) {
                        Hint("Код создастся вместе с первой копией. Без него копию не открыть.")
                    } else {
                        Hint(
                            "Сохраните код отдельно — в менеджере паролей или заметках. " +
                                "Без него копию с Диска расшифровать нельзя.",
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (showCode) code else "••••-••••-••••-••••",
                                style = MaterialTheme.typography.titleMedium,
                                color = textMain,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { showCode = !showCode }) {
                                Text(if (showCode) "Скрыть" else "Показать", color = accentSoft)
                            }
                        }
                        TextButton(onClick = { vm.copyRecoveryCode(context) }) { Text("Копировать", color = accentSoft) }
                    }
                }
            }

            // --- Копии в облаке ---
            if (settings.yandexToken.isNotBlank()) {
                item {
                    SectionCard(title = "Копии в облаке") {
                        if (state.cloud.isEmpty()) {
                            Hint("На Диске пока нет копий. Нажмите «Создать копию».")
                        } else {
                            for (cb in state.cloud) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(surface2)
                                        .clickable { restoreTarget = cb }
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.Cloud, null, tint = accentSoft, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(cb.label(), color = textMain, style = MaterialTheme.typography.titleSmall)
                                        Text(cb.sizeLabel(), color = textDim, style = MaterialTheme.typography.bodySmall)
                                    }
                                    TextButton(onClick = { restoreTarget = cb }) {
                                        Text("Восстановить", color = accentSoft)
                                    }
                                    TextButton(onClick = { vm.deleteCloudBackup(cb) }) {
                                        Icon(Icons.Filled.Delete, null, tint = rec, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                        TextButton(onClick = { vm.refreshCloud() }) { Text("Обновить список", color = accentSoft) }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    // Диалог ввода токена
    if (codeDialog) {
        var token by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { codeDialog = false },
            containerColor = surface,
            titleContentColor = textMain,
            textContentColor = textDim,
            title = { Text("Токен Яндекс.Диска") },
            text = {
                Column {
                    Hint("Получите токен на oauth.yandex.ru и вставьте его здесь.")
                    Spacer(Modifier.height(8.dp))
                    DarkField(value = token, onValueChange = { token = it }, label = "Токен")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.applyYandexToken(token)
                    codeDialog = false
                }) { Text("Подключить", color = accentSoft) }
            },
            dismissButton = { TextButton(onClick = { codeDialog = false }) { Text("Отмена", color = textDim) } },
        )
    }

    // Диалог восстановления из облака
    val target = restoreTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { restoreTarget = null; restoreCode = "" },
            containerColor = surface,
            titleContentColor = textMain,
            textContentColor = textDim,
            title = { Text("Восстановить копию") },
            text = {
                Column {
                    Hint("${target.label()} · ${target.sizeLabel()}")
                    Spacer(Modifier.height(8.dp))
                    Hint("Введите код восстановления (AIPIN-…), который сохранили при создании копии.")
                    Spacer(Modifier.height(8.dp))
                    DarkField(value = restoreCode, onValueChange = { restoreCode = it }, label = "Код восстановления")
                    Spacer(Modifier.height(8.dp))
                    Hint("Текущие данные будут заменены данными из копии.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.restoreFromCloud(target, restoreCode)
                    restoreTarget = null
                    restoreCode = ""
                }) { Text("Восстановить", color = accentSoft) }
            },
            dismissButton = {
                TextButton(onClick = { restoreTarget = null; restoreCode = "" }) { Text("Отмена", color = textDim) }
            },
        )
    }
}

/** Простая строка-переключатель, если её нет в общих компонентах. */
@Composable
internal fun BackupSwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = textMain, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
