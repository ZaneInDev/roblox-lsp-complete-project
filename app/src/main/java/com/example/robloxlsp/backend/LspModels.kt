package com.example.robloxlsp.backend

data class LspDiagnostic(
    val line: Int,
    val character: Int,
    val severity: String,
    val message: String
)

data class LspCompletionItem(
    val label: String,
    val detail: String,
    val insertText: String
)
