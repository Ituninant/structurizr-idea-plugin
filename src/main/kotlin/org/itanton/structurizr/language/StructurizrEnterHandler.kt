package org.itanton.structurizr.language

import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile

class StructurizrEnterHandler : EnterHandlerDelegate {
    override fun postProcessEnter(file: PsiFile, editor: Editor, dataContext: DataContext): EnterHandlerDelegate.Result {
        if (file !is StructurizrFile) return EnterHandlerDelegate.Result.Continue
        val document = editor.document
        val caret = editor.caretModel.offset
        val line = document.getLineNumber(caret)
        if (line == 0) return EnterHandlerDelegate.Result.Continue
        val lineStart = document.getLineStartOffset(line)
        val previous = document.getText(TextRange(document.getLineStartOffset(line - 1), lineStart))
        if (!document.getText(TextRange(lineStart, caret)).all { it == ' ' || it == '\t' }) return EnterHandlerDelegate.Result.Continue
        if (!opensBlock(previous)) return EnterHandlerDelegate.Result.Continue
        val tabs = previous.startsWith("\t") || editor.settings.isUseTabCharacter(editor.project)
        val step = if (tabs) "\t" else " ".repeat(editor.settings.getTabSize(editor.project).coerceAtLeast(1))
        document.insertString(lineStart, step)
        editor.caretModel.moveToOffset(caret + step.length)
        return EnterHandlerDelegate.Result.Continue
    }
}

internal fun opensBlock(line: String): Boolean {
    val code = line.substringBefore('\n')
    var quoted = false
    for (i in code.indices) {
        val c = code[i]
        if (c == '"' && (i == 0 || code[i - 1] != '\\')) quoted = !quoted
        if (!quoted && c == '/' && i + 1 < code.length && code[i + 1] == '/') return code.substring(0, i).trimEnd().endsWith("{")
    }
    return code.trimEnd().endsWith("{")
}
