package dev.soulshale.controller

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WorldScreen(
    state: EngineState,
    onMessage: (String) -> Unit,
    onOpenFiles: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var backups by remember { mutableStateOf(ServerEngine.backupFiles()) }
    var worldExists by remember { mutableStateOf<Boolean?>(null) }
    var levelName by remember { mutableStateOf("") }
    var backupName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var lastExport by remember { mutableStateOf<String?>(null) }
    var restoreTarget by remember { mutableStateOf<File?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    val running = state.phase == EnginePhase.RUNNING
    val stopped = state.phase == EnginePhase.STOPPED || state.phase == EnginePhase.ERROR

    LaunchedEffect(refreshKey, state.phase) {
        backups = withContext(Dispatchers.IO) { ServerEngine.backupFiles() }
        try {
            val s = ServerEngine.getSettings()
            worldExists = s.optBoolean("world-exists", false)
            levelName = s.optString("level-name", "")
        } catch (_: Exception) {
        }
    }

    restoreTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!busy) restoreTarget = null },
            title = { Text("Восстановить бэкап?") },
            text = {
                Text(
                    "Текущие миры будут сохранены как бэкап before-restore, затем мир будет восстановлен из «${target.name}». Сервер должен быть остановлен.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        restoreTarget = null
                        scope.launch {
                            busy = true
                            val result = ServerEngine.restoreBackup(target.name)
                            busy = false
                            refreshKey++
                            if (result.code == 0) {
                                onMessage("Бэкап восстановлен: ${target.name}")
                            } else {
                                onMessage("Ошибка восстановления: ${result.output.trim().take(300)}")
                            }
                        }
                    },
                ) { Text("Восстановить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { restoreTarget = null }) { Text("Отмена") }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard(title = "Мир") {
            InfoRow("Папка мира", levelName.ifEmpty { "—" })
            InfoRow(
                "Мир создан",
                when (worldExists) {
                    true -> "да"
                    false -> "нет"
                    null -> "—"
                },
            )
            InfoRow("Состояние сервера", phaseTitle(state.phase))
            Text(
                text = "Папка сервера: ${ServerEngine.rootDir.absolutePath}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(
                onClick = onOpenFiles,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Просмотреть файлы сервера") }
        }

        SectionCard(title = "Действия с миром") {
            if (!running) {
                Text(
                    "Сохранение, бэкап и экспорт доступны при запущенном сервере.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                ServerEngine.saveWorld()
                                onMessage("Мир сохранён")
                            } catch (e: Exception) {
                                onMessage("Ошибка сохранения: ${e.message}")
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = running && !busy,
                    modifier = Modifier.weight(1f),
                ) { Text("Сохранить") }
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                val path = ServerEngine.exportWorld()
                                lastExport = path
                                onMessage("Экспорт готов: ${File(path).name}")
                            } catch (e: Exception) {
                                onMessage("Ошибка экспорта: ${e.message}")
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = running && !busy,
                    modifier = Modifier.weight(1f),
                ) { Text("Экспорт ZIP") }
            }
            OutlinedTextField(
                value = backupName,
                onValueChange = { backupName = it },
                label = { Text("Имя бэкапа (необязательно)") },
                placeholder = { Text("например, before-boss") },
                singleLine = true,
                enabled = running && !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    val name = backupName.trim().ifEmpty { null }
                    scope.launch {
                        busy = true
                        try {
                            val path = ServerEngine.backupWorld(name)
                            backupName = ""
                            backups = withContext(Dispatchers.IO) { ServerEngine.backupFiles() }
                            onMessage("Бэкап создан: ${File(path).name}")
                        } catch (e: Exception) {
                            onMessage("Ошибка бэкапа: ${e.message}")
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = running && !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (busy) "Подождите…" else "Создать бэкап мира") }

            lastExport?.let { path ->
                SelectionContainer {
                    Text(
                        text = "Экспорт: $path",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        SectionCard(title = "Бэкапы (${backups.size})") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = { refreshKey++ }, enabled = !busy) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Text("  Обновить")
                }
            }
            if (backups.isEmpty()) {
                Text(
                    "Бэкапов пока нет. Создайте первый бэкап при запущенном сервере.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val fmt = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }
                backups.forEach { file ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = file.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "${fmt.format(Date(file.lastModified()))} · ${fmtBytes(file.length())}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = { restoreTarget = file },
                            enabled = stopped && !busy,
                        ) { Text("Восстановить") }
                    }
                }
            }
            if (!stopped) {
                Text(
                    "Восстановление бэкапа доступно только при остановленном сервере.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

fun phaseTitle(phase: EnginePhase): String = when (phase) {
    EnginePhase.STOPPED -> "остановлен"
    EnginePhase.STARTING -> "запуск"
    EnginePhase.RUNNING -> "работает"
    EnginePhase.SLEEPING -> "спящий режим"
    EnginePhase.STOPPING -> "остановка"
    EnginePhase.ERROR -> "ошибка"
}
