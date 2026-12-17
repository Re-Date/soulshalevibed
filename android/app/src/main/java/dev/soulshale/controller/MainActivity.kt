package dev.soulshale.controller

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val themeMode by AppPrefs.themeMode.collectAsState()
            val dynamic by AppPrefs.dynamicColor.collectAsState()
            val palette by AppPrefs.palette.collectAsState()
            val dark = when (themeMode) {
                "light" -> false
                "dark" -> true
                else -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            SoulshaleTheme(darkTheme = dark, dynamicColor = dynamic, palette = palette) {
                AppRoot()
            }
        }
    }
}

private enum class Tab(val title: String, val icon: ImageVector) {
    DASHBOARD("Дашборд", Icons.Filled.Home),
    CONSOLE("Консоль", Icons.Filled.List),
    PLAYERS("Игроки", Icons.Filled.Person),
    WORLD("Мир", Icons.Filled.Place),
    LOGS("Логи", Icons.Filled.Info),
    SETTINGS("Настройки", Icons.Filled.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot() {
    val context = LocalContext.current
    val state by ServerEngine.state.collectAsState()
    val logs by ServerEngine.logs.collectAsState()
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    var showFiles by rememberSaveable { mutableStateOf(false) }
    var showEula by rememberSaveable { mutableStateOf(false) }
    var pendingStart by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val startServer: () -> Unit = {
        if (!AppPrefs.eulaAccepted.value) {
            pendingStart = true
            showEula = true
        } else {
            try {
                val intent = Intent(context, ServerService::class.java).setAction(ServerService.ACTION_START)
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                showMessage("Не удалось запустить службу: ${e.message}")
            }
        }
    }

    val stopServer: () -> Unit = {
        try {
            val intent = Intent(context, ServerService::class.java).setAction(ServerService.ACTION_STOP)
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            ServerEngine.forceStop()
        }
    }

    if (showEula) {
        EulaDialog(
            onAccept = {
                AppPrefs.setEulaAccepted(true)
                ServerEngine.writeEula(true)
                showEula = false
                if (pendingStart) {
                    pendingStart = false
                    startServer()
                }
            },
            onDecline = {
                showEula = false
                pendingStart = false
                showMessage("Без принятия EULA сервер запустить нельзя")
            },
        )
    }

    val currentTab = Tab.entries[tabIndex.coerceIn(0, Tab.entries.lastIndex)]
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            CenterAlignedTopAppBar(title = { Text(if (showFiles) "Файлы сервера" else currentTab.title) })
        },
        bottomBar = {
            NavigationBar(windowInsets = WindowInsets(0, 0, 0, 0)) {
                Tab.entries.forEachIndexed { index, t ->
                    NavigationBarItem(
                        selected = tabIndex == index && !showFiles,
                        onClick = {
                            showFiles = false
                            tabIndex = index
                        },
                        icon = { androidx.compose.material3.Icon(t.icon, contentDescription = t.title) },
                        label = {
                            Text(
                                text = t.title,
                                fontSize = 10.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        },
                        alwaysShowLabel = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (showFiles) {
                FileBrowserScreen(
                    onClose = { showFiles = false },
                    onMessage = showMessage,
                )
            } else {
                when (currentTab) {
                    Tab.DASHBOARD -> DashboardScreen(
                        state = state,
                        logs = logs,
                        onStart = startServer,
                        onStop = stopServer,
                        onOpenLogs = { tabIndex = Tab.LOGS.ordinal },
                        onMessage = showMessage,
                    )
                    Tab.CONSOLE -> ConsoleScreen(
                        state = state,
                        logs = logs,
                        onMessage = showMessage,
                    )
                    Tab.PLAYERS -> PlayersScreen(
                        state = state,
                        onMessage = showMessage,
                    )
                    Tab.WORLD -> WorldScreen(
                        state = state,
                        onMessage = showMessage,
                        onOpenFiles = { showFiles = true },
                    )
                    Tab.LOGS -> LogsScreen(logs = logs, onMessage = showMessage)
                    Tab.SETTINGS -> SettingsScreen(state = state, onMessage = showMessage)
                }
            }
        }
    }
}

@Composable
private fun EulaDialog(onAccept: () -> Unit, onDecline: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Лицензионное соглашение Minecraft") },
        text = {
            SelectionContainer {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = "Soulshale — открытый сервер (лицензия Apache-2.0), не связанный с Mojang Studios или Microsoft.\n\n" +
                            "Чтобы запустить Minecraft-сервер, вы должны принять Minecraft End User License Agreement (EULA):\n" +
                            "https://aka.ms/MinecraftEULA\n\n" +
                            "Принимая соглашение, приложение запишет eula=true в файл eula.txt в папке сервера. " +
                            "Сервер, мир и логи будут храниться в папке приложения на устройстве.\n\n" +
                            "Отклонить соглашение — значит не запускать сервер.",
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 14.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onAccept) { Text("Принять", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDecline) { Text("Отклонить") }
        },
    )
}
