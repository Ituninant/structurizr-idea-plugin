package org.itanton.structurizr.navigation

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import org.itanton.structurizr.language.StructurizrKeywordStatement

internal object StructurizrPathReferences {
    private val PATH_KEYWORDS: Set<String> = setOf("!include", "theme", "script", "!docs", "!adrs", "icon", "logo")

    private const val EXTENDS_KEYWORD = "extends"

    private val URI = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

    fun pathIn(leaf: PsiElement): TextRange? {
        val statement = leaf.parent as? StructurizrKeywordStatement ?: return null
        val arguments = statement.arguments
        val keyword = statement.keywordText ?: return null
        val isThePath = when (keyword) {
            in PATH_KEYWORDS -> arguments.firstOrNull() === leaf
            "workspace" -> arguments.indexOfFirst { it.text.equals(EXTENDS_KEYWORD, ignoreCase = true) }
                .takeIf { it >= 0 }?.let { arguments.getOrNull(it + 1) === leaf } == true
            else -> false
        }
        if (!isThePath) return null
        val text = leaf.text
        val start = text.indexOfFirst { it != '"' }.coerceAtLeast(0)
        val end = text.indexOfLast { it != '"' } + 1
        return if (end <= start) null else TextRange(start, end)
    }

    fun pathReference(leaf: PsiElement): PsiReference? {
        val path = pathIn(leaf) ?: return null
        val text = leaf.text
        val last = localPathSteps(text, path).lastOrNull() ?: return null
        return StructurizrPathReference(leaf, last, path)
    }

    fun directorySteps(leaf: PsiElement): List<TextRange> = pathIn(leaf)?.let { localPathSteps(leaf.text, it).dropLast(1) }.orEmpty()

    private fun localPathSteps(text: String, path: TextRange): List<TextRange> {
        if (URI.containsMatchIn(text.substring(path.startOffset, path.endOffset))) return emptyList()
        val steps = ArrayList<TextRange>()
        var stepStart = path.startOffset
        for (i in path.startOffset until path.endOffset) {
            if (text[i] == '/') {
                steps += TextRange(stepStart, i + 1)
                stepStart = i + 1
            }
        }
        if (stepStart < path.endOffset) steps += TextRange(stepStart, path.endOffset)
        return steps
    }
}
