package dev.soulshale.controller

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

enum class EnginePhase { STOPPED, STARTING, RUNNING, SLEEPING, STOPPING, ERROR }

data class EngineState(
    val phase: EnginePhase = EnginePhase.STOPPED,
    val serverState: String = "stopped",
    val players: Int = 0,
    val maxPlayers: Int = 20,
    val version: String = "",
    val mcVersion: String = "",
    val tps: Double? = null,
    val mspt: Double? = null,
    val tickP95: Double? = null,
    val chunks: Int? = null,
    val entities: Int? = null,
    val connected: Boolean = false,
    val error: String? = null,
)

data class CliResult(val code: Int, val output: String)

data class FileNode(
    val name: String,
    val relativePath: String,
    val directory: Boolean,
    val size: Long,
    val lastModified: Long,
)

/**
 * Runs the Soulshale server binary (packaged as jniLibs/arm64-v8a/libsoulshale.so) as a child
 * process and talks to it over the Unix control socket (android.net.LocalSocket).
 */
object ServerEngine {
    private const val MAX_LOG_LINES = 2000
    private const val SOCKET_NAME = "control.sock"

    private lateinit var app: Context
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null

    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs

    private var process: Process? = null
    private val stopRequested = AtomicBoolean(false)
    private val requestId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()

    private var controlSocket: LocalSocket? = null
    private var controlWriter: BufferedWriter? = null

    val rootDir: File
        get() = File(app.getExternalFilesDir(null) ?: app.filesDir, "server")

    /// Control socket lives in internal storage (`filesDir`) so that UNIX domain sockets
    /// work (they fail on FUSE/sdcardfs external storage with EACCES/EPERM). Worlds, configs
    /// and logs stay on `getExternalFilesDir` so the user can browse them.
    val socketFile: File
        get() = File(app.filesDir, SOCKET_NAME)

    val nativeBinary: File
        get() = File(app.applicationInfo.nativeLibraryDir, "libsoulshale.so")

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        rootDir.mkdirs()
    }

    fun isRunning(): Boolean = synchronized(lock) { process?.isAlive == true }

    fun appendLog(line: String) {
        _logs.update { old ->
            val next = if (old.size >= MAX_LOG_LINES) old.subList(old.size - MAX_LOG_LINES + 1, old.size) + line else old + line
            next
        }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun writeEula(accepted: Boolean) {
        rootDir.mkdirs()
        File(rootDir, "eula.txt").writeText("# Accepted in the Soulshale Android app\neula=$accepted\n")
    }

    fun readPort(): Int {
        val file = File(rootDir, "server.properties")
        if (!file.isFile) return 25565
        return try {
            file.readLines().firstOrNull { it.startsWith("server-port=") }
                ?.substringAfter("=")?.trim()?.toIntOrNull() ?: 25565
        } catch (_: Exception) {
            25565
        }
    }

    fun latestLogFile(): File = File(rootDir, "logs/latest.log")

    fun backupFiles(): List<File> {
        val dir = File(rootDir, "backups")
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun startServer() {
        synchronized(lock) {
            if (process?.isAlive == true) return
            rootDir.mkdirs()
            val binary = nativeBinary
            if (!binary.isFile) {
                val msg = "Не найден исполняемый файл сервера: ${binary.absolutePath}"
                appendLog("[app] $msg")
                _state.update { it.copy(phase = EnginePhase.ERROR, error = msg) }
                return
            }
            socketFile.delete()
            stopRequested.set(false)
            disconnectControlLocked()

            _state.value = EngineState(phase = EnginePhase.STARTING, serverState = "starting")
            appendLog("[app] Запуск сервера… (${binary.absolutePath})")

            val pb = ProcessBuilder(binary.absolutePath, "run", "--dir", rootDir.absolutePath)
            pb.directory(rootDir)
            pb.redirectErrorStream(true)
            val env = pb.environment()
            env["SOULSHALE_ADMIN__CONTROL_SOCKET"] = socketFile.absolutePath
            env["SOULSHALE_NATIVE_LIB_DIR"] = app.applicationInfo.nativeLibraryDir
            try {
                val jre = AndroidRuntime.prepare(app, rootDir)
                env["JAVA_HOME"] = jre.absolutePath
                // AndroidRuntime puts a real libjvm.so in <jre>/lib/server so HotSpot derives
                // java.home from it; name the runtime and its native libraries explicitly too.
                val jrePath = jre.absolutePath
                val jvmOptions = listOf(
                    "-Djava.home=$jrePath",
                    "-Dsun.boot.library.path=$jrePath/lib",
                    "-Djava.library.path=$jrePath/lib",
                    "-Djava.io.tmpdir=${app.cacheDir.absolutePath}",
                    "-Duser.home=${app.filesDir.absolutePath}",
                ).joinToString(" ")
                val existing = env["OPENBUKKIT_JVM_OPTIONS"]
                env["OPENBUKKIT_JVM_OPTIONS"] =
                    if (existing.isNullOrBlank()) jvmOptions else "$existing $jvmOptions"
            } catch (e: Exception) {
                appendLog("[app] Java/Open Bukkit Layer not prepared: ${e.message}")
            }
            if (env["SOULSHALE_LOG"].isNullOrBlank()) env["SOULSHALE_LOG"] = "info"

            try {
                val proc = pb.start()
                process = proc
                _state.update { it.copy(connected = false) }
                startPollingLocked(proc)
                Thread({ readStdout(proc) }, "soulshale-stdout").apply { isDaemon = true; start() }
                Thread({ waitForExit(proc) }, "soulshale-wait").apply { isDaemon = true; start() }
                Thread({ controlLoop(proc) }, "soulshale-control").apply { isDaemon = true; start() }
            } catch (e: Exception) {
                val msg = "Не удалось запустить сервер: ${e.message}"
                appendLog("[app] $msg")
                _state.update { it.copy(phase = EnginePhase.ERROR, error = msg, serverState = "stopped") }
            }
        }
    }

    /** Polls `state` so STARTING -> RUNNING and the dashboard figures update without the UI asking. */
    private fun startPollingLocked(proc: Process) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                delay(1500)
                if (stopRequested.get()) continue
                if (synchronized(lock) { process !== proc || !proc.isAlive }) break
                refreshState()
            }
        }
    }

    private fun readStdout(proc: Process) {
        try {
            BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    appendLog(line)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun waitForExit(proc: Process) {
        val code = try {
            proc.waitFor()
        } catch (_: InterruptedException) {
            -1
        }
        val isCurrent = synchronized(lock) {
            if (process === proc) {
                process = null
                disconnectControlLocked()
                true
            } else {
                false
            }
        }
        if (!isCurrent) return
        pollJob?.cancel()
        pollJob = null
        val askedStop = stopRequested.get()
        val wasError = code != 0 && !askedStop
        val msg = if (wasError) "Процесс сервера завершился с кодом $code" else null
        if (wasError) appendLog("[app] $msg")
        _state.update {
            it.copy(
                phase = if (wasError) EnginePhase.ERROR else EnginePhase.STOPPED,
                serverState = "stopped",
                connected = false,
                tps = null,
                mspt = null,
                tickP95 = null,
                chunks = null,
                entities = null,
                error = msg,
            )
        }
    }

    suspend fun stopServer() = withContext(Dispatchers.IO) {
        val proc = synchronized(lock) { process } ?: return@withContext
        if (!proc.isAlive) return@withContext
        stopRequested.set(true)
        _state.update { it.copy(phase = EnginePhase.STOPPING, serverState = "stopping") }
        val connected = synchronized(lock) { controlWriter != null }
        if (connected) {
            try {
                withTimeout(5_000) { request("stop") }
            } catch (_: Exception) {
                // fall through to process termination below
            }
        }
        val exited = try {
            if (connected) {
                proc.waitFor(25, TimeUnit.SECONDS)
            } else {
                proc.destroy()
                proc.waitFor(5, TimeUnit.SECONDS)
            }
        } catch (_: Exception) {
            false
        }
        if (!exited) {
            appendLog("[app] Сервер не остановился вовремя — завершаю процесс принудительно")
            proc.destroy()
            try {
                if (!proc.waitFor(3, TimeUnit.SECONDS)) proc.destroyForcibly()
            } catch (_: Exception) {
                proc.destroyForcibly()
            }
        }
    }

    fun forceStop() {
        val proc = synchronized(lock) { process } ?: return
        stopRequested.set(true)
        proc.destroy()
        try {
            if (!proc.waitFor(3, TimeUnit.SECONDS)) proc.destroyForcibly()
        } catch (_: Exception) {
            proc.destroyForcibly()
        }
    }

    private fun disconnectControlLocked() {
        try {
            controlWriter?.close()
        } catch (_: Exception) {
        }
        try {
            controlSocket?.close()
        } catch (_: Exception) {
        }
        controlWriter = null
        controlSocket = null
        pending.values.forEach { it.completeExceptionally(IOException("Соединение с сервером закрыто")) }
        pending.clear()
    }

    private fun controlLoop(proc: Process) {
        while (true) {
            if (synchronized(lock) { process !== proc || !proc.isAlive }) break
            try {
                val sock = LocalSocket()
                sock.connect(LocalSocketAddress(socketFile.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
                val writer = BufferedWriter(OutputStreamWriter(sock.outputStream, Charsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(sock.inputStream, Charsets.UTF_8))
                synchronized(lock) {
                    if (process !== proc || !proc.isAlive) {
                        try { sock.close() } catch (_: Exception) {}
                        break
                    }
                    controlSocket = sock
                    controlWriter = writer
                }
                _state.update { it.copy(connected = true) }
                try {
                    writeLineLocked("""{"id":0,"op":"state"}""")
                } catch (_: Exception) {
                }
                while (true) {
                    val line = reader.readLine() ?: break
                    try {
                        handleIncoming(line)
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
                // not listening yet or connection lost; retry below
            } finally {
                synchronized(lock) {
                    if (controlSocket != null) {
                        disconnectControlLocked()
                        _state.update { it.copy(connected = false) }
                    }
                }
            }
            if (synchronized(lock) { process !== proc || !proc.isAlive }) break
            try {
                Thread.sleep(300)
            } catch (_: InterruptedException) {
                break
            }
        }
        synchronized(lock) {
            if (controlSocket != null) {
                disconnectControlLocked()
                _state.update { it.copy(connected = false) }
            }
        }
    }

    private fun writeLineLocked(line: String) {
        val writer = synchronized(lock) { controlWriter } ?: throw IOException("Нет соединения с сервером")
        writer.write(line)
        writer.newLine()
        writer.flush()
    }

    private fun handleIncoming(line: String) {
        val obj = try {
            JSONObject(line)
        } catch (_: Exception) {
            return
        }
        if (obj.has("event")) {
            handleEvent(obj.optString("event"), obj)
            return
        }
        if (obj.has("id")) {
            val id = obj.optInt("id", 0)
            val ok = obj.optBoolean("ok", false)
            val deferred = if (id != 0) pending.remove(id) else null
            if (deferred != null) {
                if (ok) deferred.complete(obj) else deferred.completeExceptionally(IOException(obj.optString("error", "Ошибка сервера")))
            }
        }
        if (obj.has("state") && obj.optString("state") !in setOf("", "stopped")) {
            applyState(obj)
        }
    }

    private fun handleEvent(event: String, obj: JSONObject) {
        when (event) {
            "players" -> {
                val count = obj.optInt("count", _state.value.players)
                _state.update { it.copy(players = count) }
            }
            "stopping" -> _state.update { it.copy(phase = EnginePhase.STOPPING, serverState = "stopping") }
            "sleep" -> _state.update { it.copy(phase = EnginePhase.SLEEPING, serverState = "asleep") }
            "wake" -> _state.update { it.copy(phase = EnginePhase.STARTING, serverState = "starting") }
            else -> {}
        }
    }

    private fun applyState(obj: JSONObject) {
        val s = obj.optString("state", "")
        _state.update { cur ->
            val phase = when (s) {
                "awake" -> if (cur.phase == EnginePhase.STOPPING) cur.phase else EnginePhase.RUNNING
                "asleep" -> if (cur.phase == EnginePhase.STOPPING) cur.phase else EnginePhase.SLEEPING
                "stopping" -> EnginePhase.STOPPING
                "starting" -> if (cur.phase == EnginePhase.STOPPING) cur.phase else EnginePhase.STARTING
                else -> cur.phase
            }
            cur.copy(
                phase = phase,
                serverState = s,
                players = if (obj.has("players")) obj.optInt("players") else cur.players,
                maxPlayers = if (obj.has("max_players")) obj.optInt("max_players") else cur.maxPlayers,
                version = if (obj.has("version")) obj.optString("version") else cur.version,
                mcVersion = if (obj.has("mc_version")) obj.optString("mc_version") else cur.mcVersion,
                tps = optDoubleOrNull(obj, "tps") ?: cur.tps,
                mspt = optDoubleOrNull(obj, "mspt_ms") ?: cur.mspt,
                tickP95 = optDoubleOrNull(obj, "tick_p95_ms") ?: cur.tickP95,
                chunks = optIntOrNull(obj, "chunks") ?: cur.chunks,
                entities = optIntOrNull(obj, "entities") ?: cur.entities,
                connected = true,
                error = if (phase == EnginePhase.RUNNING || s == "awake") null else cur.error,
            )
        }
    }

    private fun optDoubleOrNull(o: JSONObject, k: String): Double? =
        if (o.has(k) && !o.isNull(k)) o.optDouble(k).takeUnless { it.isNaN() } else null

    private fun optIntOrNull(o: JSONObject, k: String): Int? =
        if (o.has(k) && !o.isNull(k)) o.optInt(k) else null

    suspend fun request(op: String, params: JSONObject = JSONObject(), timeoutMs: Long = 30_000): JSONObject =
        withContext(Dispatchers.IO) {
            val id = requestId.getAndIncrement()
            val msg = JSONObject().put("id", id).put("op", op)
            val keys = params.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                msg.put(k, params.get(k))
            }
            val deferred = CompletableDeferred<JSONObject>()
            pending[id] = deferred
            try {
                synchronized(lock) {
                    if (controlWriter == null) throw IOException("Сервер ещё не готов (нет соединения с control socket)")
                    writeLineLocked(msg.toString())
                }
                withTimeout(timeoutMs) { deferred.await() }
            } catch (e: TimeoutCancellationException) {
                throw IOException("Сервер не ответил вовремя")
            } finally {
                pending.remove(id)
            }
        }

    suspend fun refreshState() {
        try {
            val answer = request("state", timeoutMs = 5000)
            applyState(answer)
        } catch (_: Exception) {
        }
    }

    suspend fun runCommand(line: String): List<String> {
        val answer = request("run", JSONObject().put("line", line).put("source", "console"))
        val out = ArrayList<String>()
        val feedback: JSONArray? = answer.optJSONArray("feedback")
        if (feedback != null) {
            for (i in 0 until feedback.length()) out.add(feedback.optString(i))
        }
        return out
    }

    suspend fun query(what: String): JSONObject =
        request("query", JSONObject().put("what", what))

    suspend fun saveWorld() {
        request("save", timeoutMs = 120_000)
    }

    suspend fun backupWorld(name: String? = null): String {
        val params = JSONObject()
        if (!name.isNullOrBlank()) params.put("name", name)
        val answer = request("backup", params, timeoutMs = 180_000)
        return answer.optString("path", "")
    }

    suspend fun exportWorld(): String {
        val dir = File(rootDir, "exports").apply { mkdirs() }
        val name = "world-${System.currentTimeMillis()}.zip"
        val target = File(dir, name)
        val answer = request("export", JSONObject().put("path", target.absolutePath), timeoutMs = 300_000)
        return answer.optString("path", target.absolutePath)
    }

    suspend fun runCli(vararg args: String): CliResult = withContext(Dispatchers.IO) {
        val binary = nativeBinary
        if (!binary.isFile) return@withContext CliResult(-1, "Не найден исполняемый файл сервера")
        rootDir.mkdirs()
        val pb = ProcessBuilder(listOf(binary.absolutePath) + args.toList())
        pb.directory(rootDir)
        pb.redirectErrorStream(true)
        return@withContext try {
            val proc = pb.start()
            val output = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val code = proc.waitFor()
            CliResult(code, output)
        } catch (e: Exception) {
            CliResult(-1, "Ошибка запуска: ${e.message}")
        }
    }

    suspend fun getSettings(): JSONObject {
        val result = runCli("settings", "get", "--dir", rootDir.absolutePath)
        if (result.code != 0) throw IOException(result.output.trim().ifEmpty { "settings get завершился с кодом ${result.code}" })
        val text = result.output.trim()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end < start) throw IOException("Неожиданный ответ settings get: $text")
        return JSONObject(text.substring(start, end + 1))
    }

    suspend fun setSettings(values: JSONObject) {
        val result = runCli("settings", "set", values.toString(), "--dir", rootDir.absolutePath)
        if (result.code != 0) throw IOException(result.output.trim().ifEmpty { "settings set завершился с кодом ${result.code}" })
    }

    suspend fun restoreBackup(name: String): CliResult =
        runCli("backup", "restore", name, "--dir", rootDir.absolutePath)

    /** Resolves a path inside the server folder and refuses anything outside it. */
    private fun resolveInside(relative: String): File {
        rootDir.mkdirs()
        val base = rootDir.canonicalFile
        if (relative.startsWith("/") || relative.contains('\u0000')) {
            throw IOException("Путь вне папки сервера")
        }
        val target = if (relative.isEmpty()) base else File(base, relative).canonicalFile
        if (target != base && !target.path.startsWith(base.path + File.separator)) {
            throw IOException("Путь вне папки сервера")
        }
        return target
    }

    fun resolveFile(relative: String): File = resolveInside(relative)

    suspend fun listDirectory(relative: String): List<FileNode> = withContext(Dispatchers.IO) {
        val base = resolveInside("")
        val dir = resolveInside(relative)
        if (!dir.isDirectory) throw IOException("Папка не найдена: $relative")
        val prefix = if (relative.isEmpty()) "" else "$relative/"
        dir.listFiles()?.mapNotNull { file ->
            try {
                val canonical = file.canonicalFile
                if (canonical != base && !canonical.path.startsWith(base.path + File.separator)) return@mapNotNull null
                FileNode(
                    name = file.name,
                    relativePath = prefix + file.name,
                    directory = canonical.isDirectory,
                    size = if (canonical.isDirectory) 0 else canonical.length(),
                    lastModified = canonical.lastModified(),
                )
            } catch (_: Exception) {
                null
            }
        }?.sortedWith(compareBy<FileNode>({ !it.directory }, { it.name.lowercase() })) ?: emptyList()
    }

    suspend fun readTextFile(relative: String, maxBytes: Int = 256 * 1024): String = withContext(Dispatchers.IO) {
        val file = resolveInside(relative)
        if (!file.isFile) throw IOException("Файл не найден: $relative")
        val limit = maxBytes.coerceAtLeast(1024)
        val buffer = ByteArray(limit)
        var total = 0
        file.inputStream().use { input ->
            while (total < limit) {
                val n = input.read(buffer, total, limit - total)
                if (n < 0) break
                total += n
            }
        }
        for (i in 0 until total) {
            if (buffer[i] == 0.toByte()) {
                throw IOException("Двоичный файл (${fmtBytes(file.length())}) — предпросмотр текста недоступен")
            }
        }
        val text = String(buffer, 0, total, Charsets.UTF_8)
        if (file.length() > total) {
            "$text\n\n… показаны первые ${fmtBytes(total.toLong())} из ${fmtBytes(file.length())}"
        } else {
            text
        }
    }
}
