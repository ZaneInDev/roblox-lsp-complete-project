package com.example.robloxlsp.ui

import android.graphics.Color
import android.graphics.Typeface
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.robloxlsp.backend.LspDiagnostic
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

@Composable
fun EditorScreen(
    binaryPath: String,
    onBinaryPathChange: (String) -> Unit,
    codeText: String,
    onCodeChange: (String) -> Unit,
    diagnostics: List<LspDiagnostic>,
    logEntries: List<String>,
    isActive: Boolean,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
    onInitializeClick: () -> Unit,
    onDidOpenClick: () -> Unit,
    onClearLogs: () -> Unit
) {
    val lineCount = codeText.count { it == '\n' } + 1
    val charCount = codeText.length
    val luauLanguage = remember { LuauSoraLanguage() }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Roblox Luau LSP Studio",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (isActive) "Internal Runtime: Active" else "Internal Runtime: Stopped",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = if (isActive) "RUNNING" else "IDLE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            OutlinedTextField(
                value = binaryPath,
                onValueChange = onBinaryPathChange,
                label = { Text("Native LSP Binary Path (optional arm64-v8a)") },
                placeholder = { Text("/data/local/tmp/libluau_lsp_linux.so") },
                singleLine = true,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(onClick = onStartClick, modifier = Modifier.weight(1f)) {
                    Text("Start")
                }
                OutlinedButton(onClick = onStopClick, modifier = Modifier.weight(1f)) {
                    Text("Stop")
                }
                OutlinedButton(onClick = onInitializeClick, modifier = Modifier.weight(1f)) {
                    Text("Init")
                }
                OutlinedButton(onClick = onDidOpenClick, modifier = Modifier.weight(1f)) {
                    Text("Sync")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Sora Luau Editor",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "$lineCount lines • $charCount chars",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                tonalElevation = 1.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        CodeEditor(ctx).apply {
                            setTypefaceText(Typeface.MONOSPACE)
                            setTextSize(14f)
                            setEditorLanguage(luauLanguage)
                            colorScheme = EditorColorScheme().apply {
                                setColor(EditorColorScheme.WHOLE_BACKGROUND, Color.parseColor("#121212"))
                                setColor(EditorColorScheme.TEXT_NORMAL, Color.parseColor("#E0E0E0"))
                                setColor(EditorColorScheme.LINE_NUMBER, Color.parseColor("#8E929B"))
                                setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, Color.parseColor("#181818"))
                                setColor(EditorColorScheme.CURRENT_LINE, Color.parseColor("#1E2229"))
                                setColor(1, Color.parseColor("#E0E0E0"))
                                setColor(2, Color.parseColor("#FF79C6"))
                                setColor(3, Color.parseColor("#8BE9FD"))
                                setColor(4, Color.parseColor("#F1FA8C"))
                                setColor(5, Color.parseColor("#6272A4"))
                            }
                            setText(codeText)
                            subscribeEvent(ContentChangeEvent::class.java) { event, _ ->
                                val latest = event.editor.text.toString()
                                if (latest != codeText) {
                                    onCodeChange(latest)
                                }
                            }
                        }
                    },
                    update = { editor ->
                        val current = editor.text.toString()
                        if (current != codeText) {
                            editor.setText(codeText)
                        }
                    },
                    onRelease = { editor ->
                        editor.release()
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Diagnostics (${diagnostics.size})",
                    style = MaterialTheme.typography.titleMedium
                )
                OutlinedButton(onClick = onDidOpenClick) {
                    Text("Analyze")
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (diagnostics.isEmpty()) {
                    Text(
                        text = "No syntax or nil warnings reported.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                } else {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        diagnostics.forEach { d ->
                            Text(
                                text = "Line ${d.line} [${d.severity}]: ${d.message}",
                                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "LSP & Runtime Log (${logEntries.size})",
                    style = MaterialTheme.typography.titleMedium
                )
                OutlinedButton(onClick = onClearLogs) {
                    Text("Clear")
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                tonalElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
            ) {
                if (logEntries.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(12.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            text = "No events yet. Tap Start to initialize the internal runtime.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(logEntries) { entry ->
                            Text(
                                text = entry,
                                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            )
                        }
                    }
                }
            }
        }
    }
}
