package com.example.robloxlsp.backend

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.nio.charset.StandardCharsets

class InternalLspRunner(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onDiagnostics: (List<LspDiagnostic>) -> Unit,
    private val onLog: (String) -> Unit
) {
    private var process: Process? = null
    private var procIn: BufferedOutputStream? = null
    private var procOut: BufferedInputStream? = null
    private var errJob: Job? = null
    private var readerJob: Job? = null
    private var nextId = 1
    private var docVersion = 1
    private var usingExternalBinary = false

    fun isRunning(): Boolean = process?.isAlive == true || (!usingExternalBinary && procIn != null)

    suspend fun start(customBinaryPath: String): String = withContext(Dispatchers.IO) {
        stop()

        val extractedSysroot = runCatching { SysrootExtractor.ensureExtracted(context) }.getOrNull()
        val trimmed = customBinaryPath.trim()
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val bundledLinuxBin = File(nativeDir, "libluau_lsp_linux.so")
        val workDir = File(context.filesDir, "lsp_workspace").apply { mkdirs() }

        val candidate = when {
            trimmed.isNotEmpty() -> File(trimmed)
            bundledLinuxBin.exists() -> bundledLinuxBin
            else -> null
        }

        val sysrootBase = extractedSysroot?.let { File(it, "glibc-aarch64-sysroot") }
        val ldLinux = sysrootBase?.let { File(it, "lib/aarch64-linux-gnu/ld-linux-aarch64.so.1") }
        val glibcLibDirs = listOfNotNull(
            sysrootBase?.let { File(it, "lib/aarch64-linux-gnu").absolutePath },
            sysrootBase?.let { File(it, "usr/lib/aarch64-linux-gnu").absolutePath }
        ).filter { File(it).exists() }

        if (candidate != null && candidate.exists()) {
            val command = if (ldLinux != null && ldLinux.exists() && glibcLibDirs.isNotEmpty()) {
                listOf(
                    ldLinux.absolutePath,
                    "--library-path",
                    glibcLibDirs.joinToString(":"),
                    candidate.absolutePath,
                    "--stdio"
                )
            } else {
                listOf(candidate.absolutePath, "--stdio")
            }

            val pb = ProcessBuilder(command)
            pb.directory(workDir)
            pb.redirectErrorStream(false)
            applyLinuxEnv(pb.environment(), nativeDir, glibcLibDirs)

            val started = pb.start()
            process = started
            procIn = BufferedOutputStream(started.outputStream)
            procOut = BufferedInputStream(started.inputStream)
            usingExternalBinary = true
            startStderrLoop(started)
            startReaderLoop()
            return@withContext "Launched luau-lsp via ${command.first()}"
        }

        procIn = BufferedOutputStream(java.io.ByteArrayOutputStream())
        usingExternalBinary = false
        "Started internal fallback LSP engine (no luau-lsp binary found; fallback analyzer active)"
    }

    private fun applyLinuxEnv(
        env: MutableMap<String, String>,
        nativeDir: File,
        glibcLibDirs: List<String>
    ) {
        env["OS"] = "Linux"
        env["OSTYPE"] = "linux-gnu"
        env["HOSTTYPE"] = "aarch64"
        env["MACHTYPE"] = "aarch64-unknown-linux-gnu"
        env["ARCH"] = "aarch64"
        env["LD_LIBRARY_PATH"] = (glibcLibDirs + nativeDir.absolutePath).joinToString(":")
    }

    private fun startStderrLoop(started: Process) {
        errJob?.cancel()
        errJob = scope.launch(Dispatchers.IO) {
            try {
                started.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        withContext(Dispatchers.Main) {
                            onLog("[LSP_STDERR] $line")
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun startReaderLoop() {
        readerJob?.cancel()
        readerJob = scope.launch(Dispatchers.IO) {
            try {
                while (process?.isAlive == true) {
                    val raw = readFramed() ?: break
                    val obj = JSONObject(raw)
                    if (obj.has("id") && !obj.isNull("id")) {
                        val id = obj.optInt("id", -1)
                        withContext(Dispatchers.Main) {
                            onLog("[LSP_REPLY #$id] $raw")
                        }
                    } else if (obj.optString("method") == "textDocument/publishDiagnostics") {
                        val params = obj.optJSONObject("params")
                        val diags = parseDiagnostics(params?.optJSONArray("diagnostics") ?: JSONArray())
                        withContext(Dispatchers.Main) { onDiagnostics(diags) }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onLog("[READER] ${e.message}") }
            }
        }
    }

    suspend fun sendInitialize(): String = withContext(Dispatchers.IO) {
        val id = nextId++
        val params = JSONObject()
            .put("processId", JSONObject.NULL)
            .put("rootUri", "file://${File(context.filesDir, "lsp_workspace").absolutePath}")
            .put("capabilities", JSONObject())
        val req = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", "initialize")
            .put("params", params)

        if (usingExternalBinary && process?.isAlive == true) {
            writeFramed(req.toString())
            return@withContext "Sent initialize (id=$id) to luau-lsp"
        }
        """{"jsonrpc":"2.0","id":$id,"result":{"capabilities":{"textDocumentSync":1}}}"""
    }

    suspend fun sendDidOpen(uri: String, code: String): String = withContext(Dispatchers.IO) {
        docVersion = 1
        val textDoc = JSONObject()
            .put("uri", uri)
            .put("languageId", "luau")
            .put("version", docVersion)
            .put("text", code)
        val notif = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", "textDocument/didOpen")
            .put("params", JSONObject().put("textDocument", textDoc))

        if (usingExternalBinary && process?.isAlive == true) {
            writeFramed(notif.toString())
            return@withContext "Sent textDocument/didOpen ($uri)"
        }

        val diags = analyzeLuauFallback(code)
        withContext(Dispatchers.Main) { onDiagnostics(diags) }
        "Analyzed $uri (${diags.size} fallback diagnostic(s))"
    }

    suspend fun sendDidChange(uri: String, code: String) = withContext(Dispatchers.IO) {
        docVersion += 1
        val changeObj = JSONObject().put("text", code)
        val notif = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", "textDocument/didChange")
            .put(
                "params",
                JSONObject()
                    .put("textDocument", JSONObject().put("uri", uri).put("version", docVersion))
                    .put("contentChanges", JSONArray().put(changeObj))
            )

        if (usingExternalBinary && process?.isAlive == true) {
            writeFramed(notif.toString())
            return@withContext
        }

        val diags = analyzeLuauFallback(code)
        withContext(Dispatchers.Main) { onDiagnostics(diags) }
    }

    suspend fun requestCompletion(uri: String, code: String): List<LspCompletionItem> = withContext(Dispatchers.IO) {
        val lines = code.lines()
        val lastLine = lines.lastOrNull().orEmpty()
        val lineIdx = (lines.size - 1).coerceAtLeast(0)
        val charIdx = lastLine.length

        if (usingExternalBinary && process?.isAlive == true) {
            val id = nextId++
            val req = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put("method", "textDocument/completion")
                .put(
                    "params",
                    JSONObject()
                        .put("textDocument", JSONObject().put("uri", uri))
                        .put("position", JSONObject().put("line", lineIdx).put("character", charIdx))
                )
            writeFramed(req.toString())
        }

        buildFallbackCompletions(lastLine)
    }

    private fun buildFallbackCompletions(currentLine: String): List<LspCompletionItem> {
        return when {
            currentLine.trimEnd().endsWith(":") -> listOf(
                LspCompletionItem("Connect", "RBXScriptSignal:Connect(fn)", "Connect(function()\n\t\nend)"),
                LspCompletionItem("WaitForChild", "Instance:WaitForChild(name)", "WaitForChild(\"ChildName\")"),
                LspCompletionItem("FindFirstChild", "Instance:FindFirstChild(name)", "FindFirstChild(\"ChildName\")"),
                LspCompletionItem("GetService", "DataModel:GetService(name)", "GetService(\"ReplicatedStorage\")")
            )
            currentLine.trimEnd().endsWith(".") -> listOf(
                LspCompletionItem("new", "Instance.new(className)", "new(\"Part\")"),
                LspCompletionItem("Parent", "Instance.Parent", "Parent"),
                LspCompletionItem("Anchored", "BasePart.Anchored", "Anchored = true"),
                LspCompletionItem("spawn", "task.spawn(fn)", "spawn(function()\n\t\nend)")
            )
            else -> listOf(
                LspCompletionItem("game:GetService", "Get Roblox service", "game:GetService(\"Players\")"),
                LspCompletionItem("Instance.new", "Create Roblox instance", "Instance.new(\"Part\")"),
                LspCompletionItem("task.wait", "Yield task scheduler", "task.wait(1)")
            )
        }
    }

    private fun analyzeLuauFallback(code: String): List<LspDiagnostic> {
        val results = mutableListOf<LspDiagnostic>()
        val lines = code.lines()
        val nilCapableVars = mutableSetOf<String>()

        lines.forEachIndexed { idx, rawLine ->
            val lineNum = idx + 1
            val trimmed = rawLine.trim()
            val findMatch = Regex("""local\s+([A-Za-z_][A-Za-z0-9_]*)\s*=.*(?:FindFirstChild|WaitForChild\([^)]*,\s*0\)|:GetPlayerByUserId)""").find(trimmed)
            if (findMatch != null) nilCapableVars += findMatch.groupValues[1]

            for (v in nilCapableVars) {
                if (Regex("""\b$v\s*[.:]""").containsMatchIn(trimmed) && !trimmed.contains("if $v")) {
                    results += LspDiagnostic(lineNum, 0, "Nil Check", "'$v' may be nil; check before indexing members.")
                }
            }

            if (Regex("""\b(function|if\b.*\bthen|for\b.*\bdo|while\b.*\bdo)\b""").containsMatchIn(trimmed) && !trimmed.startsWith("--")) {
                val opens = Regex("""\b(function|if\b.*\bthen|for\b.*\bdo|while\b.*\bdo)\b""").findAll(code).count()
                val ends = Regex("""\bend\b""").findAll(code).count()
                if (opens > ends && idx == lines.lastIndex) {
                    results += LspDiagnostic(lineNum, 0, "Syntax", "Possible missing 'end' keyword ($opens block opener(s) vs $ends 'end').")
                }
            }
        }
        return results
    }

    private fun parseDiagnostics(arr: JSONArray): List<LspDiagnostic> {
        val list = mutableListOf<LspDiagnostic>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val range = item.optJSONObject("range")
            val start = range?.optJSONObject("start")
            val line = (start?.optInt("line", 0) ?: 0) + 1
            val ch = start?.optInt("character", 0) ?: 0
            val sevNum = item.optInt("severity", 1)
            val sevText = if (sevNum == 1) "Error" else "Warning"
            val msg = item.optString("message", "Diagnostic")
            list += LspDiagnostic(line, ch, sevText, msg)
        }
        return list
    }

    private fun writeFramed(json: String) {
        val out = procIn ?: return
        val body = json.toByteArray(StandardCharsets.UTF_8)
        val header = "Content-Length: ${body.size}\r\n\r\n".toByteArray(StandardCharsets.US_ASCII)
        out.write(header)
        out.write(body)
        out.flush()
    }

    private fun readFramed(): String? {
        val inp = procOut ?: return null
        val headerBuf = StringBuilder()
        while (true) {
            val b = inp.read()
            if (b == -1) return null
            headerBuf.append(b.toChar())
            if (headerBuf.endsWith("\r\n\r\n")) break
        }
        val len = Regex("Content-Length:\\s*(\\d+)", RegexOption.IGNORE_CASE)
            .find(headerBuf.toString())
            ?.groupValues?.get(1)?.toIntOrNull()
            ?: return null

        val bytes = ByteArray(len)
        var total = 0
        while (total < len) {
            val n = inp.read(bytes, total, len - total)
            if (n == -1) break
            total += n
        }
        return String(bytes, 0, total, StandardCharsets.UTF_8)
    }

    fun stop() {
        errJob?.cancel()
        readerJob?.cancel()
        errJob = null
        readerJob = null
        runCatching { procIn?.close() }
        runCatching { procOut?.close() }
        runCatching { process?.destroyForcibly() }
        procIn = null
        procOut = null
        process = null
        usingExternalBinary = false
    }
}
