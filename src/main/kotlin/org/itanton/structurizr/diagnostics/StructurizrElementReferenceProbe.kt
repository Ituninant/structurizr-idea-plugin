package org.itanton.structurizr.diagnostics

import com.intellij.psi.PsiElement
import org.itanton.structurizr.index.StructurizrWorkspaceIndex
import org.itanton.structurizr.navigation.StructurizrReferences

object StructurizrElementReferenceProbe {
    fun resolve(word: PsiElement): PsiElement? {
        val virtualFile = word.containingFile?.virtualFile ?: return null
        val index = StructurizrWorkspaceIndex.of(word.project)
        val definition = if (StructurizrReferences.roleOf(word)?.isRelationshipEndpoint == true) {
            index.workspace.endpointDefinition(word.text, virtualFile.url, word.textOffset)
        } else {
            index.workspace.definitionOf(word.text, virtualFile.url, word.textOffset)
        }
        return definition?.let { index.definitionAt(it.location) }
    }
}
