package org.itanton.structurizr.navigation

import com.intellij.openapi.util.TextRange
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiReferenceBase
import com.intellij.util.IncorrectOperationException

class StructurizrPathReference(element: PsiElement, private val step: TextRange, link: TextRange) : PsiReferenceBase<PsiElement>(element, link, true) {
    override fun resolve(): PsiElement? {
        val directory = element.containingFile?.virtualFile?.parent ?: return null
        val named = element.text.substring(0, step.endOffset).trim('"')
        val found = directory.findFileByRelativePath(named) ?: return null
        val manager = PsiManager.getInstance(element.project)
        return if (found.isDirectory) manager.findDirectory(found) else manager.findFile(found)
    }

    override fun handleElementRename(newElementName: String): PsiElement {
        val text = element.text.substring(step.startOffset, step.endOffset)
        val slash = if (text.endsWith('/')) 1 else 0
        val manipulator = ElementManipulators.getManipulator(element)
            ?: throw IncorrectOperationException("The path cannot be changed: ${element.javaClass.name}")
        return manipulator.handleContentChange(element, TextRange(step.startOffset, step.endOffset - slash), newElementName) ?: element
    }

    override fun getVariants(): Array<Any> = emptyArray()
}
