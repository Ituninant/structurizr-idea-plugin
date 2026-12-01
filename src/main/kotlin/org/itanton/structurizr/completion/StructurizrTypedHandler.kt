package org.itanton.structurizr.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import org.itanton.structurizr.language.StructurizrFile
import org.itanton.structurizr.language.StructurizrTokenTypes
import org.itanton.structurizr.navigation.ReferenceRole
import org.itanton.structurizr.navigation.StructurizrReferences

class StructurizrTypedHandler : TypedHandlerDelegate() {
    override fun checkAutoPopup(charTyped: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (charTyped == ' ' && file is StructurizrFile && caretIsAfterArrow(editor, file)) {
            AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
            return Result.STOP
        }
        return Result.CONTINUE
    }

    private fun caretIsAfterArrow(editor: Editor, file: StructurizrFile): Boolean {
        val caret = editor.caretModel.offset
        val behind: PsiElement? = if (caret > 0) file.findElementAt(caret - 1) else null
        if (behind?.node?.elementType != StructurizrTokenTypes.ARROW || behind.textRange.endOffset != caret) return false
        return StructurizrReferences.contextAt(file, caret).role == ReferenceRole.RELATIONSHIP_DESTINATION
    }
}
