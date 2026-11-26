package ru.wildberries.intellij.structurizr.navigation

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReferenceBase
import ru.wildberries.intellij.structurizr.index.StructurizrWorkspaceIndex

/**
 * A reference to the element that has the same identifier.
 *
 * The target is looked up in every file the workspace is assembled from, so Cmd+click, Go to Declaration,
 * Find Usages and Rename all work across `!include` boundaries.
 */
class StructurizrElementReference(element: PsiElement, val role: ReferenceRole) : PsiReferenceBase<PsiElement>(element, true) {
    @Volatile
    private var target: PsiElement? = null

    @Volatile
    private var resolved = false

    override fun resolve(): PsiElement? {
        if (!resolved) {
            resolved = true
            target = resolveTarget()
        }
        return target
    }

    private fun resolveTarget(): PsiElement? {
        val virtualFile = element.containingFile?.virtualFile ?: return null
        val index = StructurizrWorkspaceIndex.of(element.project)
        val definition = index.workspace.definitionOf(element.text, virtualFile.url) ?: return null
        return index.psiElementAt(definition.location)
    }

    override fun getVariants(): Array<Any> = emptyArray()
}
