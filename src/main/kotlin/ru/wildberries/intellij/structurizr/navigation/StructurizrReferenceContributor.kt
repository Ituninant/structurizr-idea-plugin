package ru.wildberries.intellij.structurizr.navigation

import com.intellij.patterns.PlatformPatterns
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiReferenceBase
import com.intellij.psi.PsiReferenceContributor
import com.intellij.psi.PsiReferenceProvider
import com.intellij.psi.PsiReferenceRegistrar
import com.intellij.util.ProcessingContext
import ru.wildberries.intellij.structurizr.index.StructurizrWorkspaceIndex
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes

/** Attaches an [StructurizrElementReference] to every word that names a model element. */
class StructurizrReferenceContributor : PsiReferenceContributor() {
    override fun registerReferenceProviders(registrar: PsiReferenceRegistrar) {
        registrar.registerReferenceProvider(
            PlatformPatterns.psiElement().withElementType(StructurizrTokenTypes.WORD),
            object : PsiReferenceProvider() {
                override fun getReferencesByElement(element: PsiElement, context: ProcessingContext): Array<PsiReference> {
                    val role = StructurizrReferences.roleOf(element) ?: return PsiReference.EMPTY_ARRAY
                    return arrayOf(StructurizrElementReference(element, role))
                }
            },
        )
    }
}

/**
 * A reference to the element whose identifier has the same name.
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
