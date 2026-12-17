package dev.soulshale.controller

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

private val GAMEMODES = listOf("survival", "creative", "adventure", "spectator")
private val DIFFICULTIES = listOf("peaceful", "easy", "normal", "hard")
private val PROFILES = listOf("vanilla", "balanced", "spigot", "performance", "crowd")
private val THEME_MODES = listOf("system" to "Системная", "light" to "Светлая", "dark" to "Тёмная")

@Composable
fun SettingsScreen(
    state: EngineState,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val themeMode by AppPrefs.themeMode.collectAsState()
    val dynamicColor by AppPrefs.dynamicColor.collectAsState()
    val palette by AppPrefs.palette.collectAsState()

    var loaded by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    var worldExists by remember { mutableStateOf(false) }
    var motd by remember { mutableStateOf("") }
    var levelName by remember { mutableStateOf("") }
    var levelSeed by remember { mutableStateOf("") }
    var gamemode by remember { mutableStateOf("survival") }
    var difficulty by remember { mutableStateOf("normal") }
    var viewDistance by remember { mutableStateOf("10") }
    var simulationDistance by remember { mutableStateOf("10") }
    var maxPlayers by remember { mutableStateOf("20") }
    var whiteList by remember { mutableStateOf(false) }
    var enforceWhitelist by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf("vanilla") }
    var whitelistNames by remember { mutableStateOf<List<String>>(emptyList()) }

    val applyForm: (JSONObject) -> Unit = { obj ->
        worldExists = obj.optBoolean("world-exists", false)
        motd = obj.optString("motd", "")
        levelName = obj.optString("level-name", "")
        levelSeed = obj.optString("level-seed", "")
        gamemode = obj.optString("gamemode", "survival")
        difficulty = obj.optString("difficulty", "normal")
        viewDistance = obj.opt("view-distance")?.toString() ?: "10"
        simulationDistance = obj.opt("simulation-distance")?.toString() ?: "10"
        maxPlayers = obj.opt("max-players")?.toString() ?: "20"
        whiteList = obj.optBoolean("white-list", false)
        enforceWhitelist = obj.optBoolean("enforce-whitelist", false)
        profile = obj.optString("profile", "vanilla")
        val wl = ArrayList<String>()
        val arr = obj.optJSONArray("whitelist")
        if (arr != null) for (i in 0 until arr.length()) wl.add(arr.optString(i))
        whitelistNames = wl
    }

    LaunchedEffect(refreshKey) {
        loading = true
        error = null
        try {
            val obj = ServerEngine.getSettings()
            applyForm(obj)
            loaded = true
        } catch (e: Exception) {
            error = e.message ?: "Не удалось прочитать настройки"
        } finally {
            loading = false
        }
    }

    val editable = loaded && !saving && (state.phase == EnginePhase.STOPPED || state.phase == EnginePhase.ERROR)

    fun save() {
        val view = viewDistance.trim().toIntOrNull()
        val sim = simulationDistance.trim().toIntOrNull()
        val max = maxPlayers.trim().toIntOrNull()
        if (view == null || sim == null || max == null) {
            onMessage("Проверьте числовые поля: дальность обзора, симуляции и максимум игроков")
            return
        }
        val json = JSONObject()
        json.put("motd", motd)
        json.put("level-name", levelName.trim())
        if (!worldExists) json.put("level-seed", levelSeed.trim())
        json.put("gamemode", gamemode)
        json.put("difficulty", difficulty)
        json.put("view-distance", view)
        json.put("simulation-distance", sim)
        json.put("max-players", max)
        json.put("white-list", whiteList)
        json.put("enforce-whitelist", enforceWhitelist)
        json.put("profile", profile)
        scope.launch {
            saving = true
            try {
                ServerEngine.setSettings(json)
                onMessage("Настройки сохранены. Изменения применятся при следующем запуске сервера.")
                refreshKey++
            } catch (e: Exception) {
                onMessage("Ошибка сохранения: ${e.message}")
            } finally {
                saving = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard(title = "Оформление") {
            Text(
                "Тема",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                THEME_MODES.forEach { (id, title) ->
                    FilterChip(
                        selected = themeMode == id,
                        onClick = { AppPrefs.setThemeMode(id) },
                        label = { Text(title) },
                    )
                }
            }
            SwitchRow(
                label = "Динамические цвета Material You",
                checked = dynamicColor,
                enabled = true,
                onChange = { AppPrefs.setDynamicColor(it) },
            )
            Text(
                "На Android 12+ палитра берётся из обоев устройства. Если выключить — используется выбранная палитра.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!dynamicColor) {
                Text(
                    "Палитра",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PALETTES.forEach { option ->
                        FilterChip(
                            selected = palette == option.id,
                            onClick = { AppPrefs.setPalette(option.id) },
                            label = { Text(option.title) },
                        )
                    }
                }
            }
        }

        SectionCard(title = "Настройки сервера") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when {
                        loading -> "Загрузка…"
                        editable -> "Можно редактировать (сервер остановлен)"
                        else -> "Остановите сервер, чтобы менять настройки"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (editable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { refreshKey++ }, enabled = !loading && !saving) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Text("  Обновить")
                }
            }
            val err = error
            if (err != null) {
                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            if (loaded) {
                OutlinedTextField(
                    value = motd,
                    onValueChange = { motd = it },
                    label = { Text("MOTD — описание сервера") },
                    enabled = editable,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = levelName,
                    onValueChange = { levelName = it },
                    label = { Text("level-name — папка мира") },
                    enabled = editable,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = levelSeed,
                    onValueChange = { levelSeed = it },
                    label = { Text("level-seed — сид мира") },
                    enabled = editable && !worldExists,
                    supportingText = {
                        if (worldExists) Text("Сид нельзя изменить после создания мира") else Text("Пусто — случайный сид")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                DropdownField("gamemode — режим игры", gamemode, GAMEMODES, editable) { gamemode = it }
                DropdownField("difficulty — сложность", difficulty, DIFFICULTIES, editable) { difficulty = it }
                DropdownField("profile — профиль правил", profile, PROFILES, editable) { profile = it }
                OutlinedTextField(
                    value = maxPlayers,
                    onValueChange = { maxPlayers = it.filter { ch -> ch.isDigit() } },
                    label = { Text("max-players — максимум игроков") },
                    enabled = editable,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = viewDistance,
                    onValueChange = { viewDistance = it.filter { ch -> ch.isDigit() } },
                    label = { Text("view-distance — дальность обзора") },
                    enabled = editable,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = simulationDistance,
                    onValueChange = { simulationDistance = it.filter { ch -> ch.isDigit() } },
                    label = { Text("simulation-distance — дальность симуляции") },
                    enabled = editable,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchRow(
                    label = "white-list — белый список",
                    checked = whiteList,
                    enabled = editable,
                    onChange = { whiteList = it },
                )
                SwitchRow(
                    label = "enforce-whitelist — применять к операторам",
                    checked = enforceWhitelist,
                    enabled = editable,
                    onChange = { enforceWhitelist = it },
                )
                if (whitelistNames.isNotEmpty()) {
                    Text(
                        "В белом списке: ${whitelistNames.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "Мир создан: ${if (worldExists) "да" else "нет"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { save() },
                    enabled = editable,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (saving) "Сохранение…" else "Сохранить настройки")
                }
                Text(
                    "На Android отключены автообновления, плагины/OpenBukkit и спящий режим; сервер работает на встроенном ядре Soulshale (Rust) без Java. Настройки записываются в server.properties и soulshale.toml командой «soulshale settings set».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun DropdownField(
    label: String,
    value: String,
    options: List<String>,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(label) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (enabled) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clickable { expanded = true },
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option, fontWeight = if (option == value) FontWeight.Bold else FontWeight.Normal) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}
