package com.example.robloxlsp.ui

import android.graphics.Typeface
import android.os.Bundle
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.StyleReceiver
import io.github.rosemoe.sora.lang.completion.CompletionHelper
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.lang.completion.SimpleCompletionItem
import io.github.rosemoe.sora.lang.completion.SnippetDescription
import io.github.rosemoe.sora.lang.completion.snippet.CodeSnippet
import io.github.rosemoe.sora.lang.completion.snippet.parser.CodeSnippetParser
import io.github.rosemoe.sora.lang.styling.CodeBlock
import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.widget.SymbolPairMatch

class LuauSoraLanguage : EmptyLanguage() {

    private val keywords = setOf(
        "and", "break", "do", "else", "elseif", "end", "false",
        "for", "function", "if", "in", "local", "nil", "not",
        "or", "repeat", "return", "then", "true", "until", "while", "type", "export"
    )

    private val robloxGlobals = setOf(
        "game", "workspace", "script", "Instance", "Vector3", "CFrame",
        "Color3", "UDim2", "task", "Enum", "math", "string", "table", "coroutine"
    )

    private val luaStyle = TextStyle.makeStyle(1, 0, false, false, false)
    private val keywordStyle = TextStyle.makeStyle(2, 0, true, false, false)
    private val robloxStyle = TextStyle.makeStyle(3, 0, true, false, false)
    private val stringStyle = TextStyle.makeStyle(4, 0, false, false, false)
    private val commentStyle = TextStyle.makeStyle(5, 0, false, true, false)

    private val snippetConnect: CodeSnippet = CodeSnippetParser.parse("Connect(function()\n\t$0\nend)")
    private val snippetSpawn: CodeSnippet = CodeSnippetParser.parse("spawn(function()\n\t$0\nend)")
    private val snippetGetService: CodeSnippet = CodeSnippetParser.parse("GetService(\"$0\")")
    private val snippetInstanceNew: CodeSnippet = CodeSnippetParser.parse("Instance.new(\"$0\")")

    private val analyzeManager = object : AnalyzeManager {
        override fun rerun() = Unit
        override fun setReceiver(receiver: StyleReceiver?) = Unit
        override fun insert(start: CharPosition, end: CharPosition, insertedText: CharSequence) = Unit
        override fun delete(start: CharPosition, end: CharPosition, deletedText: CharSequence) = Unit
        override fun modify(start: CharPosition, end: CharPosition, changedText: CharSequence) = Unit
        override fun destroy() = Unit

        override fun executeAnalyze(
            content: ContentReference,
            positions: Any,
            styles: Styles,
            delegate: AnalyzeManager.Delegate?
        ) {
            val lineCount = content.lineCount
            for (line in 0 until lineCount) {
                val lineText = content.getLine(line).toString()
                val spans = buildLineSpans(lineText)
                styles.addLineSpans(line, spans)
            }
            val blocks = collectBlocks(content)
            blocks.forEach { styles.addCodeBlock(it) }
        }

        private fun buildLineSpans(line: String): List<Span> {
            if (line.isEmpty()) {
                return listOf(Span.obtain(0, luaStyle))
            }

            val commentIdx = line.indexOf("--")
            val codePart = if (commentIdx >= 0) line.substring(0, commentIdx) else line
            val spans = mutableListOf<Span>()

            var i = 0
            while (i < codePart.length) {
                val ch = codePart[i]
                if (ch == '"' || ch == '\'') {
                    val quote = ch
                    val start = i
                    i++
                    while (i < codePart.length) {
                        if (codePart[i] == '\\' && i + 1 < codePart.length) {
                            i += 2
                            continue
                        }
                        if (codePart[i] == quote) {
                            i++
                            break
                        }
                        i++
                    }
                    spans += Span.obtain(start, stringStyle)
                    if (i < codePart.length) {
                        spans += Span.obtain(i, luaStyle)
                    }
                    continue
                }

                if (ch.isLetter() || ch == '_') {
                    val start = i
                    while (i < codePart.length && (codePart[i].isLetterOrDigit() || codePart[i] == '_')) {
                        i++
                    }
                    val word = codePart.substring(start, i)
                    val style = when {
                        word in keywords -> keywordStyle
                        word in robloxGlobals -> robloxStyle
                        else -> luaStyle
                    }
                    spans += Span.obtain(start, style)
                    if (i < codePart.length) {
                        spans += Span.obtain(i, luaStyle)
                    }
                    continue
                }

                i++
            }

            if (commentIdx >= 0) {
                spans += Span.obtain(commentIdx, commentStyle)
            }

            if (spans.isEmpty()) {
                spans += Span.obtain(0, luaStyle)
            }
            return spans
        }

        private fun collectBlocks(content: ContentReference): List<CodeBlock> {
            val stack = ArrayDeque<Int>()
            val blocks = mutableListOf<CodeBlock>()
            val openerRegex = Regex("""\b(function|if\b.*\bthen|for\b.*\bdo|while\b.*\bdo)\b""")
            val endRegex = Regex("""\bend\b""")

            for (line in 0 until content.lineCount) {
                val text = content.getLine(line).toString().trim()
                if (text.startsWith("--")) continue
                if (openerRegex.containsMatchIn(text)) {
                    stack.addLast(line)
                } else if (endRegex.containsMatchIn(text) && stack.isNotEmpty()) {
                    val startLine = stack.removeLast()
                    if (line > startLine) {
                        blocks += CodeBlock().apply {
                            startLine = startLine
                            endLine = line
                        }
                    }
                }
            }
            return blocks
        }
    }

    override fun getAnalyzeManager(): AnalyzeManager = analyzeManager

    override fun getInterruptionLevel(): Int = INTERRUPTION_LEVEL_STRONG

    override fun getSymbolPairs(): SymbolPairMatch = SymbolPairMatch.DefaultSymbolPairs()

    override fun requireAutoComplete(
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        extraArguments: Bundle
    ) {
        val prefix = CompletionHelper.computePrefix(content, position) { ch ->
            ch.isLetterOrDigit() || ch == '_' || ch == ':' || ch == '.'
        }

        if (prefix.endsWith(":") || prefix.contains(":")) {
            val typed = prefix.substringAfterLast(":").length
            publisher.addItem(
                SimpleCompletionItem("Connect", "RBXScriptSignal:Connect", typed, snippetConnect)
            )
            publisher.addItem(
                SimpleCompletionItem("GetService", "DataModel:GetService", typed, snippetGetService)
            )
            publisher.addItem(
                SimpleCompletionItem("WaitForChild", "Instance:WaitForChild", typed, "WaitForChild(\"\")")
            )
            publisher.addItem(
                SimpleCompletionItem("FindFirstChild", "Instance:FindFirstChild", typed, "FindFirstChild(\"\")")
            )
            return
        }

        if (prefix.endsWith(".") || prefix.contains(".")) {
            val typed = prefix.substringAfterLast(".").length
            publisher.addItem(
                SimpleCompletionItem("spawn", "task.spawn", typed, snippetSpawn)
            )
            publisher.addItem(
                SimpleCompletionItem("new", "Instance.new", typed, "new(\"Part\")")
            )
            publisher.addItem(
                SimpleCompletionItem("Anchored", "BasePart.Anchored", typed, "Anchored = true")
            )
            publisher.addItem(
                SimpleCompletionItem("Parent", "Instance.Parent", typed, "Parent")
            )
            return
        }

        val len = prefix.length
        listOf(
            "game", "workspace", "script", "Instance", "Vector3", "CFrame",
            "Color3", "UDim2", "task", "local", "function", "if", "then", "end", "return"
        ).filter { it.startsWith(prefix, ignoreCase = true) }
            .forEach { word ->
                val insert = if (word == "Instance") SnippetDescription(len, snippetInstanceNew, true) else word
                publisher.addItem(SimpleCompletionItem(word, "Luau / Roblox", len, insert))
            }
    }
}
