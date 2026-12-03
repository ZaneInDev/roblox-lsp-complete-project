package com.example.robloxlsp.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

class LuauSyntaxVisualTransformation : VisualTransformation {
    private val keywordColor = Color(0xFFCF6679)
    private val robloxGlobalColor = Color(0xFF64B5F6)
    private val stringColor = Color(0xFFA5D6A7)
    private val commentColor = Color(0xFF90A4AE)
    private val numberColor = Color(0xFFFFB74D)

    private val keywords = setOf(
        "and", "break", "do", "else", "elseif", "end", "false",
        "for", "function", "if", "in", "local", "nil", "not",
        "or", "repeat", "return", "then", "true", "until", "while", "type", "export"
    )

    private val robloxGlobals = setOf(
        "game", "workspace", "script", "Instance", "Vector3", "CFrame",
        "Color3", "UDim2", "task", "Enum", "math", "string", "table", "coroutine"
    )

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val annotated = buildAnnotatedString {
            append(raw)

            // Comments (-- to end of line)
            Regex("""--[^\n]*""").findAll(raw).forEach { m ->
                addStyle(
                    SpanStyle(color = commentColor, fontStyle = FontStyle.Italic),
                    m.range.first,
                    m.range.last + 1
                )
            }

            // Double/single quoted strings
            Regex(""""(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'""").findAll(raw).forEach { m ->
                addStyle(SpanStyle(color = stringColor), m.range.first, m.range.last + 1)
            }

            // Numbers
            Regex("""\b\d+(?:\.\d+)?\b""").findAll(raw).forEach { m ->
                addStyle(SpanStyle(color = numberColor), m.range.first, m.range.last + 1)
            }

            // Identifiers (keywords & Roblox globals)
            Regex("""\b[A-Za-z_][A-Za-z0-9_]*\b""").findAll(raw).forEach { m ->
                val word = m.value
                when {
                    word in keywords -> addStyle(
                        SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold),
                        m.range.first,
                        m.range.last + 1
                    )
                    word in robloxGlobals -> addStyle(
                        SpanStyle(color = robloxGlobalColor, fontWeight = FontWeight.Medium),
                        m.range.first,
                        m.range.last + 1
                    )
                }
            }
        }
        return TransformedText(annotated, OffsetMapping.Identity)
    }
}
