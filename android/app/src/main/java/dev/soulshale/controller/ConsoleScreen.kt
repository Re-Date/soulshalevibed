package dev.soulshale.controller

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun ConsoleScreen(
    state: EngineState,
    logs: List<String>,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var input by rememberSaveable { mutableStateOf("") }
    val canSend = state.phase == EnginePhase.RUNNING || state.phase == EnginePhase.STARTING || state.phase == EnginePhase.SLEEPING

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            try {
                listState.scrollToItem(logs.lastIndex)
            } catch (_: Exception) {
            }
        }
    }

    fun send() {
        val line = input.trim()
        if (line.isEmpty()) return
        if (!ServerEngine.isRunning()) {
            onMessage("Сервер не запущен")
            return
        }
        input = ""
        ServerEngine.appendLog("> $line")
        scope.launch {
            try {
                val feedback = ServerEngine.runCommand(line)
                feedback.forEach { ServerEngine.appendLog(it) }
            } catch (e: Exception) {
                ServerEngine.appendLog("[ошибка] ${e.message}")
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (state.connected) "Соединение с сервером установлено" else "Ожидание соединения с сервером…",
                style = MaterialTheme.typography.bodySmall,
                color = if (state.connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { ServerEngine.clearLogs() }) {
                Text("Очистить")
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(logs) { _, line ->
                val clean = stripFormatting(line)
                val color = when {
                    clean.contains("ERROR") || clean.contains("FATAL") || clean.startsWith("[ошибка]") -> MaterialTheme.colorScheme.error
                    clean.contains("WARN") -> MaterialTheme.colorScheme.tertiary
                    clean.startsWith(">") -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Text(
                    text = clean,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = color,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                enabled = canSend,
                placeholder = { Text(if (canSend) "Команда сервера…" else "Сервер не запущен") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
            )
            IconButton(onClick = { send() }, enabled = canSend && input.isNotBlank()) {
                Icon(Icons.Filled.Send, contentDescription = "Отправить")
            }
        }
    }
}
