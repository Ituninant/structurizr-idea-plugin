package ru.wildberries.intellij.structurizr.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import ru.wildberries.intellij.structurizr.language.StructurizrFile
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes
import ru.wildberries.intellij.structurizr.navigation.ReferenceRole
import ru.wildberries.intellij.structurizr.navigation.StructurizrReferences

/**
 * Opens the lookup by itself where a relationship has its arrow: `source -> ` and the destination
 * is what is written next.
 *
 * The IDE asks before the character is typed, so the caret still stands right behind the arrow.
 * Only the space after the arrow asks: after the arrow alone there is a space to type first, and
 * typed into an open lookup a space would be taken for choosing.
 */
class StructurizrTypedHandler : TypedHandlerDelegate() {
    override fun checkAutoPopup(charTyped: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (charTyped == ' ' && file is StructurizrFile && caretIsAfterArrow(editor, file)) {
            AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
            return Result.STOP
        }
        return Result.CONTINUE
    }

    /** True when nothing but the caret stands between the arrow of a relationship and what may follow it. */
    private fun caretIsAfterArrow(editor: Editor, file: StructurizrFile): Boolean {
        val caret = editor.caretModel.offset
        val behind: PsiElement? = if (caret > 0) file.findElementAt(caret - 1) else null
        if (behind?.node?.elementType != StructurizrTokenTypes.ARROW || behind.textRange.endOffset != caret) return false
        return StructurizrReferences.contextAt(file, caret).role == ReferenceRole.RELATIONSHIP_DESTINATION
    }
}
