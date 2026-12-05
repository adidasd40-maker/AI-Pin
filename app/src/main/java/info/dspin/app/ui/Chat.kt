package info.dspin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.dspin.app.AppState
import info.dspin.app.data.DayUtil

private val SUGGESTIONS = listOf(
    "Что мне попросили сделать 3 дня назад?",
    "О чём договорились вчера?",
    "Какие задачи я обещал выполнить?",
    "Что обсуждали с клиентами на этой неделе?",
    "О каких ценах или скидках говорили?",
    "Что было самым важным сегодня?",
)

@Composable
fun ChatScreen(vm: AppState, onBack: () -> Unit) {
    val chat by vm.chat.collectAsStateWithLifecycle()
    val messages by vm.chatMessages().collectAsStateWithLifecycle(initialValue = emptyList())
    val listState = rememberLazyListState()
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf("") }

    LaunchedEffect(messages.size, chat.sending) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size)
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        BackRow("Спросить по памяти", onBack, action = {
            if (messages.isNotEmpty()) {
                IconButton(onClick = { vm.clearChat() }) {
                    Icon(Icons.Filled.DeleteSweep, "Очистить переписку", tint = textDim)
                }
            }
        })

        if (messages.isEmpty()) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(
                    "Пин смотрит записи всех разговоров, конспекты встреч и память — и отвечает с датами и названиями встреч.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = textDim,
                )
                Spacer(Modifier.height(12.dp))
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(messages, key = { it.id }) { m ->
                val mine = m.role == "user"
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Column(
                        Modifier
                            .widthIn(max = 340.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (mine) accent else surface)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            m.content,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (mine) androidx.compose.ui.graphics.Color.White else textMain,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            DayUtil.time(m.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (mine) androidx.compose.ui.graphics.Color(0xCCFFFFFF) else textDim,
                        )
                    }
                }
            }
            if (chat.sending) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = accentSoft)
                        Spacer(Modifier.width(10.dp))
                        Text("Пин листает записи…", style = MaterialTheme.typography.bodySmall, color = textDim)
                    }
                }
            }
            if (chat.error.isNotBlank()) {
                item {
                    Text(chat.error, style = MaterialTheme.typography.bodySmall, color = rec)
                }
            }
        }

        if (messages.isEmpty()) {
            LazyRow(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                items(SUGGESTIONS) { s ->
                    AssistChip(
                        onClick = { text = s },
                        label = { Text(s, style = MaterialTheme.typography.bodySmall) },
                        leadingIcon = { Icon(Icons.Filled.AutoAwesome, null, Modifier.size(14.dp)) },
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Спросите о том, что было записано") },
                maxLines = 5,
                shape = RoundedCornerShape(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = {
                    val q = text.trim()
                    if (q.isNotBlank()) {
                        text = ""
                        focus.clearFocus()
                        vm.ask(q)
                    }
                },
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (text.isNotBlank() && !chat.sending) accent else surface2),
                enabled = text.isNotBlank() && !chat.sending,
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, "Отправить", tint = androidx.compose.ui.graphics.Color.White)
            }
        }
        if (vm.settings.apiKey.isBlank()) {
            TextButton(onClick = { vm.dismissChatError() }, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp)) {
                Text("Ключ DeepSeek не задан — ответы недоступны", color = warn)
            }
        }
    }
}
