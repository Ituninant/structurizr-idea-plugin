package ru.wildberries.intellij.structurizr.language

import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile

/**
 * Enter right after the `{` that opens a block indents the new line one step deeper than that line.
 *
 * The IDE itself copies the indentation of the line onto the new one and does no more: it adds a level
 * only for languages that have a formatter, and this one has none. It goes the same between `{` and `}` on
 * one line, which the IDE splits onto three lines by itself, with all three indented alike.
 */
class StructurizrEnterHandler : EnterHandlerDelegate {
    override fun postProcessEnter(file: PsiFile, editor: Editor, dataContext: DataContext): EnterHandlerDelegate.Result {
        if (file !is StructurizrFile) return EnterHandlerDelegate.Result.Continue
        val document = editor.document
        val caret = editor.caretModel.offset
        val line = document.getLineNumber(caret)
        if (line == 0) return EnterHandlerDelegate.Result.Continue
        val lineStart = document.getLineStartOffset(line)
        val previous = document.getText(TextRange(document.getLineStartOffset(line - 1), lineStart))
        // Only the new line itself, while nothing but its indentation stands before the caret.
        if (!document.getText(TextRange(lineStart, caret)).all { it == ' ' || it == '\t' }) return EnterHandlerDelegate.Result.Continue
        if (!opensBlock(previous)) return EnterHandlerDelegate.Result.Continue
        // One level as the file or the settings of the editor have it: a tab, or as many spaces.
        val tabs = previous.startsWith("\t") || editor.settings.isUseTabCharacter(editor.project)
        val step = if (tabs) "\t" else " ".repeat(editor.settings.getTabSize(editor.project).coerceAtLeast(1))
        document.insertString(lineStart, step)
        editor.caretModel.moveToOffset(caret + step.length)
        return EnterHandlerDelegate.Result.Continue
    }
}

/**
 * True when the line, as code, ends with the `{` that opens a block: what follows the brace is nothing,
 * or a `//` comment, which is told apart from slashes inside a string.
 */
internal fun opensBlock(line: String): Boolean {
    val end = line.indexOf('\n').let { if (it < 0) line.length else it }
    var quoted = false
    for (i in 0 until end) {
        val c = line[i]
        if (c == '"' && (i == 0 || line[i - 1] != '\\')) quoted = !quoted
        if (!quoted && c == '/' && i + 1 < end && line[i + 1] == '/') return line.substring(0, i).trimEnd().endsWith("{")
    }
    return line.substring(0, end).trimEnd().endsWith("{")
}
