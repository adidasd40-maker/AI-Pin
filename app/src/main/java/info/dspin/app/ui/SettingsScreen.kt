package info.dspin.app.ui

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.dspin.app.AppState
import info.dspin.app.BuildConfig
import info.dspin.app.asr.LocalAsr
import info.dspin.app.data.Fmt
import info.dspin.app.record.RecordingService
import info.dspin.app.sms.SmsReader

/** Каталог русских офлайн-моделей для экрана настроек. */
val LocalAsrCatalog: List<info.dspin.app.asr.ModelSpec> = info.dspin.app.asr.ModelSpec.ALL
@Composable
fun SettingsScreen(vm: AppState, activity: MainActivity, onBack: () -> Unit, onOpenSchedule: () -> Unit = {}) {
    val ctx = LocalContext.current
    val s = vm.settings
    var key by remember { mutableStateOf(s.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    var profile by remember { mutableIntStateOf(s.profile) }
    val hasKey by vm.hasKey.collectAsStateWithLifecycle()
    var autoStart by remember { mutableStateOf(s.autoStart) }
    var diarize by remember { mutableStateOf(s.diarize) }
    var wifiOnly by remember { mutableStateOf(s.wifiOnly) }
    var biometric by remember { mutableStateOf(s.biometricLock) }
    var retention by remember { mutableIntStateOf(s.retentionDays) }
    var threshold by remember { mutableFloatStateOf(s.thresholdDb) }
    var confirmClear by remember { mutableStateOf(false) }
    val bytes by vm.totalBytes().collectAsStateWithLifecycle(initialValue = 0L)
    val record by vm.recordState.collectAsStateWithLifecycle()
    val pipeline by vm.pipelineState.collectAsStateWithLifecycle()
    val sms = remember { SmsReader(ctx) }
    val model by vm.modelState().collectAsStateWithLifecycle()
    var localReadyState by remember { mutableStateOf(vm.localModelReady()) }
    LaunchedEffect(model.done) { if (model.done) localReadyState = vm.localModelReady() }
    LaunchedEffect(model.downloading) { if (!model.downloading) localReadyState = vm.localModelReady() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp),
    ) {
        item { BackRow("Настройки", onBack) }

        item {
            Box16 {
                SectionCard(title = "DeepSeek") {
                    Hint(
                        "Вставьте свой API-ключ DeepSeek (platform.deepseek.com → API Keys). " +
                            "Ключ хранится только на этом телефоне. Через него разбираются разговоры: конспекты, память и ответы на вопросы.",
                    )
                    DarkField(
                        value = key,
                        onValueChange = { key = it.trim() },
                        label = "API-ключ",
                        placeholder = "sk-…",
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailing = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    "Показать",
                                    tint = textDim,
                                )
                            }
                        },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Button(
                            onClick = {
                                vm.saveKey(key)
                                testResult = null
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                        ) { Text("Сохранить") }
                        SmallTonalButton(
                            text = if (testing) "Проверяю…" else "Проверить",
                            enabled = key.isNotBlank() && !testing,
                            onClick = {
                                testing = true
                                testResult = null
                                vm.saveKey(key)
                                vm.testKey { ok2, msg ->
                                    testing = false
                                    testResult = ok2 to msg
                                }
                            },
                        )
                    }
                    testResult?.let { (okay, msg) ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = if (okay) ok else rec)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(
                            when {
                                !hasKey -> warn
                                testResult?.first == false -> rec
                                else -> ok
                            },
                            8,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                !hasKey -> "Ключ не введён — записи копятся на телефоне без расшифровки"
                                testResult?.first == false -> "DeepSeek отклонил ключ — проверьте его на platform.deepseek.com"
                                testResult?.first == true -> "Ключ принят DeepSeek"
                                else -> "Ключ сохранён. Нажмите «Проверить», чтобы убедиться."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = textDim,
                        )
                    }
                    Column {
                        SectionTitle("Адрес API")
                        Spacer(Modifier.padding(top = 4.dp))
                        DarkField(
                            value = s.baseUrl,
                            onValueChange = { s.baseUrl = it },
                            label = "https://api.deepseek.com",
                        )
                        // Предупреждаем, если адрес не официальный: ключ уйдёт на него.
                        val custom = s.baseUrl.isNotBlank() &&
                            !s.baseUrl.trim().trimEnd('/').equals(
                                info.dspin.app.data.Settings.DEFAULT_BASE_URL.trimEnd('/'),
                                ignoreCase = true,
                            )
                        if (custom) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                if (!s.baseUrl.trim().startsWith("https://", ignoreCase = true)) {
                                    "Адрес не https — ключ не будет отправлен, используется официальный адрес DeepSeek."
                                } else {
                                    "Свой адрес: ключ DeepSeek будет отправлен на него. Указывайте только доверенный сервер."
                                },
                                color = if (s.baseUrl.trim().startsWith("https://", ignoreCase = true)) warn else rec,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }

        item {
            Box16 {
                SectionCard(title = "Запись") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            scheduleSummary(s),
                            style = MaterialTheme.typography.bodySmall,
                            color = textDim,
                            modifier = Modifier.weight(1f),
                        )
                        SmallTonalButton("Расписание") { onOpenSchedule() }
                    }
                    Text(
                        if (record.running) "Запись идёт · микрофон включён" else "Запись выключена",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (record.running) ok else textDim,
                    )
                    SwitchRow("Включать при запуске телефона", autoStart) {
                        autoStart = it
                        s.autoStart = it
                    }
                    SectionTitle("Энергосбережение телефона")
                    Hint(
                        "Чтобы запись не останавливалась ночью, разрешите AI Пин работать в фоне без ограничений " +
                            "и исключите его из оптимизации батареи.",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallTonalButton("Батарея", modifier = Modifier.weight(1f)) { openBatterySettings(ctx) }
                        SmallTonalButton("Разрешения", modifier = Modifier.weight(1f)) { openAppSettings(ctx) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallTonalButton(
                            if (record.running) "Выключить запись" else "Включить запись",
                            modifier = Modifier.weight(1f),
                        ) {
                            if (record.running) RecordingService.stop(ctx) else activity.startRecordingWithPermission()
                        }
                    }
                    if (record.micRestarts > 0) {
                        Hint("Перезапусков микрофона: ${record.micRestarts}")
                    }
                    SectionTitle("Порог чувствительности: ${threshold.toInt()} дБ")
                    Slider(
                        value = threshold,
                        onValueChange = { threshold = it },
                        onValueChangeFinished = { s.thresholdDb = threshold },
                        valueRange = -70f..-30f,
                        colors = SliderDefaults.colors(
                            thumbColor = accent,
                            activeTrackColor = accent,
                            inactiveTrackColor = surface3,
                        ),
                    )
                    Hint("Ниже — ловим шёпот и речь вдали, но больше лишних звуков. Выше — только громкую речь рядом.")
                }
            }
        }

        item {
            Box16 {
                // Главный выбор: чем расшифровывать речь.
                SectionCard(title = "Чем расшифровывать речь") {
                    Hint(
                        "Выберите один вариант — он будет использоваться для всех новых записей. " +
                            "Смена действует сразу, специально ничего переделывать не нужно.",
                    )
                    var useDeepSeek by remember { mutableStateOf(vm.asrUsesDeepSeek()) }
                    // Офлайн-модель
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (!useDeepSeek) highlight else surface2)
                            .clickable {
                                useDeepSeek = false
                                vm.setAsrEngine(false)
                            }
                            .padding(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.RadioButton(
                                selected = !useDeepSeek,
                                onClick = {
                                    useDeepSeek = false
                                    vm.setAsrEngine(false)
                                },
                                colors = androidx.compose.material3.RadioButtonDefaults.colors(
                                    selectedColor = accent,
                                    unselectedColor = textDim,
                                ),
                            )
                            Spacer(Modifier.width(4.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Модель на телефоне (бесплатно)", style = MaterialTheme.typography.titleSmall, color = textMain)
                                Text(
                                    "Без интернета и без оплаты. Слышимость русской речи — хорошая.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textDim,
                                )
                            }
                            if (vm.isModelInstalled(vm.chosenModel())) {
                                Dot(ok, 8)
                            } else {
                                Dot(textDim, 8)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    // DeepSeek
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (useDeepSeek) highlight else surface2)
                            .clickable {
                                useDeepSeek = true
                                vm.setAsrEngine(true)
                            }
                            .padding(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.RadioButton(
                                selected = useDeepSeek,
                                onClick = {
                                    useDeepSeek = true
                                    vm.setAsrEngine(true)
                                },
                                colors = androidx.compose.material3.RadioButtonDefaults.colors(
                                    selectedColor = accent,
                                    unselectedColor = textDim,
                                ),
                            )
                            Spacer(Modifier.width(4.dp))
                            Column(Modifier.weight(1f)) {
                                Text("DeepSeek · ${info.dspin.app.pipeline.DeepSeek.MODEL_LABEL} (платно)", style = MaterialTheme.typography.titleSmall, color = textMain)
                                Text(
                                    "Нужен ключ DeepSeek и интернет. Каждая фраза оплачивается по тарифу DeepSeek.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textDim,
                                )
                            }
                            if (vm.settings.apiKey.isNotBlank()) {
                                Dot(ok, 8)
                            } else {
                                Dot(warn, 8)
                            }
                        }
                    }
                    if (useDeepSeek && vm.settings.apiKey.isBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Ключ DeepSeek не задан — расшифровка не пойдёт, пока не вставите ключ ниже.",
                            style = MaterialTheme.typography.bodySmall,
                            color = warn,
                        )
                    }
                }

                SectionCard(title = "Чем распознавать речь") {
                    Hint(
                        "Выберите один вариант — им и будет расшифровываться речь. " +
                            "GigaAM и Zipformer работают на телефоне бесплатно и без сети, " +
                            "DeepSeek распознаёт по сети и требует ключ.",
                    )
                    // Каталог: каждая модель — карточка с выбором.
                    // Офлайн-модели скачиваются, DeepSeek работает по сети без скачивания.
                    for (spec in LocalAsrCatalog) {
                        val online = spec.online
                        val installed = if (online) vm.settings.apiKey.isNotBlank() else vm.isModelInstalled(spec)
                        // Выбор одного варианта снимает выбор другого: движок один.
                        val chosen = if (online) vm.asrUsesDeepSeek() else (!vm.asrUsesDeepSeek() && vm.chosenModel().dir == spec.dir)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (chosen) highlight else surface2)
                                .clickable {
                                    if (online) vm.setAsrEngine(true) else {
                                        vm.setAsrEngine(false)
                                        vm.selectModel(spec)
                                    }
                                }
                                .padding(12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.RadioButton(
                                    selected = chosen,
                                    onClick = {
                                        if (online) vm.setAsrEngine(true) else {
                                            vm.setAsrEngine(false)
                                            vm.selectModel(spec)
                                        }
                                    },
                                    colors = androidx.compose.material3.RadioButtonDefaults.colors(
                                        selectedColor = accent,
                                        unselectedColor = textDim,
                                    ),
                                )
                                Spacer(Modifier.width(4.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(spec.title, style = MaterialTheme.typography.titleSmall, color = textMain)
                                    Text(
                                        if (online) {
                                            if (installed) "По сети · ключ задан" else "По сети · нужен ключ DeepSeek"
                                        } else {
                                            "Русский · ${spec.sizeMb} МБ" + if (installed) " · скачана" else ""
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (installed) ok else textDim,
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(spec.description, style = MaterialTheme.typography.bodySmall, color = textDim)
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (online) {
                                    // Ничего не скачиваем: только подсказка про ключ.
                                    if (!installed) {
                                        SmallTonalButton("Вставить ключ") { onOpenSchedule(); }
                                        Spacer(Modifier.width(8.dp))
                                        Hint("Ключ вводится в разделе DeepSeek выше")
                                    }
                                } else if (installed) {
                                    SmallTonalButton("Удалить") { vm.deleteLocalModel(spec) }
                                } else if (model.downloading && chosen) {
                                    SmallTonalButton("Остановить") { vm.modelDownloader.cancel() }
                                } else {
                                    SmallTonalButton("Скачать ${spec.sizeMb} МБ") { vm.startModelDownload(spec) }
                                }
                                Spacer(Modifier.width(8.dp))
                                if (chosen && installed) {
                                    Dot(ok, 8)
                                    Spacer(Modifier.width(6.dp))
                                    Text("используется", style = MaterialTheme.typography.bodySmall, color = ok)
                                }
                            }
                        }
                    }
                    if (model.downloading) {
                        Spacer(Modifier.height(6.dp))
                        ProgressLine(model.progress, accentSoft)
                        Hint(
                            "Скачиваю: ${(model.bytesDone / 1024 / 1024)} из ${(model.bytesTotal / 1024 / 1024)} МБ" +
                                if (model.speedKbps > 0) " · ${model.speedKbps} КБ/с" else "",
                        )
                    }
                    if (model.error.isNotBlank()) Text(model.error, style = MaterialTheme.typography.bodySmall, color = rec)
                    Hint(
                        "Без модели расшифровка идёт через DeepSeek и тратит деньги. " +
                            "Можно держать скачанными обе и переключаться.",
                    )
                }
            }
        }

        item {
            Box16 {

                // Откуда писать звук — отдельная настройка, потому что наушники могут быть
                // подключены, а писать всё равно нужно с телефона.
                val ctx = androidx.compose.ui.platform.LocalContext.current
                var btMic by remember { mutableStateOf(vm.settings.useBluetoothMic) }
                var headset by remember { mutableStateOf<info.dspin.app.record.BluetoothAudio.Headset?>(info.dspin.app.record.BluetoothAudio.connectedHeadset(ctx)) }
                // Обновляем статус при входе на экран и при включении тумблера.
                LaunchedEffect(btMic) {
                    headset = info.dspin.app.record.BluetoothAudio.connectedHeadset(ctx)
                }
                val permLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    if (granted) {
                        vm.setBluetoothMic(true)
                        btMic = true
                    }
                }
                SectionCard(title = "Откуда писать звук") {
                    SwitchRow(
                        "Писать с Bluetooth-наушников",
                        btMic,
                        subtitle = if (btMic) {
                            if (headset != null) "Подключены: ${headset!!.name}" else "Наушники не подключены — пишем с телефона"
                        } else {
                            "Выключено: пишем с микрофона телефона, даже если наушники подключены"
                        },
                    ) { on ->
                        if (on && android.os.Build.VERSION.SDK_INT >= 31 &&
                            androidx.core.content.ContextCompat.checkSelfPermission(
                                ctx,
                                android.Manifest.permission.BLUETOOTH_CONNECT,
                            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) {
                            // Без разрешения не увидеть подключённые наушники.
                            permLauncher.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
                        } else {
                            vm.setBluetoothMic(on)
                            btMic = on
                        }
                    }
                    Hint(
                        "Включено: если наушники подключены — пишем с их микрофона (звук идёт по каналу " +
                            "гарнитуры), отключили — автоматически с телефона. Выключено: всегда с телефона.",
                    )
                    if (btMic && headset == null) {
                        Hint("Сейчас Bluetooth-наушники не подключены. Можно включить заранее — " +
                            "запись сама переключится, когда наушники подключатся.")
                    }
                }
            }
        }

        item {
            Box16 {
                SectionCard(title = "Распознавание") {
                    SectionTitle("Как часто режется речь")
                    // Оплата зависит от выбранного способа расшифровки:
                    // офлайн-модель бесплатна, DeepSeek списывает за каждый блок аудио.
                    val paidAsr = vm.asrUsesDeepSeek()
                    val hasKeyNow = vm.settings.apiKey.isNotBlank()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Экономично", "Баланс", "Быстро").forEachIndexed { i, label ->
                            SegmentChip(label, profile == i) {
                                profile = i
                                s.profile = i
                            }
                        }
                    }
                    when {
                        paidAsr && hasKeyNow -> Hint(
                            "Деньги экономит «Экономично»: речь режется на блоки до 110 секунд, и DeepSeek " +
                                "оплачивается за каждый блок. Меньше блоков — меньше списание. " +
                                "«Быстро» (до 35 с) — стенограмма почти сразу, но за день выходит дороже.",
                        )
                        paidAsr -> Hint(
                            "Ключ DeepSeek не введён — расшифровка не идёт. Вставьте ключ выше: " +
                                "тогда «Экономично» будет тратить меньше всего (блоки до 110 с вместо 35 с).",
                        )
                        else -> Hint(
                            "Сейчас расшифровка идёт моделью на телефоне — она бесплатна, и эта настройка " +
                                "денег не меняет. Она важна только для DeepSeek: «Экономично» — блоки до 110 с " +
                                "(оплачивается каждый блок, поэтому дешевле), «Быстро» — до 35 с (стенограмма " +
                                "почти сразу, но дороже).",
                        )
                    }
                    SwitchRow("Расшифровывать только по Wi-Fi", wifiOnly) {
                        wifiOnly = it
                        s.wifiOnly = it
                    }
                    var filterBroadcast by remember { mutableStateOf(s.filterBroadcast) }
                    SwitchRow(
                        "Не расшифровывать телевизор и радио",
                        filterBroadcast,
                        subtitle = if (filterBroadcast) {
                            "Эфир, музыка и ровный шум отбрасываются сразу — токены не тратятся"
                        } else {
                            "Выключено: всё услышанное уходит на расшифровку"
                        },
                    ) { on ->
                        filterBroadcast = on
                        s.filterBroadcast = on
                    }
                    Hint(
                        "Фильтр работает на телефоне и бесплатно: речь рядом " +
                            "меняет громкость волнами и делает паузы, а телевизор звучит ровно. " +
                            "Если какой-то разговор пропал — выключите эту опцию.",
                    )
                    SwitchRow(
                        "Разбивать на голоса (кто говорит 1, 2, 3)",
                        diarize,
                        subtitle = "Считается на телефоне, без сети и без дополнительной оплаты",
                    ) {
                        diarize = it
                        s.diarize = it
                    }
                    SmallTonalButton("Добавить свой голос / голоса людей") {
                        // открывается на главном экране иконкой микрофона
                        onBack()
                    }
                    Hint("Очередь: ${pipeline.pending} · в работе: ${pipeline.transcribing} · ошибок: ${pipeline.errors}")
                    if (pipeline.lastError.isNotBlank()) {
                        Text(pipeline.lastError, style = MaterialTheme.typography.bodySmall, color = rec)
                    }
                }
            }
        }

        item {
            Box16 {
                SectionCard(title = "Хранение и приватность") {
                    Hint("Аудио хранится на телефоне: ${Fmt.size(bytes)}")
                    SectionTitle("Хранить аудио (дней)")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Slider(
                            value = retention.toFloat(),
                            onValueChange = { retention = it.toInt() },
                            onValueChangeFinished = { s.retentionDays = retention },
                            valueRange = 0f..30f,
                            steps = 29,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = accent,
                                activeTrackColor = accent,
                                inactiveTrackColor = surface3,
                            ),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (retention == 0) "бессрочно" else "$retention дн.",
                            style = MaterialTheme.typography.titleSmall,
                            color = textMain,
                        )
                    }
                    SwitchRow("Защита приложения отпечатком/лицом", biometric) { on ->
                        if (!on) {
                            biometric = false
                            s.biometricLock = false
                            return@SwitchRow
                        }
                        confirmBiometric(activity) { okay ->
                            if (okay) {
                                biometric = true
                                s.biometricLock = true
                            }
                        }
                    }
                    Hint("Срок хранения влияет только на звук. Текст расшифровки и память хранятся, пока вы их не удалите.")
                    TextButton(onClick = { confirmClear = true }) { Text("Удалить все записи", color = rec) }
                }
            }
        }

        item {
            Box16 {
                SectionCard(title = "Сообщения") {
                    val canRead = sms.hasPermission()
                    Hint(if (canRead) "Доступ к SMS разрешён." else "Доступ к SMS не разрешён — сообщения не читаются.")
                    Hint(
                        "Android запрещает сторонним приложениям молча отправлять SMS, поэтому ответы на сообщения " +
                            "готовятся в приложении и отправляются только с подтверждением.",
                    )
                    SmallTonalButton("Разрешить чтение SMS") { activity.requestSms() }
                }
            }
        }

        item {
            Box16 {
                SectionCard(title = "О приложении") {
                    Hint(
                        "AI Пин — замена носимого устройства: телефон вместо диктофона, это приложение вместо внутренностей, " +
                            "DeepSeek вместо Алисы AI. Запись, распознавание, конспект встреч и память работают без сторонних " +
                            "сервисов, кроме API DeepSeek.",
                    )
                    Hint("Версия ${BuildConfig.VERSION_LABEL} · офлайн-модели: GigaAM v3, Zipformer RU")
                    Hint("Разработчик: ${androidx.compose.ui.res.stringResource(info.dspin.app.R.string.app_developer)}")
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = surface,
            titleContentColor = textMain,
            textContentColor = textDim,
            title = { Text("Удалить все записи?") },
            text = { Text("Удалятся все разговоры, стенограммы, конспекты, память, чат и напоминания, а также аудио и сохранённые голоса. Настройки, ключ DeepSeek и скачанная модель останутся. Отменить это нельзя.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    vm.clearAll { onBack() }
                }) { Text("Удалить", color = rec) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Отмена", color = accentSoft) } },
        )
    }
}

@Composable
private fun Box16(content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { content() }
}

@Composable
fun SegmentChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) accent else surface3)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = if (selected) Color.White else textMain,
        )
    }
}

private fun confirmBiometric(activity: FragmentActivity, onResult: (Boolean) -> Unit) {
    val manager = BiometricManager.from(activity)
    val can = manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
    if (can != BiometricManager.BIOMETRIC_SUCCESS) {
        onResult(false)
        return
    }
    val prompt = BiometricPrompt(
        activity,
        androidx.core.content.ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(false)
        },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Защита AI Пин")
        .setSubtitle("Подтвердите, чтобы включить защиту записей")
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        .build()
    prompt.authenticate(info)
}
