package dev.soulshale.controller

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private data class PlayersData(
    val ops: List<Pair<String, Int>>,
    val whitelistEnabled: Boolean,
    val whitelistNames: List<String>,
    val bans: List<String>,
    val difficulty: String,
    val gamerules: List<Pair<String, String>>,
    val onlineText: String,
)

private fun stringsOf(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    val out = ArrayList<String>()
    for (i in 0 until arr.length()) out.add(arr.optString(i))
    return out
}

@Composable
fun PlayersScreen(
    state: EngineState,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<PlayersData?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    suspend fun load() {
        loading = true
        error = null
        try {
            val opsAnswer = ServerEngine.query("ops")
            val opsArr = opsAnswer.optJSONArray("data")
            val ops = ArrayList<Pair<String, Int>>()
            if (opsArr != null) {
                for (i in 0 until opsArr.length()) {
                    val o = opsArr.optJSONObject(i) ?: continue
                    ops.add(o.optString("name") to o.optInt("level"))
                }
            }
            val wlAnswer = ServerEngine.query("whitelist")
            val wl = wlAnswer.optJSONObject("data") ?: JSONObject()
            val bansAnswer = ServerEngine.query("bans")
            val bans = stringsOf(bansAnswer.optJSONArray("data"))
            val diffAnswer = ServerEngine.query("difficulty")
            val difficulty = diffAnswer.optString("data", "—")
            val grAnswer = ServerEngine.query("gamerules")
            val grObj = grAnswer.optJSONObject("data") ?: JSONObject()
            val gamerules = ArrayList<Pair<String, String>>()
            val keys = grObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                gamerules.add(k to grObj.opt(k).toString())
            }
            gamerules.sortBy { it.first }
            val onlineText = try {
                ServerEngine.runCommand("list").joinToString("\n")
            } catch (_: Exception) {
                ""
            }
            data = PlayersData(
                ops = ops,
                whitelistEnabled = wl.optBoolean("enabled", false),
                whitelistNames = stringsOf(wl.optJSONArray("names")),
                bans = bans,
                difficulty = difficulty,
                gamerules = gamerules,
                onlineText = onlineText,
            )
        } catch (e: Exception) {
            error = e.message ?: "Не удалось получить данные"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(refreshKey, state.phase, state.players) {
        if (state.phase == EnginePhase.RUNNING) {
            load()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard(title = "Игроки онлайн") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "${state.players}",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "из ${state.maxPlayers}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (data?.onlineText?.isNotBlank() == true) {
                Text(
                    text = data!!.onlineText,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            FilledTonalButton(
                onClick = { refreshKey++ },
                enabled = state.phase == EnginePhase.RUNNING && !loading,
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(end = 8.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                }
                Text(if (loading) "  Загрузка…" else "  Обновить")
            }
        }

        if (state.phase != EnginePhase.RUNNING) {
            Text(
                text = "Список игроков и права доступны, когда сервер запущен.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val err = error
        if (err != null) {
            SectionCard(title = "Ошибка") {
                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }

        val d = data
        if (d != null) {
            SectionCard(title = "Операторы (${d.ops.size})") {
                if (d.ops.isEmpty()) {
                    Text("Нет операторов", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    d.ops.forEach { (name, level) ->
                        InfoRow(name, "уровень $level")
                    }
                }
            }
            SectionCard(title = "Белый список") {
                InfoRow("Включён", if (d.whitelistEnabled) "да" else "нет")
                if (d.whitelistNames.isEmpty()) {
                    Text("Список пуст", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    d.whitelistNames.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            SectionCard(title = "Баны (${d.bans.size})") {
                if (d.bans.isEmpty()) {
                    Text("Забаненных нет", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    d.bans.forEach { InfoRow(it, "забанен") }
                }
            }
            SectionCard(title = "Сложность") {
                Text(d.difficulty, style = MaterialTheme.typography.titleMedium)
            }
            SectionCard(title = "Игровые правила (${d.gamerules.size})") {
                d.gamerules.forEach { (k, v) -> InfoRow(k, v) }
            }
        }
    }
}
