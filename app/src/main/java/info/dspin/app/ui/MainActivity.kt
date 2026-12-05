package info.dspin.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import info.dspin.app.AppState
import info.dspin.app.record.RecordingService

class MainActivity : FragmentActivity() {

    val vm: AppState by viewModels { object : androidx.lifecycle.ViewModelProvider.Factory {
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
            @Suppress("UNCHECKED_CAST")
            return AppState(application as info.dspin.app.App) as T
        }
    } }

    private lateinit var permLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>

    private fun hasMic(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hasSms(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /** Запросить разрешения на микрофон и уведомления; [onDone] — что делать после ответа. */
    fun requestMic(onDone: (Boolean) -> Unit = {}) {
        val need = ArrayList<String>()
        if (!hasMic()) need.add(Manifest.permission.RECORD_AUDIO)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Bluetooth-микрофон и точные будильники: спрашиваем сразу, чтобы потом не мешать.
        if (android.os.Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            need.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (need.isEmpty()) {
            onDone(true)
            return
        }
        pendingAfterPerm = onDone
        permLauncher.launch(need.distinct().toTypedArray())
    }

    private var pendingAfterPerm: ((Boolean) -> Unit)? = null

    /** Запросить разрешения на SMS (для расшифровки сообщений), если пользователь сам захочет. */
    fun requestSms() {
        if (hasSms()) return
        permLauncher.launch(arrayOf(Manifest.permission.READ_SMS))
    }

    /** Включить запись: при отсутствии разрешения сначала спрашиваем его. */
    /** Записать сейчас — разово, вопреки расписанию (кнопка «Записать сейчас»). */
    fun startRecordingNow() {
        if (hasMic()) {
            RecordingService.startNow(this)
        } else {
            requestMic { granted -> if (granted) RecordingService.startNow(this) }
        }
    }
    fun startRecordingWithPermission() {
        if (hasMic()) {
            RecordingService.requestStart(this)
        } else {
            requestMic { granted -> if (granted) RecordingService.requestStart(this) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val mic = hasMic()
            val smsRequested = result.containsKey(Manifest.permission.READ_SMS)
            // Разрешение на SMS выдали — сразу подхватываем сообщения в память.
            pendingAfterPerm?.invoke(mic || !result.containsKey(Manifest.permission.RECORD_AUDIO) || mic)
            pendingAfterPerm = null
        }
        info.dspin.app.pipeline.Pipeline.get(this).ensureStarted()
        if (savedInstanceState == null && !hasMic()) requestMic()
        val openAction = intent?.getStringExtra("action")
        val activity = this
        setContent {
            DsPinTheme {
                // Фон под всеми экранами — цвет активной темы (светлый/тёмный).
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(bg),
                ) { DsPinApp(vm, activity, openAction) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}

object Routes {
    const val HOME = "home"
    const val CHAT = "chat"
    const val MEMORY = "memory"
    const val SETTINGS = "settings"
    const val MEETINGS = "meetings"
    const val SEARCH = "search"
    const val SCHEDULE = "schedule"
    const val BACKUP = "backup"
    const val REMINDERS = "reminders"
    const val MEETING = "meeting/{id}"
    fun meeting(id: Long) = "meeting/$id"
}

@Composable
fun DsPinApp(vm: AppState, activity: MainActivity, openAction: String?) {
    val nav: NavHostController = rememberNavController()
    var clearConfirm by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val record by vm.recordState.collectAsStateWithLifecycle()

    LaunchedEffect(openAction) {
        if (openAction == "start") activity.startRecordingWithPermission()
        if (openAction == "reminders") nav.navigate(Routes.REMINDERS) { launchSingleTop = true }
    }

    LaunchedEffect(Unit) {
        if (vm.settings.apiKey.isBlank()) {
            nav.navigate(Routes.SETTINGS) { launchSingleTop = true }
        }
    }

    /**
     * «Назад» из любого экрана ведёт на главную страницу, и только с неё приложение закрывается.
     * Это относится и к системной кнопке, и к стрелке в шапке экранов.
     */
    fun backToHome() {
        nav.popBackStack(Routes.HOME, inclusive = false)
    }

    // Перехватываем «Назад» ТОЛЬКО не на главной: там он ведёт на главную,
    // а с самой главной системная кнопка закрывает приложение.
    // Состояние берём из потока (currentBackStackEntryAsState) — так оно всегда свежее.
    val backEntry = nav.currentBackStackEntryAsState().value
    val onHome = backEntry?.destination?.route == Routes.HOME
    BackHandler(enabled = !onHome) {
        backToHome()
    }

    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(
                vm = vm,
                record = record,
                onOpenChat = { nav.navigate(Routes.CHAT) },
                onOpenMeetings = { nav.navigate(Routes.MEETINGS) },
                onOpenMemory = { nav.navigate(Routes.MEMORY) },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onStart = { activity.startRecordingWithPermission() },
                onStartNow = { activity.startRecordingNow() },
                onManual = { on -> RecordingService.manual(activity, on) },
                onCloseDay = { RecordingService.closeDay(activity) },
                onProcessNow = { RecordingService.processNow(activity) },
                onOpenMeeting = { id -> nav.navigate(Routes.meeting(id)) },
                onOpenSearch = { nav.navigate(Routes.SEARCH) },
                onOpenSchedule = { nav.navigate(Routes.SCHEDULE) },
                onOpenReminders = { nav.navigate(Routes.REMINDERS) },
                onClearAll = { clearConfirm = true },
                onOpenBackup = { nav.navigate(Routes.BACKUP) },
            )
        }
        composable(Routes.REMINDERS) {
            RemindersScreen(vm = vm, onBack = { backToHome() })
        }

        composable(Routes.BACKUP) {
            BackupScreen(vm = vm, onBack = { backToHome() })
        }

        composable(Routes.SCHEDULE) {
            ScheduleScreen(vm = vm, onBack = { backToHome() })
        }

        composable(Routes.SEARCH) {
            SearchScreen(
                vm = vm,
                onBack = { backToHome() },
                onOpenMeeting = { id -> nav.navigate(Routes.meeting(id)) },
                onOpenChat = { nav.navigate(Routes.CHAT) },
            )
        }

        composable(Routes.CHAT) {
            ChatScreen(vm = vm, onBack = { backToHome() })
        }

        composable(Routes.MEMORY) {
            MemoryScreen(vm = vm, onBack = { backToHome() })
        }

        composable(Routes.MEETINGS) {
            MeetingsScreen(vm = vm, onBack = { backToHome() }, onOpen = { id -> nav.navigate(Routes.meeting(id)) })
        }

        composable(Routes.MEETING) { entry ->
            val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
            MeetingScreen(vm = vm, id = id, onBack = { backToHome() })
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                vm = vm,
                activity = activity,
                onBack = { backToHome() },
                onOpenSchedule = { nav.navigate(Routes.SCHEDULE) },
            )
        }
    }
    if (clearConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { clearConfirm = false },
            containerColor = surface,
            titleContentColor = textMain,
            textContentColor = textDim,
            title = { androidx.compose.material3.Text("Очистить все записи?") },
            text = {
                androidx.compose.material3.Text(
                    "Удалятся все разговоры, стенограммы, конспекты, память, чат и напоминания, " +
                        "а также аудио с телефона. Настройки, ключ DeepSeek и скачанная модель останутся. " +
                        "Отменить это нельзя.",
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    clearConfirm = false
                    vm.clearAll()
                }) { androidx.compose.material3.Text("Очистить", color = rec) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { clearConfirm = false }) {
                    androidx.compose.material3.Text("Отмена", color = accentSoft)
                }
            },
        )
    }
}