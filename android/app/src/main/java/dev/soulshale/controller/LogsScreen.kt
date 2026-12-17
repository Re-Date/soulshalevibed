package dev.soulshale.controller

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LogsScreen(
    logs: List<String>,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var fileLines by remember { mutableStateOf<List<String>?>(null) }
    val shown = fileLines ?: logs

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        try {
                            val lines = withContext(Dispatchers.IO) {
                                val f = ServerEngine.latestLogFile()
                                if (f.isFile) f.readLines().takeLast(2000) else emptyList()
                            }
                            fileLines = lines
                            onMessage(if (lines.isEmpty()) "logs/latest.log пуст или ещё не создан" else "Загружено строк: ${lines.size}")
                        } catch (e: Exception) {
                            onMessage("Не удалось прочитать лог: ${e.message}")
                        }
                    }
                },
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Text("  latest.log")
            }
            if (fileLines != null) {
                TextButton(onClick = { fileLines = null }) { Text("Текущий поток") }
            }
            if (fileLines == null) {
                TextButton(onClick = { ServerEngine.clearLogs() }) { Text("Очистить") }
            }
        }
        Text(
            text = if (fileLines != null) "Файл logs/latest.log · строк: ${shown.size}" else "Поток вывода сервера · строк: ${shown.size}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        if (shown.isEmpty()) {
            Text(
                "Логов пока нет.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(shown) { _, line ->
                    Text(
                        text = stripFormatting(line),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}
