package ru.wildberries.intellij.structurizr

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.tree.IFileElementType

/** Compact textual dump of a PSI tree for tests and debugging: one line per node, leaves as `TYPE "text"`. */
fun PsiElement.dumpTree(): String = buildString {
    fun walk(element: PsiElement, indent: String) {
        val type = element.node.elementType
        val name = if (type is IFileElementType) "FILE" else type.toString().removePrefix("STRUCTURIZR_")
        if (element.firstChild == null) {
            if (element !is PsiWhiteSpace) {
                append(indent).append(name).append(" \"").append(element.text).append("\"\n")
            }
        } else {
            append(indent).append(name).append('\n')
            generateSequence(element.firstChild) { it.nextSibling }.forEach { walk(it, "$indent  ") }
        }
    }
    walk(this@dumpTree, "")
}
