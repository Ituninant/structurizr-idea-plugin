package ru.wildberries.intellij.structurizr

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace

/** Compact textual dump of a PSI tree for tests and debugging: one line per element, leaves as `TYPE "text"`. */
fun PsiElement.dumpTree(): String = buildString {
    fun PsiElement.append(indent: String) {
        val type = node.elementType.toString()
        if (firstChild == null) {
            if (this !is PsiWhiteSpace) append(indent).append(type.replaceFirst("STRUCTURIZR_", "")).append(" \"").append(text).append("\"\n")
        } else {
            append(indent).append(type.replaceFirst("STRUCTURIZR_", "")).append('\n')
            generateSequence(firstChild) { it.nextSibling }.forEach { it.append("$indent  ") }
        }
    }
    append(indent = "")
}
