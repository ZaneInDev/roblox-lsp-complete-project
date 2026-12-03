package com.example.robloxlsp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.example.robloxlsp.backend.InternalLspRunner
import com.example.robloxlsp.backend.LspDiagnostic
import com.example.robloxlsp.ui.EditorScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var runner: InternalLspRunner? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            val scope = rememberCoroutineScope()
            var binaryPath by remember { mutableStateOf("") }
            var codeText by remember {
                mutableStateOf(
                    """
                    --!strict
                    local Workspace = game:GetService("Workspace")
                    local part = Instance.new("Part")
                    part.Anchored = true
                    part.Parent = Workspace
                    """.trimIndent()
                )
            }
            val diagnostics = remember { mutableStateListOf<LspDiagnostic>() }
            val logEntries = remember { mutableStateListOf<String>() }
            var isActive by remember { mutableStateOf(false) }

            fun appendLog(msg: String) {
                logEntries.add(msg)
            }

            val activeRunner = remember {
                InternalLspRunner(
                    context = applicationContext,
                    scope = scope,
                    onDiagnostics = { updated ->
                        diagnostics.clear()
                        diagnostics.addAll(updated)
                    },
                    onLog = { msg -> appendLog(msg) }
                ).also { runner = it }
            }

            EditorScreen(
                binaryPath = binaryPath,
                onBinaryPathChange = { binaryPath = it },
                codeText = codeText,
                onCodeChange = { updatedCode ->
                    codeText = updatedCode
                    if (isActive) {
                        scope.launch {
                            activeRunner.sendDidChange("file:///workspace/init.luau", updatedCode)
                        }
                    }
                },
                diagnostics = diagnostics,
                logEntries = logEntries,
                isActive = isActive,
                onStartClick = {
                    scope.launch {
                        try {
                            val msg = activeRunner.start(binaryPath)
                            isActive = true
                            appendLog("[START] $msg")
                            val openStatus = activeRunner.sendDidOpen("file:///workspace/init.luau", codeText)
                            appendLog("[DID_OPEN] $openStatus")
                        } catch (e: Exception) {
                            isActive = false
                            appendLog("[ERROR] Start failed: ${e.message}")
                        }
                    }
                },
                onStopClick = {
                    activeRunner.stop()
                    isActive = false
                    appendLog("[STOP] Stopped internal LSP runtime.")
                },
                onInitializeClick = {
                    scope.launch {
                        try {
                            val resp = activeRunner.sendInitialize()
                            appendLog("[INIT] $resp")
                        } catch (e: Exception) {
                            appendLog("[ERROR] Initialize failed: ${e.message}")
                        }
                    }
                },
                onDidOpenClick = {
                    scope.launch {
                        try {
                            val resp = activeRunner.sendDidOpen("file:///workspace/init.luau", codeText)
                            appendLog("[DID_OPEN] $resp")
                        } catch (e: Exception) {
                            appendLog("[ERROR] DidOpen failed: ${e.message}")
                        }
                    }
                },
                onClearLogs = {
                    logEntries.clear()
                }
            )
        }
    }

    override fun onDestroy() {
        runner?.stop()
        super.onDestroy()
    }
}
