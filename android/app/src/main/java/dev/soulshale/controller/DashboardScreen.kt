package dev.soulshale.controller

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private fun isIgnoringBattery(context: Context): Boolean {
    return try {
        val pm = context.getSystemService(PowerManager::class.java)
        pm.isIgnoringBatteryOptimizations(context.packageName)
    } catch (_: Exception) {
        false
    }
}

private fun localIpv4Addresses(): List<String> {
    return try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { !it.isLoopbackAddress && it.isSiteLocalAddress }
            .mapNotNull { it.hostAddress }
            .distinct()
    } catch (_: Exception) {
        emptyList()
    }
}

@Composable
fun DashboardScreen(
    state: EngineState,
    logs: List<String>,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenLogs: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var batteryIgnored by remember { mutableStateOf(isIgnoringBattery(context)) }
    var addresses by remember { mutableStateOf(localIpv4Addresses()) }
    val port = remember { ServerEngine.readPort() }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryIgnored = isIgnoringBattery(context)
                addresses = localIpv4Addresses()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.phase) {
        while (isActive && (state.phase == EnginePhase.RUNNING || state.phase == EnginePhase.STARTING)) {
            delay(2000)
            ServerEngine.refreshState()
        }
    }

    val statusTitle = when (state.phase) {
        EnginePhase.STOPPED -> "Сервер остановлен"
        EnginePhase.STARTING -> "Запуск сервера…"
        EnginePhase.RUNNING -> "Сервер работает"
        EnginePhase.SLEEPING -> "Спящий режим"
        EnginePhase.STOPPING -> "Остановка…"
        EnginePhase.ERROR -> "Ошибка"
    }
    val statusDetail = when (state.phase) {
        EnginePhase.RUNNING -> "Игроков: ${state.players} из ${state.maxPlayers}"
        EnginePhase.STARTING -> "Подготовка мира и загрузка данных"
        EnginePhase.STOPPING -> "Сохранение мира"
        EnginePhase.ERROR -> state.error ?: "Сервер не смог запуститься"
        EnginePhase.STOPPED -> "Нажмите «Запустить сервер», чтобы начать игру"
        EnginePhase.SLEEPING -> "Ожидание игроков"
    }
    val containerColor = when (state.phase) {
        EnginePhase.RUNNING -> MaterialTheme.colorScheme.primaryContainer
        EnginePhase.ERROR -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val onContainerColor = when (state.phase) {
        EnginePhase.RUNNING -> MaterialTheme.colorScheme.onPrimaryContainer
        EnginePhase.ERROR -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = containerColor),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = statusTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = onContainerColor,
                )
                Text(
                    text = statusDetail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = onContainerColor,
                )
                if (state.version.isNotEmpty()) {
                    Text(
                        text = buildString {
                            append(state.version)
                            if (state.mcVersion.isNotEmpty()) append(" · MC ${state.mcVersion}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = onContainerColor,
                    )
                }
                Spacer(Modifier.height(6.dp))
                when (state.phase) {
                    EnginePhase.STOPPED, EnginePhase.ERROR -> {
                        Button(
                            onClick = onStart,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(Modifier.height(0.dp))
                            Text("  Запустить сервер")
                        }
                    }
                    EnginePhase.STARTING, EnginePhase.RUNNING, EnginePhase.SLEEPING -> {
                        Button(
                            onClick = onStop,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                        ) {
                            Icon(Icons.Filled.Clear, contentDescription = null)
                            Text("  Остановить сервер")
                        }
                    }
                    EnginePhase.STOPPING -> {
                        FilledTonalButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                            Text("Остановка…")
                        }
                    }
                }
            }
        }

        SectionCard(title = "Подключение по локальной сети") {
            if (state.phase == EnginePhase.RUNNING || state.phase == EnginePhase.STARTING) {
                if (addresses.isEmpty()) {
                    Text(
                        "Нет активного Wi‑Fi/Ethernet адреса. Подключите телефон к сети Wi‑Fi.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    addresses.forEach { ip ->
                        val text = "$ip:$port"
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    clipboard.setText(AnnotatedString(text))
                                    onMessage("Скопировано: $text")
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                text = text,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
                Text(
                    "Порт: $port. Нажмите на адрес, чтобы скопировать его для Minecraft.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "Запустите сервер, чтобы увидеть адрес для подключения (порт $port).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (state.phase == EnginePhase.RUNNING) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MetricCard(
                    label = "TPS",
                    value = state.tps?.let { fmtNumber(it, 1) } ?: "—",
                    modifier = Modifier.weight(1f),
                )
                MetricCard(
                    label = "MSPT",
                    value = state.mspt?.let { fmtNumber(it, 1) } ?: "—",
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MetricCard(
                    label = "Игроки",
                    value = "${state.players}/${state.maxPlayers}",
                    modifier = Modifier.weight(1f),
                )
                MetricCard(
                    label = "Чанки",
                    value = state.chunks?.toString() ?: "—",
                    modifier = Modifier.weight(1f),
                )
            }
            if (state.entities != null || state.tickP95 != null) {
                SectionCard {
                    if (state.entities != null) InfoRow("Сущностей", state.entities.toString())
                    if (state.tickP95 != null) InfoRow("95-й перцентиль тика", "${fmtNumber(state.tickP95, 1)} мс")
                }
            }
        }

        SectionCard(title = "Фоновая работа") {
            Text(
                text = if (batteryIgnored) {
                    "Оптимизация батареи отключена — сервер сможет работать при выключенном экране."
                } else {
                    "Android может останавливать приложения в фоне. Разрешите работу без оптимизации батареи, чтобы сервер не засыпал при выключенном экране."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!batteryIgnored) {
                FilledTonalButton(
                    onClick = {
                        val pm = context.getSystemService(PowerManager::class.java)
                        try {
                            if (pm.isIgnoringBatteryOptimizations(context.packageName)) {
                                batteryIgnored = true
                            } else {
                                val intent = Intent(
                                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:${context.packageName}"),
                                )
                                context.startActivity(intent)
                            }
                        } catch (_: Exception) {
                            try {
                                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            } catch (_: Exception) {
                                onMessage("Не удалось открыть настройки батареи")
                            }
                        }
                    },
                ) {
                    Text("Разрешить работу в фоне")
                }
            }
        }

        SectionCard(title = "Последние строки лога") {
            val preview = if (logs.isEmpty()) "Пока пусто" else logs.takeLast(6).joinToString("\n") { stripFormatting(it) }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
            ) {
                Text(
                    text = preview,
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 12,
                )
            }
            TextButton(onClick = onOpenLogs, modifier = Modifier.align(Alignment.End)) {
                Text("Открыть логи")
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
