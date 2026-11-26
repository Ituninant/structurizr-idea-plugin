package ru.wildberries.intellij.structurizr.navigation

import com.intellij.openapi.util.TextRange
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiReferenceBase
import com.intellij.util.IncorrectOperationException

/**
 * A reference from one step of the path of an `!include` to what the path names up to that step, relative
 * to the file that includes it: the directory for a step that ends in `/`, the file or directory for the
 * last one. Cmd+click and Go to Declaration open it, and renaming the file or directory renames the step.
 *
 * @property step the range of the step in the text of the path, the `/` at its end included
 */
class StructurizrIncludeReference(element: PsiElement, private val step: TextRange) : PsiReferenceBase<PsiElement>(element, step, true) {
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
        val directory = element.containingFile?.virtualFile?.parent ?: return null
        // The path up to this step. A path may be written in quotes, and the quotes are no part of it.
        val named = element.text.substring(0, step.endOffset).trim('"')
        val found = directory.findFileByRelativePath(named) ?: return null
        val manager = PsiManager.getInstance(element.project)
        return if (found.isDirectory) manager.findDirectory(found) else manager.findFile(found)
    }

    /** The step takes the new name in the place of its own. The `/` after it stays, so that the path remains a path. */
    override fun handleElementRename(newElementName: String): PsiElement {
        val text = element.text.substring(step.startOffset, step.endOffset)
        val slash = if (text.endsWith('/')) 1 else 0
        val manipulator = ElementManipulators.getManipulator(element)
            ?: throw IncorrectOperationException("The path of the !include cannot be changed: ${element.javaClass.name}")
        return manipulator.handleContentChange(element, TextRange(step.startOffset, step.endOffset - slash), newElementName) ?: element
    }

    override fun getVariants(): Array<Any> = emptyArray()
}
