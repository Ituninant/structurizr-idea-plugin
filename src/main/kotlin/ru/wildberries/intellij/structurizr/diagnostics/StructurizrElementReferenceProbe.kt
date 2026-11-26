package ru.wildberries.intellij.structurizr.diagnostics

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import ru.wildberries.intellij.structurizr.index.StructurizrWorkspaceIndex

/** Resolves a word the way the reference does, but without going through the reference registry. */
object StructurizrElementReferenceProbe {
    fun resolve(word: PsiElement): PsiElement? {
        val virtualFile = word.containingFile?.virtualFile ?: return null
        val index = StructurizrWorkspaceIndex.of(word.project)
        val definition = index.workspace.definitionOf(word.text, virtualFile.url) ?: return null
        return index.definitionAt(definition.location)
    }
}
