package org.itanton.structurizr.navigation

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiReferenceBase
import org.itanton.structurizr.index.StructurizrWorkspaceIndex

class StructurizrElementReference private constructor(
    element: PsiElement,
    private val role: ReferenceRole,
    range: TextRange,
) : PsiReferenceBase<PsiElement>(element, range, true) {
    private val isThis: Boolean get() = role.isRelationshipEndpoint && element.text.equals("this", ignoreCase = true)

    override fun resolve(): PsiElement? {
        val virtualFile = element.containingFile?.virtualFile ?: return null
        val index = StructurizrWorkspaceIndex.of(element.project)
        val offset = element.textOffset
        val definition = if (isThis) {
            index.workspace.endpointDefinition(element.text, virtualFile.url, offset)
        } else {
            index.workspace.definitionOfSegment(element.text, rangeInElement.endOffset, virtualFile.url, offset)
        }
        return definition?.let { index.definitionAt(it.location) }
    }

    override fun handleElementRename(newElementName: String): PsiElement =
        if (isThis) element else super.handleElementRename(newElementName)

    override fun getVariants(): Array<Any> = emptyArray()

    companion object {
        fun forWord(word: PsiElement, role: ReferenceRole): Array<PsiReference> {
            var start = 0
            val references = word.text.split('.').map { segment ->
                val end = start + segment.length
                StructurizrElementReference(word, role, TextRange(start, end)).also { start = end + 1 }
            }
            return references.asReversed().toTypedArray()
        }
    }
}
