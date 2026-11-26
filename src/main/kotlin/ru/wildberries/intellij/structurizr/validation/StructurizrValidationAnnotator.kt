package ru.wildberries.intellij.structurizr.validation

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import ru.wildberries.intellij.structurizr.index.StructurizrWorkspaceIndex
import ru.wildberries.intellij.structurizr.index.WorkspaceModel
import ru.wildberries.intellij.structurizr.language.StructurizrFile
import ru.wildberries.intellij.structurizr.language.StructurizrKeywordStatement
import ru.wildberries.intellij.structurizr.language.StructurizrRelationship
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes
import ru.wildberries.intellij.structurizr.language.StructurizrWordLeaf
import ru.wildberries.intellij.structurizr.language.significantChildren
import ru.wildberries.intellij.structurizr.navigation.StructurizrReferences

/**
 * Underlines in red what a diagram uses but the workspace does not have:
 *
 * - an element that is defined nowhere the file can see, wherever the word stands for one: at either end of
 *   a relationship, in the scope of a view, in `include`, `exclude` and the steps of an animation;
 * - a relationship that the model does not declare, where a diagram uses one: a step of a dynamic view,
 *   `include` or `exclude` of a relationship in a view, or a style for a relationship. The model makes no
 *   secret of its relationships, `a -> b`; Structurizr, asked for one it does not have, makes it up.
 *
 * An end of a relationship that is no element is underlined as that element, and the relationship is not
 * reported on top of it. Nothing is checked while the IDE indexes, as the elements and relationships are
 * looked up through its index.
 */
class StructurizrValidationAnnotator : Annotator {

    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        val file = element.containingFile as? StructurizrFile ?: return
        when (element) {
            is StructurizrWordLeaf -> undefinedElement(element, file, holder)
            is StructurizrRelationship -> if (StructurizrReferences.inADiagram(element)) {
                undeclared(element.source, element.destination, file, holder)
            }
            is StructurizrKeywordStatement -> relationshipNamed(element)?.let { (source, destination) ->
                undeclared(source, destination, file, holder)
            }
        }
    }

    private fun undefinedElement(word: PsiElement, file: PsiFile, holder: AnnotationHolder) {
        if (StructurizrReferences.roleOf(word) == null) return
        val workspace = workspaceOf(file, holder) ?: return
        if (workspace.definitionOf(word.text, file.virtualFile.url) == null) {
            holder.newAnnotation(HighlightSeverity.ERROR, "Element '${word.text}' is not defined in the workspace")
                .range(word.textRange).create()
        }
    }

    /**
     * The relationship that the statement names by its ends, when it is a diagram that uses it: `include a -> b`
     * and `exclude a -> b` in a view, `relationship a -> b` in styles.
     */
    private fun relationshipNamed(statement: StructurizrKeywordStatement): Pair<PsiElement, PsiElement>? {
        val styleForRelationship = statement.isKeyword("relationship") && statement.insideBlock("styles")
        if (!styleForRelationship && !StructurizrReferences.inADiagram(statement)) return null
        val parts = statement.significantChildren()
        val arrow = parts.indexOfFirst { it.node.elementType == StructurizrTokenTypes.ARROW }
        if (arrow <= 0 || arrow == parts.lastIndex) return null
        val source = parts[arrow - 1] as? StructurizrWordLeaf ?: return null
        val destination = parts[arrow + 1] as? StructurizrWordLeaf ?: return null
        return source to destination
    }

    private fun undeclared(source: PsiElement?, destination: PsiElement?, file: PsiFile, holder: AnnotationHolder) {
        if (source == null || destination == null) return
        val workspace = workspaceOf(file, holder) ?: return
        val from = file.virtualFile.url
        if (workspace.definitionOf(source.text, from) == null || workspace.definitionOf(destination.text, from) == null) return
        if (workspace.hasRelationship(source.text, destination.text, from)) return
        holder.newAnnotation(HighlightSeverity.ERROR, "Relationship '${source.text} -> ${destination.text}' is not declared in the model")
            .range(TextRange.create(source.textRange.startOffset, destination.textRange.endOffset))
            .create()
    }

    /**
     * The model of the workspaces of the file, found once for a pass of highlighting over a file: every
     * word of a diagram asks for it. Null while the IDE indexes, when there is no looking anything up.
     */
    private fun workspaceOf(file: PsiFile, holder: AnnotationHolder): WorkspaceModel? {
        val session = holder.currentAnnotationSession
        session.getUserData(WORKSPACE)?.let { return it }
        if (DumbService.getInstance(file.project).isDumb) return null
        return StructurizrWorkspaceIndex.of(file.project).workspace.also { session.putUserData(WORKSPACE, it) }
    }

    private companion object {
        val WORKSPACE = Key.create<WorkspaceModel>("structurizr workspace of the highlighting pass")
    }
}
